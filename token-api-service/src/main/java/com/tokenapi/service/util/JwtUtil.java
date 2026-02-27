package com.tokenapi.service.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具类（JJWT 0.12.x API）。
 *
 * <p>Payload：
 * <ul>
 *   <li>sub  → userId（String）</li>
 *   <li>plan → 套餐名称</li>
 *   <li>iat  → 签发时间</li>
 *   <li>exp  → 过期时间</li>
 * </ul>
 */
@Slf4j
@Component
public class JwtUtil {

    @Value("${token-api.jwt.secret}")
    private String secret;

    @Value("${token-api.jwt.expiration}")
    private long expiration; // 秒

    // ── 签发 ──────────────────────────────────────────────────────────────────

    public String generateToken(Long userId, String plan) {
        Date now    = new Date();
        Date expire = new Date(now.getTime() + expiration * 1000L);

        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("plan", plan)
                .issuedAt(now)
                .expiration(expire)
                .signWith(getKey())
                .compact();
    }

    // ── 解析 ──────────────────────────────────────────────────────────────────

    /**
     * 解析 Token，返回 Claims；非法或过期时抛出 {@link JwtException}。
     */
    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long getUserId(String token) {
        return Long.parseLong(parseToken(token).getSubject());
    }

    public String getPlan(String token) {
        return parseToken(token).get("plan", String.class);
    }

    /**
     * 校验 Token 是否有效（不抛出异常版本，返回 boolean）。
     */
    public boolean isValid(String token) {
        try {
            parseToken(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("Invalid JWT: {}", e.getMessage());
            return false;
        }
    }

    public long getExpiration() {
        return expiration;
    }

    // ── 私有 ──────────────────────────────────────────────────────────────────

    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }
}
