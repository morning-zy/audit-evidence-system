package com.maning.audit.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.maning.audit.common.constant.Enums;
import com.maning.audit.common.context.UserContext;
import com.maning.audit.common.exception.BusinessException;
import com.maning.audit.common.result.PageResult;
import com.maning.audit.common.result.ResultCode;
import com.maning.audit.dto.UserCreateDTO;
import com.maning.audit.dto.UserQuery;
import com.maning.audit.dto.UserUpdateDTO;
import com.maning.audit.entity.SysDepartment;
import com.maning.audit.entity.SysUser;
import com.maning.audit.mapper.SysDepartmentMapper;
import com.maning.audit.mapper.SysUserMapper;
import com.maning.audit.service.UserService;
import com.maning.audit.vo.OptionVO;
import com.maning.audit.vo.UserVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 用户管理实现
 *
 * <h2>三条护栏，都是为了"别把管理员自己关在门外"</h2>
 *
 * <ol>
 *   <li><b>不能停用自己</b>：手一滑把自己停掉，就得改数据库才能登回来</li>
 *   <li><b>不能改自己的角色</b>：主管把自己改成查阅人，用户管理页当场消失，
 *       以后没人能进这个页面 —— 这类问题只会在生产上发生一次，然后就是事故</li>
 *   <li><b>至少保留一个启用的审计主管</b>：两个主管互相停用对方，系统就没人管了。
 *       这条和上面两条不同，它防的不是"自己手滑"，是"两个人同时手滑"</li>
 * </ol>
 *
 * <p>这三条都写在 Service 里而不是靠前端禁用按钮：
 * 前端禁用只挡鼠标，挡不住直接调接口。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private static final String ROLE_ADMIN = "ADMIN";
    private static final int STATUS_ENABLED = 1;

    private final SysUserMapper userMapper;
    private final SysDepartmentMapper deptMapper;
    private final PasswordEncoder passwordEncoder;

    @Override
    public PageResult<UserVO> page(UserQuery query) {
        requireAdmin();

        Page<SysUser> page = new Page<>(query.getPageNum(), query.getPageSize());
        LambdaQueryWrapper<SysUser> w = Wrappers.<SysUser>lambdaQuery()
                .eq(StringUtils.hasText(query.getRole()), SysUser::getRole, query.getRole())
                .eq(query.getStatus() != null, SysUser::getStatus, query.getStatus())
                .and(StringUtils.hasText(query.getKeyword()), q -> q
                        .like(SysUser::getUsername, query.getKeyword())
                        .or().like(SysUser::getRealName, query.getKeyword()))
                .orderByAsc(SysUser::getId);

        Page<SysUser> result = userMapper.selectPage(page, w);
        Map<Long, String> deptNames = deptNameMap();

        List<UserVO> records = result.getRecords().stream()
                .map(u -> toVO(u, deptNames))
                .collect(Collectors.toList());
        return PageResult.of(result.getTotal(), result.getCurrent(), result.getSize(), records);
    }

    @Override
    public Long create(UserCreateDTO dto) {
        requireAdmin();
        String role = dto.getRole().trim().toUpperCase();
        if (!Enums.Role.isValid(role)) {
            throw new BusinessException(ResultCode.ROLE_ILLEGAL, "角色【" + role + "】不存在");
        }

        // 只在未删除的用户里查重。逻辑删除的用户会占着数据库唯一键，
        // 所以这里不做物理删除，只做停用 —— 见 changeStatus 的注释
        Long exists = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, dto.getUsername()));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.USERNAME_EXISTS, "登录账号【" + dto.getUsername() + "】已被占用");
        }

        SysUser user = new SysUser();
        user.setUsername(dto.getUsername().trim());
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setRealName(dto.getRealName().trim());
        user.setEmployeeNo(trimToNull(dto.getEmployeeNo()));
        user.setRole(role);
        user.setDeptId(dto.getDeptId());
        user.setPhone(trimToNull(dto.getPhone()));
        user.setStatus(STATUS_ENABLED);

        userMapper.insert(user);
        log.info("新建用户: {} ({}) 角色 {}", user.getUsername(), user.getRealName(), role);
        return user.getId();
    }

    @Override
    public void update(UserUpdateDTO dto) {
        requireAdmin();
        SysUser target = mustGet(dto.getId());

        String role = dto.getRole().trim().toUpperCase();
        if (!Enums.Role.isValid(role)) {
            throw new BusinessException(ResultCode.ROLE_ILLEGAL, "角色【" + role + "】不存在");
        }

        boolean roleChanged = !role.equals(target.getRole());
        boolean isSelf = Objects.equals(target.getId(), UserContext.getUserId());

        if (roleChanged) {
            // 先判"会不会让主管断档"，再判"是不是在动自己"。
            // 顺序不能反：如果先判 isSelf，那么在只有一名主管时，
            // 他自己降级会先命中 USER_SELF_OPERATION_DENIED，
            // 于是 LAST_ADMIN_DENIED 这条规则永远走不到，成了死代码。
            if (isLastActiveAdmin(target)) {
                throw new BusinessException(ResultCode.LAST_ADMIN_DENIED,
                        "系统至少要保留一个启用的审计主管");
            }
            if (isSelf) {
                throw new BusinessException(ResultCode.USER_SELF_OPERATION_DENIED,
                        "不能修改自己的角色 —— 否则会把自己踢出用户管理页，之后没人能改回来");
            }
        }

        SysUser update = new SysUser();
        update.setId(target.getId());
        update.setRealName(dto.getRealName().trim());
        update.setEmployeeNo(trimToNull(dto.getEmployeeNo()));
        update.setRole(role);
        update.setDeptId(dto.getDeptId());
        update.setPhone(trimToNull(dto.getPhone()));
        userMapper.updateById(update);
    }

    /**
     * 启用 / 停用。
     *
     * <p>没有做物理删除：`sys_user.username` 上有唯一键，
     * 删掉（哪怕是逻辑删）的人仍然占着账号名，新人再也用不了这个名字，
     * 报错还是"账号已存在"——排查起来非常费劲。停用是更安全的等价操作。
     */
    @Override
    public void changeStatus(Long id, Integer status) {
        requireAdmin();
        SysUser target = mustGet(id);

        int s = status == null ? STATUS_ENABLED : status;
        if (s != 0 && s != 1) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "状态只能是 1(启用) 或 0(停用)");
        }
        if (s == 0) {
            // 同样先判断档，再判自伤。
            // 唯一一名主管要停自己时，应该告诉他"系统不能没有主管"，
            // 而不是"不能停用自己"——后者听起来像可以找别人来停，
            // 但实际上没有任何别人有权限。
            if (isLastActiveAdmin(target)) {
                throw new BusinessException(ResultCode.LAST_ADMIN_DENIED,
                        "系统至少要保留一个启用的审计主管");
            }
            if (Objects.equals(target.getId(), UserContext.getUserId())) {
                throw new BusinessException(ResultCode.USER_SELF_OPERATION_DENIED,
                        "不能停用自己的账号");
            }
        }

        SysUser update = new SysUser();
        update.setId(target.getId());
        update.setStatus(s);
        userMapper.updateById(update);
        log.info("用户 {} 状态改为 {}", target.getUsername(), s == 1 ? "启用" : "停用");
    }

    @Override
    public void resetPassword(Long id, String newPassword) {
        requireAdmin();
        SysUser target = mustGet(id);

        SysUser update = new SysUser();
        update.setId(target.getId());
        update.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(update);
        // 不打印密码，只记"谁被重置了"
        log.info("重置用户密码: {}", target.getUsername());
    }

    @Override
    public List<OptionVO> departmentOptions() {
        List<SysDepartment> depts = deptMapper.selectList(Wrappers.<SysDepartment>lambdaQuery()
                .eq(SysDepartment::getStatus, STATUS_ENABLED)
                .orderByAsc(SysDepartment::getId));
        List<OptionVO> options = new ArrayList<>(depts.size());
        for (SysDepartment d : depts) {
            options.add(new OptionVO(String.valueOf(d.getId()), d.getDeptName()));
        }
        return options;
    }

    @Override
    public List<OptionVO> roleOptions() {
        List<OptionVO> options = new ArrayList<>();
        for (Enums.Role r : Enums.Role.values()) {
            String label = r.getDesc();
            // 把复核权标在角色后面：选角色时就知道这个人能签第几级
            Integer level = r.reviewLevelOf();
            if (level != null) {
                label = label + "（可签" + Enums.ReviewLevel.descOf(level) + "）";
            }
            options.add(new OptionVO(r.getCode(), label));
        }
        return options;
    }

    /* ==================================================================
     * 内部工具
     * ================================================================== */

    private void requireAdmin() {
        if (!UserContext.isAdmin()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有审计主管可以管理用户");
        }
    }

    private SysUser mustGet(Long id) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BusinessException(ResultCode.USER_NOT_FOUND);
        }
        return user;
    }

    /**
     * 目标是不是"最后一个启用的审计主管"。
     *
     * <p>只有目标本身是启用状态的 ADMIN 才需要判断 ——
     * 停用一个已经停用的人、或降级一个审计员，都不会让主管断档。
     */
    private boolean isLastActiveAdmin(SysUser target) {
        if (!ROLE_ADMIN.equals(target.getRole())
                || target.getStatus() == null
                || target.getStatus() != STATUS_ENABLED) {
            return false;
        }
        Long activeAdmins = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, ROLE_ADMIN)
                .eq(SysUser::getStatus, STATUS_ENABLED));
        return activeAdmins != null && activeAdmins <= 1;
    }

    private Map<Long, String> deptNameMap() {
        return deptMapper.selectList(Wrappers.<SysDepartment>lambdaQuery())
                .stream()
                .collect(Collectors.toMap(SysDepartment::getId, SysDepartment::getDeptName,
                        (a, b) -> a));
    }

    private UserVO toVO(SysUser u, Map<Long, String> deptNames) {
        UserVO vo = new UserVO();
        vo.setId(u.getId());
        vo.setUsername(u.getUsername());
        vo.setRealName(u.getRealName());
        vo.setEmployeeNo(u.getEmployeeNo());
        vo.setRole(u.getRole());
        vo.setRoleName(Enums.Role.descOf(u.getRole()));
        vo.setDeptId(u.getDeptId());
        vo.setDeptName(u.getDeptId() == null ? null : deptNames.get(u.getDeptId()));
        vo.setPhone(u.getPhone());
        vo.setStatus(u.getStatus());
        vo.setLastLogin(u.getLastLogin());
        vo.setCreateTime(u.getCreateTime());
        return vo;
    }

    private static String trimToNull(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        return s.trim();
    }
}
