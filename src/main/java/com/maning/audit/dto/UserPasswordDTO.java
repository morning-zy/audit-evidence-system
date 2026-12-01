package com.maning.audit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 重置密码入参
 *
 * <p>单独一个接口而不是塞进"修改用户"，理由见 {@link UserCreateDTO} 的类注释：
 * 改密码是敏感操作，要能从操作日志里单独查出来。
 */
@Data
@Schema(description = "重置密码")
public class UserPasswordDTO {

    @Schema(description = "新密码，6-32 位", example = "123456")
    @NotBlank(message = "新密码不能为空")
    @Size(min = 6, max = 32, message = "密码长度需在 6-32 位之间")
    private String newPassword;
}
