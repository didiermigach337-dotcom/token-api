package com.tokenapi.service.service;

import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.dto.AdminKeyRequest;
import com.tokenapi.service.domain.entity.UpstreamKey;
import com.tokenapi.service.repository.UpstreamKeyRepository;
import com.tokenapi.service.util.AesUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员上游 Key 管理服务（CRUD + 实时状态）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminKeyService {

    private static final String KEY_PREFIX  = "ai_key:";
    private static final String KEYS_SET    = "ai_keys:";

    private final UpstreamKeyRepository  keyRepository;
    private final KeySchedulerService    keySchedulerService;
    private final AesUtil                aesUtil;
    private final StringRedisTemplate    redisTemplate;

    // ── 查询 ──────────────────────────────────────────────────────────────────

    public List<UpstreamKey> listKeys(String provider) {
        List<UpstreamKey> keys;
        if (provider != null && !provider.isBlank()) {
            keys = keyRepository.findByProviderAndStatus(provider, 1);
        } else {
            keys = keyRepository.findAll();
        }
        // 脱敏：不返回完整密文，仅展示 keyAlias 等元数据
        keys.forEach(k -> k.setKeyValue("****"));
        return keys;
    }

    public UpstreamKey getKey(Long id) {
        UpstreamKey key = keyRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Key 不存在: " + id));
        key.setKeyValue("****"); // 脱敏
        return key;
    }

    /**
     * 获取 Key 的实时运行状态（Redis 数据 + DB 数据合并）。
     */
    public Map<String, Object> getKeyStats(Long id) {
        UpstreamKey key = getKey(id);

        Map<String, Object> stats = new HashMap<>();
        // DB 字段
        stats.put("id",           key.getId());
        stats.put("provider",     key.getProvider());
        stats.put("keyAlias",     key.getKeyAlias());
        stats.put("status",       key.getStatus());
        stats.put("rpmLimit",     key.getRpmLimit());
        stats.put("tpmLimit",     key.getTpmLimit());
        stats.put("totalTokens",  key.getTotalTokens());
        stats.put("monthlyUsage", key.getMonthlyUsage());
        stats.put("healthScore",  key.getHealthScore());
        stats.put("lastUsedAt",   key.getLastUsedAt());

        // Redis 实时数据
        String hashKey = KEY_PREFIX + id;
        Map<Object, Object> redisData = redisTemplate.opsForHash().entries(hashKey);
        if (!redisData.isEmpty()) {
            stats.put("currentRpm",    redisData.getOrDefault("current_rpm", "0"));
            stats.put("currentTpm",    redisData.getOrDefault("current_tpm", "0"));
            stats.put("cooldownUntil", redisData.getOrDefault("cooldown_until", "0"));
            stats.put("healthScoreRT", redisData.getOrDefault("health_score", "0"));
        } else {
            stats.put("redisSync", false);
        }

        return stats;
    }

    // ── 新增 ──────────────────────────────────────────────────────────────────

    @Transactional
    public UpstreamKey createKey(AdminKeyRequest req) {
        if (req.getKeyValue() == null || req.getKeyValue().isBlank()) {
            throw BusinessException.badRequest("新增 Key 时 keyValue 不能为空");
        }

        UpstreamKey key = new UpstreamKey();
        key.setProvider(req.getProvider());
        key.setKeyAlias(req.getKeyAlias());
        key.setKeyValue(aesUtil.encrypt(req.getKeyValue().trim())); // AES 加密后存储
        key.setRpmLimit(req.getRpmLimit());
        key.setTpmLimit(req.getTpmLimit());
        key.setMonthlyBudget(req.getMonthlyBudget());
        key.setStatus(1);
        key.setHealthScore(100);

        key = keyRepository.save(key);

        // 同步到 Redis Key 池
        keySchedulerService.syncKeyToRedis(key);

        log.info("Upstream key created: id={}, provider={}, alias={}", key.getId(), key.getProvider(), key.getKeyAlias());
        return key;
    }

    // ── 更新 ──────────────────────────────────────────────────────────────────

    @Transactional
    public UpstreamKey updateKey(Long id, AdminKeyRequest req) {
        UpstreamKey key = getRawKey(id);

        key.setProvider(req.getProvider());
        if (req.getKeyAlias() != null) key.setKeyAlias(req.getKeyAlias());
        // 只有显式传了 keyValue 才更新（避免接口调用时意外清空）
        if (req.getKeyValue() != null && !req.getKeyValue().isBlank()) {
            key.setKeyValue(aesUtil.encrypt(req.getKeyValue().trim())); // 重新加密
        }
        key.setRpmLimit(req.getRpmLimit());
        key.setTpmLimit(req.getTpmLimit());
        key.setMonthlyBudget(req.getMonthlyBudget());

        key = keyRepository.save(key);

        // 重新同步 Redis（限额配置可能已变）
        keySchedulerService.syncKeyToRedis(key);

        log.info("Upstream key updated: id={}", id);
        return key;
    }

    // ── 启用 / 禁用 ───────────────────────────────────────────────────────────

    @Transactional
    public void enableKey(Long id) {
        UpstreamKey key = getRawKey(id);
        key.setStatus(1);
        keyRepository.save(key);
        keySchedulerService.syncKeyToRedis(key);
        log.info("Upstream key enabled: id={}", id);
    }

    @Transactional
    public void disableKey(Long id) {
        UpstreamKey key = getRawKey(id);
        key.setStatus(0);
        keyRepository.save(key);

        // 从 Redis 标记为不可用（不删除，保留统计数据）
        redisTemplate.opsForHash().put(KEY_PREFIX + id, "status", "0");
        // 从 provider 集合中移除
        redisTemplate.opsForSet().remove(KEYS_SET + key.getProvider(), String.valueOf(id));

        log.info("Upstream key disabled: id={}", id);
    }

    // ── 删除 ──────────────────────────────────────────────────────────────────

    @Transactional
    public void deleteKey(Long id) {
        UpstreamKey key = getRawKey(id);

        keyRepository.deleteById(id);

        // 清理 Redis
        redisTemplate.delete(KEY_PREFIX + id);
        redisTemplate.opsForSet().remove(KEYS_SET + key.getProvider(), String.valueOf(id));

        log.info("Upstream key deleted: id={}", id);
    }

    // ── 手动同步到 Redis ──────────────────────────────────────────────────────

    public void syncToRedis(Long id) {
        UpstreamKey key = getRawKey(id);
        keySchedulerService.syncKeyToRedis(key);
        log.info("Upstream key manually synced to Redis: id={}", id);
    }

    // ── 私有内部查询（不脱敏，仅供 Service 内部使用） ─────────────────────────

    private UpstreamKey getRawKey(Long id) {
        return keyRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Key 不存在: " + id));
    }
}
