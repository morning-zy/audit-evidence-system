package com.maning.audit.controller;

import com.maning.audit.annotation.Log;
import com.maning.audit.common.result.PageResult;
import com.maning.audit.common.result.Result;
import com.maning.audit.dto.UserCreateDTO;
import com.maning.audit.dto.UserPasswordDTO;
import com.maning.audit.dto.UserQuery;
import com.maning.audit.dto.UserUpdateDTO;
import com.maning.audit.service.UserService;
import com.maning.audit.vo.OptionVO;
import com.maning.audit.vo.UserVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 系统用户接口
 *
 * <p>写操作全部带 {@code @Log}：建账号、改角色、停用、重置密码都是"谁有权做什么"的变更，
 * 事后必须能查到是谁在什么时候做的。这是内控里"职责分离"能被验证的前提 ——
 * 查不到人，制度就只是纸面制度。
 */
@Tag(name = "07-系统用户", description = "事务所人员的账号与岗位配置（仅审计主管）")
@RestController
@RequestMapping("/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @Operation(summary = "分页查询用户")
    @GetMapping("/page")
    public Result<PageResult<UserVO>> page(UserQuery query) {
        return Result.success(userService.page(query));
    }

    @Operation(summary = "新建用户")
    @Log(module = "用户管理", value = "新建用户")
    @PostMapping
    public Result<Long> create(@Valid @RequestBody UserCreateDTO dto) {
        return Result.success("创建成功", userService.create(dto));
    }

    @Operation(summary = "修改用户", description = "不含账号与密码；不能修改自己的角色")
    @Log(module = "用户管理", value = "修改用户")
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody UserUpdateDTO dto) {
        dto.setId(id);
        userService.update(dto);
        return Result.success("修改成功", null);
    }

    @Operation(summary = "启用/停用", description = "停用而不是删除：账号名仍被占用，避免同名重建")
    @Log(module = "用户管理", value = "启用停用用户")
    @PutMapping("/{id}/status")
    public Result<Void> changeStatus(@PathVariable Long id, @RequestParam Integer status) {
        userService.changeStatus(id, status);
        return Result.success("状态更新成功", null);
    }

    @Operation(summary = "重置密码")
    @Log(module = "用户管理", value = "重置密码")
    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody UserPasswordDTO dto) {
        userService.resetPassword(id, dto.getNewPassword());
        return Result.success("密码已重置", null);
    }

    @Operation(summary = "部门下拉")
    @GetMapping("/departments")
    public Result<List<OptionVO>> departments() {
        return Result.success(userService.departmentOptions());
    }

    @Operation(summary = "角色下拉", description = "取值来自枚举，前端不硬编码")
    @GetMapping("/roles")
    public Result<List<OptionVO>> roles() {
        return Result.success(userService.roleOptions());
    }
}
