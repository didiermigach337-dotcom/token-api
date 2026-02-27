package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.dto.QuotaRecordResponse;
import com.tokenapi.service.domain.dto.UserQuotaResponse;
import com.tokenapi.service.domain.entity.Plan;
import com.tokenapi.service.domain.entity.User;
import com.tokenapi.service.domain.entity.UserApiKey;
import com.tokenapi.service.repository.PlanRepository;
import com.tokenapi.service.repository.UserRepository;
import com.tokenapi.service.service.AuthService;
import com.tokenapi.service.service.QuotaRecordService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 用户自助接口：配额查询、消耗记录、API Key 列表。
 *
 * <p>网关会在请求头中注入 {@code X-User-Id}（Long）和 {@code X-User-Plan}（String），
 * 无需 Controller 再做 JWT 解析。
 */
@RestController
@RequestMapping("/v1/user")
@RequiredArgsConstructor
public class UserController {

    private static final String QUOTA_KEY_PREFIX = "quota:";

    private final UserRepository       userRepository;
    private final PlanRepository       planRepository;
    private final QuotaRecordService   quotaRecordService;
    private final AuthService          authService;
    private final StringRedisTemplate  redisTemplate;

    // ── 个人信息 ─────────────────────────────────────────────────────────────

    /**
     * GET /v1/user/profile — 获取当前用户基本信息。
     */
    @GetMapping("/profile")
    public Result<User> profile(@RequestHeader("X-User-Id") Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("用户不存在"));
        // 隐藏密码哈希
        user.setPasswordHash(null);
        return Result.ok(user);
    }

    // ── 配额查询 ─────────────────────────────────────────────────────────────

    /**
     * GET /v1/user/quota — 查询今日 Token 配额使用情况。
     */
    @GetMapping("/quota")
    public Result<UserQuotaResponse> quota(
            @RequestHeader("X-User-Id")   Long   userId,
            @RequestHeader("X-User-Plan") String plan) {

        User user = userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("用户不存在"));
        Plan planEntity = planRepository.findById(user.getPlanId()).orElse(null);

        long dailyLimit = planEntity != null ? planEntity.getDailyTokenLimit() : 100_000L;
        long usedToday  = quotaRecordService.getUserDailyUsage(userId);

        // -1 表示无限
        long remaining;
        if (dailyLimit == -1L) {
            remaining = -1L;
        } else {
            // Redis 中存储的是剩余量（由 checkQuota 初始化、deductQuota 递减）
            String quotaKey    = QUOTA_KEY_PREFIX + userId + ":daily";
            String cachedStr   = redisTemplate.opsForValue().get(quotaKey);
            remaining = cachedStr != null ? Long.parseLong(cachedStr)
                                          : Math.max(0, dailyLimit - usedToday);
        }

        return Result.ok(UserQuotaResponse.builder()
                .plan(plan)
                .dailyLimit(dailyLimit)
                .usedToday(usedToday)
                .remainingToday(remaining)
                .build());
    }

    // ── 消耗记录 ─────────────────────────────────────────────────────────────

    /**
     * GET /v1/user/records — 查询历史 Token 消耗记录（倒序，最多 200 条）。
     */
    @GetMapping("/records")
    public Result<List<QuotaRecordResponse>> records(
            @RequestHeader("X-User-Id") Long userId) {

        List<QuotaRecordResponse> list = quotaRecordService.getUserRecords(userId)
                .stream()
                .limit(200)
                .map(r -> QuotaRecordResponse.builder()
                        .id(r.getId())
                        .taskId(r.getTaskId())
                        .model(r.getModel())
                        .provider(r.getProvider())
                        .inputTokens(r.getInputTokens())
                        .outputTokens(r.getOutputTokens())
                        .totalTokens(r.getTotalTokens())
                        .recordedAt(r.getRecordedAt())
                        .build())
                .toList();

        return Result.ok(list);
    }

    // ── API Key 管理 ──────────────────────────────────────────────────────────

    /**
     * GET /v1/user/keys — 获取用户所有 API Key（仅展示前缀和备注，不返回明文）。
     */
    @GetMapping("/keys")
    public Result<List<UserApiKey>> listKeys(
            @RequestHeader("X-User-Id") Long userId) {
        return Result.ok(authService.listApiKeys(userId));
    }

    /**
     * POST /v1/user/keys — 创建新 API Key，仅此一次返回完整值。
     */
    @PostMapping("/keys")
    public Result<String> createKey(
            @RequestHeader("X-User-Id") Long   userId,
            @RequestParam(defaultValue = "My Key") String name) {
        return Result.ok(authService.createApiKey(userId, name));
    }

    /**
     * DELETE /v1/user/keys/{keyId} — 撤销 API Key。
     */
    @DeleteMapping("/keys/{keyId}")
    public Result<Void> revokeKey(
            @RequestHeader("X-User-Id") Long userId,
            @PathVariable Long keyId) {
        authService.revokeApiKey(userId, keyId);
        return Result.ok(null);
    }
}
