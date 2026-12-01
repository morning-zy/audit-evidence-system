package com.maning.audit.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 下拉选项（部门 / 角色共用）
 *
 * <p>value 和 label 分开，是为了让前端只负责渲染、不负责翻译：
 * 角色编码（AUDITOR）和中文名（审计员）的对应关系只在 {@code Enums.Role} 里写一次，
 * 前端不硬编码一份，否则改角色名要同时改前后端两处，迟早漂移。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "下拉选项")
public class OptionVO {

    @Schema(description = "取值", example = "AUDITOR")
    private String value;

    @Schema(description = "显示文本", example = "审计员")
    private String label;
}
