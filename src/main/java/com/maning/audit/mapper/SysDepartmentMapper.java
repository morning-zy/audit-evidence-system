package com.maning.audit.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.maning.audit.entity.SysDepartment;

/**
 * 部门 Mapper
 *
 * <p>目前只用到列表查询（给用户表单做下拉），用 BaseMapper 足够，
 * 不写 XML。
 */
public interface SysDepartmentMapper extends BaseMapper<SysDepartment> {
}
