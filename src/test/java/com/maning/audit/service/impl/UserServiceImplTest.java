package com.maning.audit.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.maning.audit.common.constant.Enums;
import com.maning.audit.common.context.UserContext;
import com.maning.audit.common.exception.BusinessException;
import com.maning.audit.common.result.ResultCode;
import com.maning.audit.dto.UserCreateDTO;
import com.maning.audit.dto.UserQuery;
import com.maning.audit.dto.UserUpdateDTO;
import com.maning.audit.entity.SysDepartment;
import com.maning.audit.entity.SysUser;
import com.maning.audit.mapper.SysDepartmentMapper;
import com.maning.audit.mapper.SysUserMapper;
import com.maning.audit.vo.OptionVO;
import com.maning.audit.vo.UserVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 用户管理服务单元测试
 *
 * <h2>这个测试真正在守什么</h2>
 *
 * <p>不是"能不能新建用户"——那个功能谁写都不会错。守的是<b>三道把自己锁在门外的护栏</b>：
 * 不能停用自己、不能改自己的角色、不能把最后一个审计主管降级或停用。
 * 这三条都是"错了就再也回不来"的操作，只能在单元测试里穷举，
 * 不能指望上线后有人手滑一次来验证。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("用户管理服务")
class UserServiceImplTest {

    @Mock
    private SysUserMapper userMapper;
    @Mock
    private SysDepartmentMapper deptMapper;

    /** 用真实的 BCrypt：要断言的是"存进库的确实是密文"，用 mock 断言不了 */
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();

    private UserServiceImpl userService;

    @BeforeEach
    void setUp() {
        userService = new UserServiceImpl(userMapper, deptMapper, encoder);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private void loginAs(long userId, Enums.Role role) {
        UserContext.set(new UserContext.LoginUser(userId, "u" + userId, "测试" + userId, role.getCode()));
    }

    private SysUser user(long id, String username, String realName, String role, int status) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername(username);
        u.setRealName(realName);
        u.setRole(role);
        u.setStatus(status);
        u.setDeptId(1L);
        return u;
    }

    private UserCreateDTO createDTO(String username, String role) {
        UserCreateDTO dto = new UserCreateDTO();
        dto.setUsername(username);
        dto.setPassword("123456");
        dto.setRealName("陈立");
        dto.setEmployeeNo("E2011");
        dto.setRole(role);
        dto.setDeptId(1L);
        dto.setPhone("13900000000");
        return dto;
    }

    /* ==================================================================
     * 一、权限：不是主管一步都动不了
     * ================================================================== */

    @Nested
    @DisplayName("权限")
    class Permission {

        @Test
        @DisplayName("审计员查用户列表 -> 拒绝")
        void auditorCannotPage() {
            loginAs(3L, Enums.Role.AUDITOR);
            assertThatThrownBy(() -> userService.page(new UserQuery()))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getCode())
                    .isEqualTo(ResultCode.FORBIDDEN.getCode());
            verify(userMapper, never()).selectPage(any(), any());
        }

        @Test
        @DisplayName("项目负责人也不能建账号：复核权和系统管理权是两件事")
        void leaderCannotCreate() {
            loginAs(7L, Enums.Role.LEADER);
            assertThatThrownBy(() -> userService.create(createDTO("chenli", "AUDITOR")))
                    .isInstanceOf(BusinessException.class);
            verify(userMapper, never()).insert(any(SysUser.class));
        }
    }

    /* ==================================================================
     * 二、新建
     * ================================================================== */

    @Nested
    @DisplayName("新建用户")
    class Create {

        @Test
        @DisplayName("密码落库是 BCrypt 密文，不是明文")
        void passwordIsHashed() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectCount(any())).thenReturn(0L);

            userService.create(createDTO("chenli", "AUDITOR"));

            ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
            verify(userMapper).insert(captor.capture());
            SysUser saved = captor.getValue();

            assertThat(saved.getPassword()).isNotEqualTo("123456");
            assertThat(saved.getPassword()).startsWith("$2a$");
            assertThat(encoder.matches("123456", saved.getPassword())).isTrue();
            assertThat(saved.getStatus()).isEqualTo(1);
            assertThat(saved.getUsername()).isEqualTo("chenli");
        }

        @Test
        @DisplayName("账号重复 -> 拒绝，且不落库")
        void duplicateUsername() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectCount(any())).thenReturn(1L);

            assertThatThrownBy(() -> userService.create(createDTO("lisi", "AUDITOR")))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("已被占用");
            verify(userMapper, never()).insert(any(SysUser.class));
        }

        @Test
        @DisplayName("角色不存在 -> 拒绝（防止前端传个 'ROOT' 进来）")
        void illegalRole() {
            loginAs(1L, Enums.Role.ADMIN);

            assertThatThrownBy(() -> userService.create(createDTO("chenli", "ROOT")))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getCode())
                    .isEqualTo(ResultCode.ROLE_ILLEGAL.getCode());
            verify(userMapper, never()).insert(any(SysUser.class));
        }

        @Test
        @DisplayName("角色大小写不敏感：传 auditor 存成 AUDITOR")
        void roleNormalizedToUpperCase() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectCount(any())).thenReturn(0L);

            userService.create(createDTO("chenli", " auditor "));

            ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
            verify(userMapper).insert(captor.capture());
            assertThat(captor.getValue().getRole()).isEqualTo("AUDITOR");
        }
    }

    /* ==================================================================
     * 三、把自己锁在门外的三种姿势
     * ================================================================== */

    @Nested
    @DisplayName("自锁保护")
    class SelfLock {

        @Test
        @DisplayName("改自己的角色 -> 拒绝：改完用户管理页就消失了")
        void cannotChangeOwnRole() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(1L)).thenReturn(
                    user(1L, "admin", "林远", "ADMIN", 1));
            // 显式声明"还有一名启用的主管"，否则 Mockito 对 Long 默认返回 0，
            // 会被判成"唯一主管"，先命中 LAST_ADMIN_DENIED
            when(userMapper.selectCount(any())).thenReturn(2L);

            UserUpdateDTO dto = new UserUpdateDTO();
            dto.setId(1L);
            dto.setRealName("林远");
            dto.setRole("VIEWER");

            assertThatThrownBy(() -> userService.update(dto))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不能修改自己的角色");
            verify(userMapper, never()).updateById(any(SysUser.class));
        }

        @Test
        @DisplayName("改自己的姓名不算改角色，放行")
        void canRenameSelf() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(1L)).thenReturn(
                    user(1L, "admin", "林远", "ADMIN", 1));

            UserUpdateDTO dto = new UserUpdateDTO();
            dto.setId(1L);
            dto.setRealName("林远之");
            dto.setRole("ADMIN");

            userService.update(dto);
            verify(userMapper).updateById(any(SysUser.class));
        }

        @Test
        @DisplayName("唯一主管把自己降级 -> 拒绝：系统会没人管")
        void cannotDemoteSoleAdmin() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(1L)).thenReturn(
                    user(1L, "admin", "林远", "ADMIN", 1));
            when(userMapper.selectCount(any())).thenReturn(1L);

            UserUpdateDTO dto = new UserUpdateDTO();
            dto.setId(1L);
            dto.setRealName("林远");
            dto.setRole("AUDITOR");

            assertThatThrownBy(() -> userService.update(dto))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getCode())
                    .isEqualTo(ResultCode.LAST_ADMIN_DENIED.getCode());
        }

        @Test
        @DisplayName("还有别的主管时也不能改自己角色 -> 拒绝：会把自己踢出管理页")
        void cannotDemoteSelfWhenOtherAdminExists() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(1L)).thenReturn(
                    user(1L, "admin", "林远", "ADMIN", 1));
            when(userMapper.selectCount(any())).thenReturn(2L);

            UserUpdateDTO dto = new UserUpdateDTO();
            dto.setId(1L);
            dto.setRealName("林远");
            dto.setRole("AUDITOR");

            assertThatThrownBy(() -> userService.update(dto))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getCode())
                    .isEqualTo(ResultCode.USER_SELF_OPERATION_DENIED.getCode());
        }

        @Test
        @DisplayName("还有别的主管时停用自己 -> 拒绝：会把自己锁在外面")
        void cannotDisableSelfWhenOtherAdminExists() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(1L)).thenReturn(
                    user(1L, "admin", "林远", "ADMIN", 1));
            when(userMapper.selectCount(any())).thenReturn(2L);

            assertThatThrownBy(() -> userService.changeStatus(1L, 0))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不能停用自己的账号");
        }

        @Test
        @DisplayName("唯一主管停用自己 -> 拒绝，且给出的是'不能没有主管'而不是'不能停自己'")
        void cannotDisableSoleAdmin() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(1L)).thenReturn(
                    user(1L, "admin", "林远", "ADMIN", 1));
            when(userMapper.selectCount(any())).thenReturn(1L);

            assertThatThrownBy(() -> userService.changeStatus(1L, 0))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("至少要保留一个启用的审计主管");
        }

        @Test
        @DisplayName("两个主管时可以停用另一个 -> 放行（这才是真实可走通的路径）")
        void canDisableOtherAdminWhenTwoExist() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(2L)).thenReturn(
                    user(2L, "zhangsan", "张三", "ADMIN", 1));
            when(userMapper.selectCount(any())).thenReturn(2L);

            userService.changeStatus(2L, 0);

            ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
            verify(userMapper).updateById(captor.capture());
            assertThat(captor.getValue().getStatus()).isZero();
        }

        @Test
        @DisplayName("停用一个普通审计员 -> 放行")
        void canDisableAuditor() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(3L)).thenReturn(
                    user(3L, "lisi", "李四", "AUDITOR", 1));

            userService.changeStatus(3L, 0);

            ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
            verify(userMapper).updateById(captor.capture());
            assertThat(captor.getValue().getStatus()).isZero();
        }

        @Test
        @DisplayName("停用一个已经是停用状态的主管 -> 放行（他本来就没占着名额）")
        void disableAlreadyDisabledAdmin() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(2L)).thenReturn(
                    user(2L, "zhangsan", "张三", "ADMIN", 0));

            userService.changeStatus(2L, 0);
            verify(userMapper).updateById(any(SysUser.class));
        }
    }

    /* ==================================================================
     * 四、重置密码与列表
     * ================================================================== */

    @Nested
    @DisplayName("重置密码")
    class ResetPassword {

        @Test
        @DisplayName("新密码同样走 BCrypt")
        void resetHashesPassword() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(3L)).thenReturn(
                    user(3L, "lisi", "李四", "AUDITOR", 1));

            userService.resetPassword(3L, "newPass123");

            ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
            verify(userMapper).updateById(captor.capture());
            assertThat(encoder.matches("newPass123", captor.getValue().getPassword())).isTrue();
            assertThat(encoder.matches("123456", captor.getValue().getPassword())).isFalse();
        }

        @Test
        @DisplayName("用户不存在 -> 明确报错，不是静默成功")
        void resetUnknownUser() {
            loginAs(1L, Enums.Role.ADMIN);
            when(userMapper.selectById(99L)).thenReturn(null);

            assertThatThrownBy(() -> userService.resetPassword(99L, "newPass123"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getCode())
                    .isEqualTo(ResultCode.USER_NOT_FOUND.getCode());
        }
    }

    @Nested
    @DisplayName("列表与下拉")
    class ListAndOptions {

        @Test
        @DisplayName("列表带出部门名与角色中文名（前端不做翻译）")
        void pageFillsNames() {
            loginAs(1L, Enums.Role.ADMIN);

            Page<SysUser> mpPage = new Page<>(1, 10);
            mpPage.setTotal(1);
            mpPage.setRecords(List.of(user(3L, "lisi", "李四", "AUDITOR", 1)));
            when(userMapper.selectPage(any(), any())).thenReturn(mpPage);

            SysDepartment dept = new SysDepartment();
            dept.setId(1L);
            dept.setDeptName("审计一部");
            when(deptMapper.selectList(any())).thenReturn(List.of(dept));

            var result = userService.page(new UserQuery());

            assertThat(result.getTotal()).isEqualTo(1L);
            UserVO vo = result.getRecords().get(0);
            assertThat(vo.getRoleName()).isEqualTo("审计员");
            assertThat(vo.getDeptName()).isEqualTo("审计一部");
        }

        @Test
        @DisplayName("角色下拉标注复核权：选角色时就知道这人能签第几级")
        void roleOptionsCarryReviewRight() {
            List<OptionVO> options = userService.roleOptions();

            assertThat(options).extracting(OptionVO::getValue)
                    .containsExactly("ADMIN", "AUDITOR", "LEADER", "MANAGER", "PARTNER", "VIEWER");
            assertThat(labelOf(options, "LEADER")).contains("详细复核");
            assertThat(labelOf(options, "MANAGER")).contains("一般复核");
            assertThat(labelOf(options, "PARTNER")).contains("重点复核");
            // 审计员只编制、查阅人只读，不该出现复核权标注
            assertThat(labelOf(options, "AUDITOR")).doesNotContain("复核");
        }

        @Test
        @DisplayName("部门下拉只给启用中的部门")
        void departmentOptionsOnlyEnabled() {
            lenient().when(deptMapper.selectList(any())).thenReturn(List.of());

            assertThat(userService.departmentOptions()).isEmpty();
            verify(deptMapper).selectList(any());
        }

        private String labelOf(List<OptionVO> options, String value) {
            return options.stream()
                    .filter(o -> o.getValue().equals(value))
                    .findFirst()
                    .map(OptionVO::getLabel)
                    .orElse("");
        }
    }
}
