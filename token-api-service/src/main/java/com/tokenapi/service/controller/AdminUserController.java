package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.domain.dto.AdminUpdateUserRequest;
import com.tokenapi.service.domain.entity.User;
import com.tokenapi.service.service.AdminUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

/**
 * Admin 用户管理接口（所有路径受 AdminAuthInterceptor 保护，需 X-User-Plan=admin）。
 *
 * <pre>
 *   GET    /v1/admin/users               — 分页列表
 *   GET    /v1/admin/users/{id}          — 用户详情
 *   PUT    /v1/admin/users/{id}/plan     — 修改套餐
 *   POST   /v1/admin/users/{id}/disable  — 禁用
 *   POST   /v1/admin/users/{id}/enable   — 启用
 * </pre>
 */
@RestController
@RequestMapping("/v1/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService adminUserService;

    /**
     * GET /v1/admin/users?email=&page=0&size=20
     */
    @GetMapping
    public Result<Page<User>> listUsers(
            @RequestParam(required = false) String email,
            @RequestParam(defaultValue = "0")  int page,
            @RequestParam(defaultValue = "20") int size) {
        return Result.ok(adminUserService.listUsers(email, page, size));
    }

    /**
     * GET /v1/admin/users/{id}
     */
    @GetMapping("/{id}")
    public Result<User> getUser(@PathVariable Long id) {
        User user = adminUserService.getUser(id);
        user.setPasswordHash(null); // 不暴露哈希
        return Result.ok(user);
    }

    /**
     * PUT /v1/admin/users/{id}/plan  Body: { "planId": 2 }
     */
    @PutMapping("/{id}/plan")
    public Result<Void> updatePlan(
            @PathVariable Long id,
            @Valid @RequestBody AdminUpdateUserRequest req) {
        adminUserService.updatePlan(id, req.getPlanId());
        return Result.ok(null);
    }

    /**
     * POST /v1/admin/users/{id}/disable
     */
    @PostMapping("/{id}/disable")
    public Result<Void> disable(@PathVariable Long id) {
        adminUserService.disableUser(id);
        return Result.ok(null);
    }

    /**
     * POST /v1/admin/users/{id}/enable
     */
    @PostMapping("/{id}/enable")
    public Result<Void> enable(@PathVariable Long id) {
        adminUserService.enableUser(id);
        return Result.ok(null);
    }
}
