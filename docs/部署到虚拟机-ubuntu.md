# 部署到自己的虚拟机（Ubuntu 22.04）

> **状态：方案已写，尚未执行。** 下面的命令按本机虚拟机的实际配置（2 核 / 4G / 17G / NAT）推演，
> 代码侧的坑已经填好（阿里云 Maven 源、`mem_limit: 1g`、CI 体积阈值），但整套流程没有真机跑过一遍。
> 面试提到时按"写了部署方案"说，不要说"部署过"。

> 目标：把宿主机上已经能跑的系统，原样搬到 Linux 虚拟机上跑起来。
> 这一步不是"上线"——没有公网 IP，外面访问不到。但它练的是**部署本身**：
> Linux、Docker、编排、开机自启、日志、排错。云服务器上是同一套动作，只是多一层安全组。

---

## 0. 先看你这台机器的底子

| 项 | 实际情况 | 影响 |
|---|---|---|
| 系统 | Ubuntu 22.04 Desktop | 桌面环境自己吃 1–1.5G 内存 |
| CPU | 2 核 | 够用，构建镜像时慢一点 |
| 内存 | **4G** | 最紧的一项，见下 |
| 磁盘 | 17G（已用一部分） | 够，但 Docker 日志要定期清 |
| 网络 | **NAT** | 宿主机能访问它，它也能上网；**外网进不来** |

### 4G 内存是这台机器的唯一瓶颈

要同时装下：桌面环境（1–1.5G）+ MySQL（约 400M）+ Redis（约 20M）+ JVM。

JVM 那部分要特别处理：镜像里用的是 `-XX:MaxRAMPercentage=75.0`，
**容器不设内存上限时，JVM 读到的是整台机器的 4G，会把堆算成 3G**，
加上 MySQL 直接触发 OOM Killer，表现是"应用跑了十分钟自己没了"。

`docker-compose.yml` 里已经给 app 加了 `mem_limit: 1g`，
同一个 75% 就变成堆 750M，这个项目够用。**别删这行。**

想再省一点，可以不启动图形界面（可选，不影响部署）：

```bash
sudo systemctl set-default multi-user.target   # 重启后进命令行
sudo systemctl set-default graphical.target    # 想用桌面时切回来
```

---

## 1. 装 Docker

Ubuntu 22.04 用 apt 装。国内直连 `download.docker.com` 常常卡住，用阿里云镜像源：

```bash
# 1) 卸掉可能存在的旧版本（没有也不报错）
sudo apt remove -y docker docker-engine docker.io containerd runc

# 2) 基础依赖
sudo apt update
sudo apt install -y ca-certificates curl gnupg

# 3) 加 GPG 密钥
sudo install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://mirrors.aliyun.com/docker-ce/linux/ubuntu/gpg \
  | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg
sudo chmod a+r /etc/apt/keyrings/docker.gpg

# 4) 加软件源
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] \
https://mirrors.aliyun.com/docker-ce/linux/ubuntu $(. /etc/os-release && echo $VERSION_CODENAME) stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null

# 5) 安装（compose 插件一起装，不用再单独装 docker-compose）
sudo apt update
sudo apt install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin

# 6) 让当前用户免 sudo 用 docker（必须重开终端或重新登录才生效）
sudo usermod -aG docker $USER
```

验证（**新开一个终端**再敲，否则还是权限不足）：

```bash
docker --version            # Docker version 2x.x.x
docker compose version      # Docker Compose version v2.x.x
```

| 报错 | 原因 |
|---|---|
| `permission denied ... docker.sock` | 第 6 步没生效，重新登录 |
| `docker: command not found` | 第 5 步失败，回看 apt 输出 |

---

## 2. 把代码弄进虚拟机

三条路，挑一条：

### 路 A：直接 clone（虚拟机网络通就没问题）

```bash
cd ~
git clone https://github.com/morning-zy/audit-evidence-system.git
```

### 路 B：VMware 共享文件夹（宿主机改代码，虚拟机立刻能看到，推荐）

虚拟机里先装工具：

```bash
sudo apt install -y open-vm-tools open-vm-tools-desktop
```

VMware 菜单：虚拟机 → 设置 → 选项 → 共享文件夹 → 添加宿主机目录（比如 `E:\WorkBuddy\workbuddy-resource`）。

然后：

```bash
sudo mkdir -p /mnt/hgfs
sudo vmhgfs-fuse .host:/ /mnt/hgfs -o allow_other
ls /mnt/hgfs                      # 能看到共享的目录名
```

> 共享文件夹在重启后会失效，要重新挂。想永久生效就写进 `/etc/fstab`，
> 但先用一次性的命令验证能通，别一上来改 fstab。

### 路 C：scp（虚拟机开了 ssh 服务才行）

```bash
# 在宿主机执行
scp -r /e/WorkBuddy/workbuddy-resource/audit-evidence-system 用户名@虚拟机IP:~/
```

---

## 3. 构建并启动

```bash
cd ~/audit-evidence-system         # 或 /mnt/hgfs/... 下那个目录

docker compose up -d --build
docker compose ps
```

首次构建要干三件事：拉 maven 基础镜像 → 下依赖 → 编译打包，**3–8 分钟**正常。

> 依赖能下这么快，是因为 `Dockerfile` 里已经 `COPY .docker/maven-settings.xml`
> 把 Maven 源换成了阿里云。不加这一步，国内构建经常卡到超时。

等三个容器都 `healthy`：

```
audit-mysql   Up (healthy)
audit-redis   Up (healthy)
audit-app     Up (healthy)
```

---

## 4. 验证它真的活了

```bash
# 1) 应用起来了吗
docker compose logs app | grep "Started AuditEvidenceApplication"

# 2) 页面能返回吗
curl -I http://127.0.0.1:8090/api/ui
# 期望 HTTP/1.1 200

# 3) 数据灌进去了吗（只在首次启动时有输出）
docker compose logs mysql | grep "数据初始化完成"
# 期望 数据初始化完成  9  4  8  8  1

# 4) 后端接口通不通（不需要密码，看 401 就说明服务在）
curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8090/api/project/page
# 期望 401（没 token 被拦），不是 502/000
```

最后一条的判断标准要记住：**401 是好事**，说明请求进了应用、被鉴权拦下了；502 才是应用没起来。

---

## 5. 从宿主机访问虚拟机里的页面

NAT 模式下宿主机能直接访问虚拟机，拿走 IP：

```bash
# 虚拟机里
ip addr show | grep "inet "
# 一般是 192.168.x.x
```

宿主机浏览器打开：

```
http://192.168.x.x:8090/api/ui
```

打不开的话按顺序查：

| 检查 | 命令 / 动作 |
|---|---|
| 端口在监听吗 | 虚拟机里 `ss -tlnp \| grep 8090` |
| 防火墙拦了吗 | `sudo ufw status`，若 active：`sudo ufw allow 8090` |
| 容器端口映射对吗 | `docker compose ps` 的 PORTS 列应有 `0.0.0.0:8090->8090/tcp` |
| 宿主机能不能通 | 宿主机 `ping 192.168.x.x` |

---

## 6. 开机自启

```bash
# Docker 服务本身（装完默认就是 enabled，确认一下）
sudo systemctl enable docker

# 容器：compose 里写的是 restart: unless-stopped，Docker 起来会自动拉起
```

验证方法很直接——重启虚拟机，然后：

```bash
docker compose ps      # 三个都应该是 Up，不用手动起
```

这一步是"部署"和"跑个 demo"的分水岭：**重启之后自己活过来，才叫部署好。**

---

## 7. 镜像拉不动怎么办（应急方案）

国内 Docker Hub 拉取经常超时，而且**公共加速器这几年大面积失效**，别照抄网上那些老地址。真拉不动时走本地导入：

```bash
# 宿主机（网络好，且镜像已经存在）
docker save mysql:8.0 redis:7-alpine -o base-images.tar
docker save audit-evidence-system-app -o app.tar

# 传到虚拟机（共享文件夹 / scp 都行），然后
docker load -i base-images.tar
docker load -i app.tar

# 用现成镜像启动，不再构建
docker compose up -d --no-build
```

`--no-build` 是关键：不加的话 compose 看到有 `build:` 字段还是会尝试构建。

---

## 8. 磁盘会被 Docker 吃掉

17G 的盘，镜像 + 数据 + 日志，跑一段时间会紧。定期看一眼：

```bash
docker system df          # 总览：镜像、容器、卷、构建缓存各占多少
docker builder prune -f   # 清构建缓存（改几次代码就能攒出几个 G）
docker image prune -f     # 清没打标签的悬空镜像
```

**别随手 `docker system prune -a --volumes`**，`--volumes` 会把数据库数据一起删掉。

---

## 9. 这台机器算不算"上线"

不算。差的是**公网入口**这一环：

| 现在有的 | 还缺的 |
|---|---|
| 完整容器化编排 | 公网 IP |
| 健康检查、依赖顺序 | 域名解析 |
| 数据卷持久化 | HTTPS 证书 |
| 非 root 运行、多阶段构建 | 带宽 |

所以对外别说"已上线"，说"在自己的 Linux 环境完成了容器化部署"。这句话是真的，而且面试官一听就知道你动手过。

真要能给别人点开，两条路：

1. **学生机**（一年几十块）：把同一套 compose 原样搬过去，开安全组，绑不绑域名都行。
2. **内网穿透**（Cloudflare Tunnel 之类）：不用买服务器，但**宿主机不能关机**，只适合面试期临时演示。

---

## 10. 一页纸速查

```bash
# 启动
docker compose up -d
# 看状态
docker compose ps
# 看日志
docker compose logs -f app
# 重启应用
docker compose restart app
# 停（保留数据）
docker compose stop
# 删容器（保留数据卷）
docker compose down
# 彻底重置
docker compose down -v
# 进了容器看看
docker compose exec app sh
```
