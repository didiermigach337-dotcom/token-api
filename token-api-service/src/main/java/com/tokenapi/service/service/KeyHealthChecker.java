package com.tokenapi.service.service;

import com.tokenapi.service.domain.entity.UpstreamKey;
import com.tokenapi.service.repository.UpstreamKeyRepository;
import com.tokenapi.service.util.AesUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Key 健康检测服务（定时任务）。
 *
 * <h3>检测策略</h3>
 * <ul>
 *   <li>每 30 秒：对所有 active key 发轻量探活请求</li>
 *   <li>连续 3 次失败 → health_score → 0，触发告警</li>
 *   <li>连续 3 次成功 → health_score → 100，自动恢复</li>
 *   <li>每 1 分钟：重置所有 Key 的 RPM/TPM 计数</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KeyHealthChecker {

    // 连续失败/成功计数
    private final Map<Long, Integer> failCountMap    = new ConcurrentHashMap<>();
    private final Map<Long, Integer> successCountMap = new ConcurrentHashMap<>();

    private final UpstreamKeyRepository keyRepository;
    private final KeySchedulerService   keySchedulerService;
    private final AesUtil               aesUtil;
    private final WebClient             webClient;

    // ── 每 1 分钟重置 RPM/TPM 计数 ────────────────────────────────────────────

    @Scheduled(fixedRate = 60_000)
    public void resetMinuteCounters() {
        keySchedulerService.resetMinuteCounters();
    }

    // ── 每 30 秒探活检测 ──────────────────────────────────────────────────────

    @Scheduled(fixedRate = 30_000, initialDelay = 10_000)
    public void checkKeyHealth() {
        List<UpstreamKey> keys = keyRepository.findByStatus(1);
        log.debug("Health check started for {} keys", keys.size());

        for (UpstreamKey key : keys) {
            checkSingleKey(key);
        }
    }

    private void checkSingleKey(UpstreamKey key) {
        long start = System.currentTimeMillis();
        try {
            // 使用 Claude Token Count 接口（计费极少）或 OpenAI 模型列表接口探活
            int httpCode = probe(key);
            long latencyMs = System.currentTimeMillis() - start;

            if (httpCode == 200 || httpCode == 400) {
                // 400 是参数错误，但 Key 有效
                onSuccess(key, latencyMs);
            } else if (httpCode == 401 || httpCode == 403) {
                // Key 失效或权限问题
                onFatal(key, "Key 认证失败：HTTP " + httpCode);
            } else {
                // 429、5xx 等临时错误
                onFailure(key, "HTTP " + httpCode, latencyMs);
            }
        } catch (Exception e) {
            long latencyMs = System.currentTimeMillis() - start;
            onFailure(key, e.getMessage(), latencyMs);
        }
    }

    /**
     * 探活请求：Claude 使用 /v1/models 接口（仅需认证，无计费）。
     * 其他 provider 可类似处理。
     */
    private int probe(UpstreamKey key) {
        // 探活前解密 keyValue（AES 加密存储，明文才能发给 API）
        String plainKey = aesUtil.isEncrypted(key.getKeyValue())
                ? aesUtil.decrypt(key.getKeyValue())
                : key.getKeyValue();
        try {
            return switch (key.getProvider()) {
                case "claude" -> webClient.get()
                        .uri("https://api.anthropic.com/v1/models")
                        .header("x-api-key", plainKey)
                        .header("anthropic-version", "2023-06-01")
                        .retrieve()
                        .toBodilessEntity()
                        .timeout(Duration.ofSeconds(8))
                        .map(r -> r.getStatusCode().value())
                        .onErrorReturn(500)
                        .block();
                case "openai" -> webClient.get()
                        .uri("https://api.openai.com/v1/models")
                        .header("Authorization", "Bearer " + plainKey)
                        .retrieve()
                        .toBodilessEntity()
                        .timeout(Duration.ofSeconds(8))
                        .map(r -> r.getStatusCode().value())
                        .onErrorReturn(500)
                        .block();
                case "gemini" -> webClient.get()
                        .uri("https://generativelanguage.googleapis.com/v1beta/models?key=" + plainKey)
                        .retrieve()
                        .toBodilessEntity()
                        .timeout(Duration.ofSeconds(8))
                        .map(r -> r.getStatusCode().value())
                        .onErrorReturn(500)
                        .block();
                default -> 200;
            };
        } catch (Exception e) {
            return 500;
        }
    }

    private void onSuccess(UpstreamKey key, long latencyMs) {
        failCountMap.remove(key.getId());
        int successCount = successCountMap.merge(key.getId(), 1, Integer::sum);
        log.debug("Key {} healthy, latency={}ms, successStreak={}", key.getId(), latencyMs, successCount);

        // 连续 3 次成功 → 提升健康度
        if (successCount >= 3 && key.getHealthScore() < 100) {
            int newScore = Math.min(100, key.getHealthScore() + 20);
            keySchedulerService.updateHealthScore(String.valueOf(key.getId()), newScore);
            log.info("Key {} health recovered: score={}", key.getId(), newScore);
        }
    }

    private void onFailure(UpstreamKey key, String reason, long latencyMs) {
        successCountMap.remove(key.getId());
        int failCount = failCountMap.merge(key.getId(), 1, Integer::sum);
        log.warn("Key {} unhealthy [{}], latency={}ms, failStreak={}", key.getId(), reason, latencyMs, failCount);

        // 降低健康度
        int newScore = Math.max(0, key.getHealthScore() - 20 * failCount);
        keySchedulerService.updateHealthScore(String.valueOf(key.getId()), newScore);

        // 连续 5 次失败 → 告警（TODO: 接入钉钉/邮件告警）
        if (failCount >= 5) {
            log.error("ALERT: Key {} has failed {} consecutive health checks!", key.getId(), failCount);
        }
    }

    private void onFatal(UpstreamKey key, String reason) {
        log.error("Key {} is INVALID: {}", key.getId(), reason);
        keySchedulerService.updateHealthScore(String.valueOf(key.getId()), 0);
        // TODO: 发送告警通知，并考虑自动禁用
    }
}
