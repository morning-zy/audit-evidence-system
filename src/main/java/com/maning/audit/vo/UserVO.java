package com.maning.audit.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户管理列表项
 *
 * <h2>为什么不直接返回 SysUser</h2>
 *
 * <p>{@code SysUser} 上有 password 字段。虽然它平时是 BCrypt 密文，
 * 但"把实体直接吐给前端"这件事本身就是隐患：哪天有人给实体加了个
 * 手机号、身份证、备注字段，前端不用改就自动收到了。
 * 这里逐字段显式列出，等于强制过一次"这个字段该不该给出去"的判断。
 */
@Data
@Schema(description = "用户信息")
public class UserVO {

    private Long id;
    private String username;
    private String realName;
    private String employeeNo;

    @Schema(description = "角色编码", example = "AUDITOR")
    private String role;

    @Schema(description = "角色中文名", example = "审计员")
    private String roleName;

    private Long deptId;

    @Schema(description = "部门名称")
    private String deptName;

    private String phone;

    @Schema(description = "1启用 0停用")
    private Integer status;

    private LocalDateTime lastLogin;
    private LocalDateTime createTime;
}
