package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.domain.dto.LoginRequest;
import com.tokenapi.service.domain.dto.LoginResponse;
import com.tokenapi.service.domain.dto.RefreshTokenRequest;
import com.tokenapi.service.domain.dto.RegisterRequest;
import com.tokenapi.service.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 用户鉴权接口（无需 JWT，网关白名单放行）。
 * API Key 管理已迁移至 {@code /v1/user/keys}，此处不再重复。
 */
@RestController
@RequestMapping("/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    /** 注册 */
    @PostMapping("/register")
    public Result<Void> register(@RequestBody @Valid RegisterRequest req) {
        authService.register(req);
        return Result.ok("注册成功", null);
    }

    /** 登录，返回 JWT + Refresh Token */
    @PostMapping("/login")
    public Result<LoginResponse> login(@RequestBody @Valid LoginRequest req) {
        return Result.ok(authService.login(req));
    }

    /**
     * 刷新 Token —— 用 Refresh Token 换新的 Access Token + Refresh Token。
     * 旧 Refresh Token 立即失效（Token Rotation 防重放）。
     */
    @PostMapping("/refresh")
    public Result<LoginResponse> refresh(@RequestBody @Valid RefreshTokenRequest req) {
        return Result.ok(authService.refresh(req.getRefreshToken()));
    }
}
