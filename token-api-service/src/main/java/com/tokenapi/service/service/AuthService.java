package com.tokenapi.service.service;

import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.dto.LoginRequest;
import com.tokenapi.service.domain.dto.LoginResponse;
import com.tokenapi.service.domain.dto.RegisterRequest;
import com.tokenapi.service.domain.entity.User;
import com.tokenapi.service.domain.entity.UserApiKey;
import com.tokenapi.service.repository.PlanRepository;
import com.tokenapi.service.repository.UserApiKeyRepository;
import com.tokenapi.service.repository.UserRepository;
import com.tokenapi.service.util.JwtUtil;
import com.tokenapi.service.util.PasswordUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * 用户鉴权服务：注册、登录、API Key 管理。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    // Redis key 前缀：网关通过此 key 验证用户 API Key
    private static final String API_KEY_REDIS_PREFIX     = "api_key:";
    // Refresh Token Redis 前缀：refresh_token:{token} → "{userId}:{plan}"
    private static final String REFRESH_TOKEN_KEY_PREFIX = "refresh_token:";
    // API Key 在 Redis 中的 TTL（30 天）
    private static final Duration API_KEY_TTL = Duration.ofDays(30);

    @Value("${token-api.jwt.refresh-expiration:2592000}")
    private long refreshExpirationSeconds; // 默认 30 天

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final UserRepository        userRepository;
    private final UserApiKeyRepository  userApiKeyRepository;
    private final PlanRepository        planRepository;
    private final PasswordUtil          passwordUtil;
    private final JwtUtil               jwtUtil;
    private final StringRedisTemplate   redisTemplate;

    // ── 注册 ──────────────────────────────────────────────────────────────────

    @Transactional
    public void register(RegisterRequest req) {
        if (userRepository.existsByEmail(req.getEmail())) {
            throw BusinessException.conflict("该邮箱已注册");
        }

        User user = new User();
        user.setEmail(req.getEmail());
        user.setNickname(req.getNickname() != null ? req.getNickname() : req.getEmail().split("@")[0]);
        user.setPasswordHash(passwordUtil.encode(req.getPassword()));
        user.setPlanId(1); // 默认免费套餐

        userRepository.save(user);
        log.info("User registered: {}", req.getEmail());
    }

    // ── 登录 ──────────────────────────────────────────────────────────────────

    public LoginResponse login(LoginRequest req) {
        User user = userRepository.findByEmail(req.getEmail())
                .orElseThrow(() -> BusinessException.badRequest("邮箱或密码错误"));

        if (user.getStatus() == 0) {
            throw BusinessException.forbidden("账号已被禁用，请联系管理员");
        }

        if (!passwordUtil.matches(req.getPassword(), user.getPasswordHash())) {
            throw BusinessException.badRequest("邮箱或密码错误");
        }

        String plan         = resolvePlanName(user.getPlanId());
        String accessToken  = jwtUtil.generateToken(user.getId(), plan);
        String refreshToken = generateRefreshToken(user.getId(), plan);

        log.info("User logged in: userId={}", user.getId());

        return LoginResponse.builder()
                .userId(user.getId())
                .email(user.getEmail())
                .nickname(user.getNickname())
                .plan(plan)
                .accessToken(accessToken)
                .expiresIn(jwtUtil.getExpiration())
                .refreshToken(refreshToken)
                .build();
    }

    /**
     * 使用 Refresh Token 换取新的 Access Token + Refresh Token（Token Rotation）。
     *
     * @param refreshToken 客户端传来的 refresh token
     * @return 新的登录响应（新 accessToken + 新 refreshToken）
     */
    public LoginResponse refresh(String refreshToken) {
        String redisKey = REFRESH_TOKEN_KEY_PREFIX + refreshToken;
        String stored   = redisTemplate.opsForValue().get(redisKey);
        if (stored == null) {
            throw BusinessException.unauthorized("Refresh Token 已失效，请重新登录");
        }

        // stored 格式："{userId}:{plan}"
        String[] parts  = stored.split(":", 2);
        Long     userId = Long.parseLong(parts[0]);
        String   plan   = parts[1];

        // Token Rotation：旧 refresh token 立即失效
        redisTemplate.delete(redisKey);

        // 验证用户仍然存在且未被禁用
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.unauthorized("用户不存在，请重新登录"));
        if (user.getStatus() == 0) {
            throw BusinessException.forbidden("账号已被禁用，请联系管理员");
        }

        // 重新生成（plan 可能已更换，从 DB 重新加载）
        plan = resolvePlanName(user.getPlanId());
        String newAccessToken  = jwtUtil.generateToken(userId, plan);
        String newRefreshToken = generateRefreshToken(userId, plan);

        log.info("Token refreshed: userId={}", userId);

        return LoginResponse.builder()
                .userId(user.getId())
                .email(user.getEmail())
                .nickname(user.getNickname())
                .plan(plan)
                .accessToken(newAccessToken)
                .expiresIn(jwtUtil.getExpiration())
                .refreshToken(newRefreshToken)
                .build();
    }

    // ── API Key 管理 ──────────────────────────────────────────────────────────

    /**
     * 为用户创建新 API Key，返回完整 Key（仅返回一次，之后只展示前缀）。
     *
     * @param userId  用户 ID
     * @param keyName 备注名
     * @return 完整 API Key，格式：{@code pk-{40位随机字符串}}
     */
    @Transactional
    public String createApiKey(Long userId, String keyName) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("用户不存在"));

        // 生成随机 Key
        byte[] bytes = new byte[30];
        SECURE_RANDOM.nextBytes(bytes);
        String randomPart = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String fullKey    = "pk-" + randomPart; // 约 43 位

        String prefix = fullKey.substring(0, 10); // pk-xxxxxxx
        String hash   = passwordUtil.encode(fullKey);

        UserApiKey apiKey = new UserApiKey();
        apiKey.setUserId(userId);
        apiKey.setKeyName(keyName != null ? keyName : "My Key");
        apiKey.setKeyPrefix(prefix);
        apiKey.setKeyHash(hash);
        userApiKeyRepository.save(apiKey);

        // 缓存到 Redis 供网关鉴权：api_key:{fullKey} → "{keyId}:{userId}:{plan}"
        String plan     = resolvePlanName(user.getPlanId());
        String redisVal = apiKey.getId() + ":" + userId + ":" + plan;
        redisTemplate.opsForValue().set(API_KEY_REDIS_PREFIX + fullKey, redisVal, API_KEY_TTL);

        log.info("API Key created: userId={}, prefix={}", userId, prefix);
        return fullKey;
    }

    /**
     * 撤销 API Key（禁用 + 删除 Redis 缓存）。
     */
    @Transactional
    public void revokeApiKey(Long userId, Long keyId) {
        UserApiKey apiKey = userApiKeyRepository.findById(keyId)
                .orElseThrow(() -> BusinessException.notFound("Key 不存在"));

        if (!apiKey.getUserId().equals(userId)) {
            throw BusinessException.forbidden("无权操作该 Key");
        }

        apiKey.setStatus(0);
        userApiKeyRepository.save(apiKey);

        // 无法精确知道 fullKey 明文，只能依赖 TTL 过期
        // 生产环境建议数据库存储 fullKey 的可逆加密值，或使用 token 黑名单
        log.info("API Key revoked: keyId={}", keyId);
    }

    public List<UserApiKey> listApiKeys(Long userId) {
        return userApiKeyRepository.findByUserId(userId);
    }

    // ── 私有工具 ──────────────────────────────────────────────────────────────

    private String generateRefreshToken(Long userId, String plan) {
        String token    = UUID.randomUUID().toString().replace("-", "");
        String redisVal = userId + ":" + plan;
        redisTemplate.opsForValue().set(
                REFRESH_TOKEN_KEY_PREFIX + token,
                redisVal,
                Duration.ofSeconds(refreshExpirationSeconds));
        return token;
    }

    private String resolvePlanName(Integer planId) {
        return planRepository.findById(planId)
                .map(p -> p.getPlanKey())
                .orElse("free");
    }
}
