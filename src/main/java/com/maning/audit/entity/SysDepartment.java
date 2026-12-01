package com.maning.audit.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 部门
 *
 * <p>这个实体之前一直缺着：`sys_department` 表建了、数据也插了，
 * 但代码里只用到 `dept_id` 这个数字，从没读过部门名。
 * 用户管理页要显示"这个人是哪个部门的"，才把它补上。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_department")
public class SysDepartment extends BaseEntity {

    private String deptCode;

    private String deptName;

    private Long parentId;

    private Long leaderId;

    /** 1启用 0停用 */
    private Integer status;
}
