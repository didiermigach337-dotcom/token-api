package com.tokenapi.service.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;

/**
 * JwtUtil 单元测试。
 */
class JwtUtilTest {

    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() {
        jwtUtil = new JwtUtil();
        // 至少 256bit（32字节）的密钥
        ReflectionTestUtils.setField(jwtUtil, "secret",
                "test-jwt-secret-must-be-at-least-256-bits-long!!");
        ReflectionTestUtils.setField(jwtUtil, "expiration", 3600L);
    }

    @Test
    void generateToken_thenParse_shouldReturnCorrectClaims() {
        String token = jwtUtil.generateToken(42L, "pro");

        assertThat(jwtUtil.getUserId(token)).isEqualTo(42L);
        assertThat(jwtUtil.getPlan(token)).isEqualTo("pro");
        assertThat(jwtUtil.isValid(token)).isTrue();
    }

    @Test
    void isValid_shouldReturnFalse_forGarbage() {
        assertThat(jwtUtil.isValid("not.a.jwt")).isFalse();
        assertThat(jwtUtil.isValid("")).isFalse();
        assertThat(jwtUtil.isValid("Bearer abc")).isFalse();
    }

    @Test
    void parseToken_shouldThrow_forInvalidToken() {
        assertThatThrownBy(() -> jwtUtil.parseToken("invalid.token.here"))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void getExpiration_shouldReturnConfiguredValue() {
        assertThat(jwtUtil.getExpiration()).isEqualTo(3600L);
    }

    @Test
    void generateToken_withAdminPlan_shouldWorkCorrectly() {
        String token = jwtUtil.generateToken(1L, "admin");
        assertThat(jwtUtil.getPlan(token)).isEqualTo("admin");
    }
}
