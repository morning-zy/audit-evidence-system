package com.maning.audit.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 用户管理查询条件
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "用户查询条件")
public class UserQuery extends PageQuery {

    @Schema(description = "角色筛选", example = "AUDITOR")
    private String role;

    @Schema(description = "状态筛选：1启用 0停用", example = "1")
    private Integer status;
}
