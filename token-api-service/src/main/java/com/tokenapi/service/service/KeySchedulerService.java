package com.tokenapi.service.service;

import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.entity.UpstreamKey;
import com.tokenapi.service.repository.UpstreamKeyRepository;
import com.tokenapi.service.util.AesUtil;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Key 调度服务：从 Key 池中选出最优的上游 API Key。
 *
 * <h3>调度算法（加权评分）</h3>
 * <pre>
 *   候选条件：
 *     status = active
 *     current_rpm < rpm_limit * 0.9
 *     current_tpm < tpm_limit * 0.9
 *     cooldown_until < now
 *
 *   评分：
 *     score = health_score * 0.4
 *           + (1 - current_rpm/rpm_limit) * 0.3
 *           + (1 - current_tpm/tpm_limit) * 0.3
 * </pre>
 *
 * <h3>并发安全</h3>
 * 通过 Redisson 分布式锁保证同一 provider 的调度串行执行，
 * 防止多 Worker 同时选到同一个 Key 并发超限。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KeySchedulerService {

    private static final String LOCK_PREFIX  = "key_scheduler_lock:";
    private static final String KEY_PREFIX   = "ai_key:";
    private static final String KEYS_SET     = "ai_keys:";      // Set<keyId>

    private final RedissonClient       redissonClient;
    private final StringRedisTemplate  redisTemplate;
    private final UpstreamKeyRepository keyRepository;
    private final AesUtil               aesUtil;
    private final MetricsService        metricsService;

    // ── 初始化：将所有可用 Key 同步到 Redis ──────────────────────────────────

    @PostConstruct
    public void initKeyPool() {
        log.info("Initializing key pool from database...");
        List<UpstreamKey> keys = keyRepository.findByStatus(1);
        for (UpstreamKey key : keys) {
            syncKeyToRedis(key);
        }
        log.info("Key pool initialized: {} keys loaded", keys.size());
    }

    /**
     * 将单个 Key 同步到 Redis Hash。
     */
    public void syncKeyToRedis(UpstreamKey key) {
        String hashKey = KEY_PREFIX + key.getId();
        redisTemplate.opsForHash().putAll(hashKey, Map.of(
                "provider",       key.getProvider(),
                "status",         String.valueOf(key.getStatus()),
                "rpm_limit",      String.valueOf(key.getRpmLimit()),
                "tpm_limit",      String.valueOf(key.getTpmLimit()),
                "current_rpm",    "0",
                "current_tpm",    "0",
                "cooldown_until", "0",
                "health_score",   String.valueOf(key.getHealthScore())
        ));
        // 将 keyId 加入 provider 的 Key 集合
        redisTemplate.opsForSet().add(KEYS_SET + key.getProvider(), String.valueOf(key.getId()));
        log.debug("Key synced to Redis: keyId={}, provider={}", key.getId(), key.getProvider());
    }

    // ── 核心调度逻辑 ──────────────────────────────────────────────────────────

    /**
     * 为指定 provider 选出最优 Key，并原子递增其 RPM/TPM 计数。
     *
     * @param provider 供应商名称（claude/openai/gemini）
     * @return 选中的上游 Key
     * @throws BusinessException 无可用 Key 时抛出 503
     */
    public UpstreamKey selectKey(String provider) {
        RLock lock = redissonClient.getLock(LOCK_PREFIX + provider);
        try {
            // 最多等待 500ms 获取锁，持锁 2s 后自动释放（防止 Worker 崩溃死锁）
            boolean acquired = lock.tryLock(500, 2000, TimeUnit.MILLISECONDS);
            if (!acquired) {
                throw BusinessException.serviceUnavailable("调度器繁忙，请稍后重试");
            }

            String keyId = selectBestKeyId(provider);
            if (keyId == null) {
                throw BusinessException.serviceUnavailable("当前无可用的 " + provider + " Key，请稍后重试");
            }

            // 原子递增 RPM/TPM 计数（HINCRBY 是原子操作）
            String hashKey = KEY_PREFIX + keyId;
            redisTemplate.opsForHash().increment(hashKey, "current_rpm", 1);
            redisTemplate.opsForHash().increment(hashKey, "current_tpm", 1000); // 预扣 1000 TPM，完成后修正

            return keyRepository.findById(Long.parseLong(keyId))
                    .map(key -> {
                        // 解密 keyValue，Worker 需要明文 API Key
                        if (aesUtil.isEncrypted(key.getKeyValue())) {
                            key.setKeyValue(aesUtil.decrypt(key.getKeyValue()));
                        }
                        return key;
                    })
                    .orElseThrow(() -> BusinessException.serviceUnavailable("Key 数据异常"));

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw BusinessException.serviceUnavailable("调度中断");
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    /**
     * 从 Redis 中选出评分最高的可用 Key ID。
     */
    private String selectBestKeyId(String provider) {
        var keyIds = redisTemplate.opsForSet().members(KEYS_SET + provider);
        if (keyIds == null || keyIds.isEmpty()) {
            return null;
        }

        long now = System.currentTimeMillis();
        String bestKeyId = null;
        double bestScore = -1;

        for (String keyId : keyIds) {
            String hashKey = KEY_PREFIX + keyId;
            Map<Object, Object> data = redisTemplate.opsForHash().entries(hashKey);
            if (data.isEmpty()) continue;

            int status = parseInt(data, "status");
            if (status != 1) continue;

            long cooldownUntil = parseLong(data, "cooldown_until");
            if (cooldownUntil > now) continue;

            int rpmLimit   = parseInt(data, "rpm_limit");
            int tpmLimit   = parseInt(data, "tpm_limit");
            int currentRpm = parseInt(data, "current_rpm");
            int currentTpm = parseInt(data, "current_tpm");
            int health     = parseInt(data, "health_score");

            // 过滤超限（留 10% 余量）
            if (currentRpm >= rpmLimit * 0.9) continue;
            if (currentTpm >= tpmLimit * 0.9) continue;

            double rpmAvail = 1.0 - (double) currentRpm / rpmLimit;
            double tpmAvail = 1.0 - (double) currentTpm / tpmLimit;
            double score    = health * 0.4 + rpmAvail * 30 + tpmAvail * 30;

            if (score > bestScore) {
                bestScore = score;
                bestKeyId = keyId;
            }
        }

        return bestKeyId;
    }

    // ── Key 状态更新 ──────────────────────────────────────────────────────────

    /**
     * 任务完成后修正 TPM（将预扣 1000 换成实际 Token 数）。
     */
    public void correctTpm(String keyId, int actualTokens) {
        String hashKey = KEY_PREFIX + keyId;
        redisTemplate.opsForHash().increment(hashKey, "current_tpm", actualTokens - 1000);
    }

    /**
     * Key 触发 429 → 设置冷却时间（60 秒）。
     */
    public void cooldown(String keyId, int seconds) {
        String hashKey     = KEY_PREFIX + keyId;
        long   cooldownEnd = System.currentTimeMillis() + seconds * 1000L;
        redisTemplate.opsForHash().put(hashKey, "cooldown_until", String.valueOf(cooldownEnd));
        log.warn("Key {} cooldown for {} seconds", keyId, seconds);
    }

    /**
     * 更新 Key 健康度（0-100）。
     */
    public void updateHealthScore(String keyId, int score) {
        redisTemplate.opsForHash().put(KEY_PREFIX + keyId, "health_score", String.valueOf(score));
        keyRepository.updateHealthScore(Long.parseLong(keyId), score);
        // 同步到 Prometheus
        keyRepository.findById(Long.parseLong(keyId)).ifPresent(key ->
                metricsService.updateKeyHealthScore(keyId, key.getProvider(), score));
    }

    /**
     * 每分钟重置所有 Key 的 RPM/TPM 计数（由 KeyHealthChecker 调用）。
     */
    public void resetMinuteCounters() {
        var keyIds = redisTemplate.keys(KEY_PREFIX + "*");
        if (keyIds == null) return;
        for (String key : keyIds) {
            redisTemplate.opsForHash().put(key, "current_rpm", "0");
            redisTemplate.opsForHash().put(key, "current_tpm", "0");
        }
        log.debug("RPM/TPM counters reset for {} keys", keyIds.size());
    }

    // ── 工具方法 ──────────────────────────────────────────────────────────────

    private int parseInt(Map<Object, Object> map, String field) {
        Object v = map.get(field);
        if (v == null) return 0;
        try { return Integer.parseInt(v.toString()); } catch (NumberFormatException e) { return 0; }
    }

    private long parseLong(Map<Object, Object> map, String field) {
        Object v = map.get(field);
        if (v == null) return 0L;
        try { return Long.parseLong(v.toString()); } catch (NumberFormatException e) { return 0L; }
    }
}
