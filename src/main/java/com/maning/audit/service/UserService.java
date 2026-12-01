package com.maning.audit.service;

import com.maning.audit.common.result.PageResult;
import com.maning.audit.dto.UserCreateDTO;
import com.maning.audit.dto.UserQuery;
import com.maning.audit.dto.UserUpdateDTO;
import com.maning.audit.vo.OptionVO;
import com.maning.audit.vo.UserVO;

import java.util.List;

/**
 * 用户管理服务
 *
 * <h2>为什么角色不让用户自定义</h2>
 *
 * <p>这个系统里"角色"不是装饰，是<b>制度</b>：
 * 项目负责人签详细复核、部门经理签一般复核、主任会计师签重点复核 ——
 * 这个对应关系来自《会计师事务所质量管理准则第 5101 号》的三级复核制度。
 * 允许事务所自己造角色，等于允许把三级复核改成两级或改成一个人签，
 * 那这套系统存在的意义就没了。
 *
 * <p>所以边界划在这里：<b>角色是固定的六种，用户是可以自由增删改的</b>。
 * 事务所要做的不是"定义角色"，而是"把所里的人按岗位建进来"。
 */
public interface UserService {

    /** 分页查询（仅审计主管） */
    PageResult<UserVO> page(UserQuery query);

    /** 新建用户，返回新用户 ID（仅审计主管） */
    Long create(UserCreateDTO dto);

    /** 修改姓名/工号/部门/手机/角色（仅审计主管） */
    void update(UserUpdateDTO dto);

    /** 启用或停用（仅审计主管，不能停用自己） */
    void changeStatus(Long id, Integer status);

    /** 重置密码（仅审计主管） */
    void resetPassword(Long id, String newPassword);

    /** 部门下拉 */
    List<OptionVO> departmentOptions();

    /** 角色下拉：取值来自 Enums.Role，前后端不各写一份 */
    List<OptionVO> roleOptions();
}
