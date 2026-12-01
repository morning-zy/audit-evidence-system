package com.maning.audit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 新建用户入参
 *
 * <h2>为什么新建和修改分成两个 DTO</h2>
 *
 * <p>新建要账号和密码，修改不能改这两样：账号是登录凭证，改了等于换人；
 * 密码走单独的「重置密码」接口——这样每次改密码都能单独留一条操作日志，
 * 底稿要能回答「这个账号的密码是谁在什么时候重置的」。
 * 用一个 DTO 加"新增时必填、修改时忽略"的注解做不到，只能靠代码里 if，
 * 而 if 是最容易被后来的人改错的地方。
 */
@Data
@Schema(description = "新建用户")
public class UserCreateDTO {

    @Schema(description = "登录账号，字母数字下划线，4-32 位", example = "chenli")
    @NotBlank(message = "登录账号不能为空")
    @Pattern(regexp = "^[A-Za-z0-9_]{4,32}$", message = "登录账号只能是 4-32 位字母、数字或下划线")
    private String username;

    @Schema(description = "初始密码，6-32 位", example = "123456")
    @NotBlank(message = "初始密码不能为空")
    @Size(min = 6, max = 32, message = "密码长度需在 6-32 位之间")
    private String password;

    @Schema(description = "真实姓名", example = "陈立")
    @NotBlank(message = "真实姓名不能为空")
    @Size(max = 64, message = "姓名不能超过 64 个字符")
    private String realName;

    @Schema(description = "工号", example = "E2011")
    @Size(max = 32, message = "工号不能超过 32 个字符")
    private String employeeNo;

    @Schema(description = "角色：ADMIN/AUDITOR/LEADER/MANAGER/PARTNER/VIEWER", example = "AUDITOR")
    @NotBlank(message = "角色不能为空")
    private String role;

    @Schema(description = "所属部门 ID", example = "1")
    private Long deptId;

    @Schema(description = "手机号", example = "13900000000")
    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "手机号格式不正确")
    private String phone;
}
