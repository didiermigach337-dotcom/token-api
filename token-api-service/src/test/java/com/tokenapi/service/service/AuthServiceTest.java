package com.tokenapi.service.service;

import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.dto.LoginRequest;
import com.tokenapi.service.domain.dto.LoginResponse;
import com.tokenapi.service.domain.dto.RegisterRequest;
import com.tokenapi.service.domain.entity.Plan;
import com.tokenapi.service.domain.entity.User;
import com.tokenapi.service.repository.PlanRepository;
import com.tokenapi.service.repository.UserApiKeyRepository;
import com.tokenapi.service.repository.UserRepository;
import com.tokenapi.service.util.JwtUtil;
import com.tokenapi.service.util.PasswordUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AuthService 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository       userRepository;
    @Mock private UserApiKeyRepository userApiKeyRepository;
    @Mock private PlanRepository       planRepository;
    @Mock private PasswordUtil         passwordUtil;
    @Mock private JwtUtil              jwtUtil;
    @Mock private StringRedisTemplate  redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;

    @InjectMocks
    private AuthService authService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(authService, "refreshExpirationSeconds", 2592000L);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
    }

    // ── 注册 ─────────────────────────────────────────────────────────────────

    @Test
    void register_newEmail_shouldSucceed() {
        RegisterRequest req = new RegisterRequest();
        req.setEmail("user@test.com");
        req.setPassword("password123");

        when(userRepository.existsByEmail("user@test.com")).thenReturn(false);
        when(passwordUtil.encode("password123")).thenReturn("$2a$hash");

        assertThatNoException().isThrownBy(() -> authService.register(req));
        verify(userRepository).save(any(User.class));
    }

    @Test
    void register_duplicateEmail_shouldThrow409() {
        RegisterRequest req = new RegisterRequest();
        req.setEmail("exists@test.com");
        req.setPassword("pass");

        when(userRepository.existsByEmail("exists@test.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已注册");
    }

    // ── 登录 ─────────────────────────────────────────────────────────────────

    @Test
    void login_validCredentials_shouldReturnTokens() {
        LoginRequest req = new LoginRequest();
        req.setEmail("user@test.com");
        req.setPassword("password123");

        User user = new User();
        user.setId(1L);
        user.setEmail("user@test.com");
        user.setPasswordHash("$2a$hash");
        user.setStatus(1);
        user.setPlanId(1);

        Plan plan = new Plan();
        plan.setId(1);

        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));
        when(passwordUtil.matches("password123", "$2a$hash")).thenReturn(true);
        when(planRepository.findById(1)).thenReturn(Optional.of(plan));
        when(jwtUtil.generateToken(1L, "free")).thenReturn("access.token.here");
        when(jwtUtil.getExpiration()).thenReturn(86400L);

        LoginResponse resp = authService.login(req);

        assertThat(resp.getAccessToken()).isEqualTo("access.token.here");
        assertThat(resp.getRefreshToken()).isNotNull().isNotEmpty();
        assertThat(resp.getPlan()).isEqualTo("free");
    }

    @Test
    void login_wrongPassword_shouldThrow400() {
        LoginRequest req = new LoginRequest();
        req.setEmail("user@test.com");
        req.setPassword("wrong");

        User user = new User();
        user.setId(1L);
        user.setPasswordHash("$2a$hash");
        user.setStatus(1);

        when(userRepository.findByEmail("user@test.com")).thenReturn(Optional.of(user));
        when(passwordUtil.matches("wrong", "$2a$hash")).thenReturn(false);

        assertThatThrownBy(() -> authService.login(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("密码错误");
    }

    @Test
    void login_disabledUser_shouldThrow403() {
        LoginRequest req = new LoginRequest();
        req.setEmail("banned@test.com");
        req.setPassword("pass");

        User user = new User();
        user.setId(2L);
        user.setPasswordHash("$2a$hash");
        user.setStatus(0); // 禁用

        when(userRepository.findByEmail("banned@test.com")).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> authService.login(req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("禁用");
    }

    // ── Refresh Token ─────────────────────────────────────────────────────────

    @Test
    void refresh_validToken_shouldReturnNewTokens() {
        when(valueOps.get("refresh_token:validtoken123")).thenReturn("1:free");

        User user = new User();
        user.setId(1L);
        user.setEmail("u@test.com");
        user.setNickname("u");
        user.setStatus(1);
        user.setPlanId(1);

        Plan plan = new Plan();
        plan.setId(1);

        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(planRepository.findById(1)).thenReturn(Optional.of(plan));
        when(jwtUtil.generateToken(1L, "free")).thenReturn("new.access.token");
        when(jwtUtil.getExpiration()).thenReturn(86400L);

        LoginResponse resp = authService.refresh("validtoken123");

        assertThat(resp.getAccessToken()).isEqualTo("new.access.token");
        // 旧 token 应被删除
        verify(redisTemplate).delete("refresh_token:validtoken123");
    }

    @Test
    void refresh_expiredToken_shouldThrow401() {
        when(valueOps.get("refresh_token:expiredtoken")).thenReturn(null);

        assertThatThrownBy(() -> authService.refresh("expiredtoken"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("失效");
    }
}
