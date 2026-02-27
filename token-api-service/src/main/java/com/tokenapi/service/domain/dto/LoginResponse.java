package com.tokenapi.service.domain.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginResponse {

    private Long   userId;
    private String email;
    private String nickname;
    private String plan;

    /** JWT Access Token */
    private String accessToken;

    /** Access Token 有效期（秒） */
    private long   expiresIn;

    /**
     * Refresh Token（UUID，存 Redis 30 天）。
     * 用于在 Access Token 过期后换取新 Token，避免用户重新登录。
     */
    private String refreshToken;
}
