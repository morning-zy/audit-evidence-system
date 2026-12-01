package com.maning.audit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改用户入参（不含账号与密码）
 */
@Data
@Schema(description = "修改用户")
public class UserUpdateDTO {

    /** 由路径参数填充，不要求请求体携带，所以这里不加 @NotNull */
    @Schema(description = "用户 ID", example = "3")
    private Long id;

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
