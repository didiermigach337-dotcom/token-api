package com.tokenapi.service.service;

import io.micrometer.core.instrument.*;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Prometheus 指标门面服务。
 *
 * <h3>暴露的指标</h3>
 * <pre>
 *   token_api_tasks_total{provider, plan, status}   任务计数器
 *   token_api_task_duration_ms{provider, status}     任务耗时直方图
 *   token_api_tokens_total{provider, plan, type}     Token 消耗计数器
 *   token_api_upstream_errors_total{provider, cause} 上游错误计数器
 *   token_api_key_health_score{key_id, provider}     Key 健康度仪表盘
 *   token_api_active_tasks                           当前活跃任务数仪表盘
 * </pre>
 *
 * <p>Prometheus 端点：{@code GET /actuator/prometheus}
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MetricsService {

    private final MeterRegistry registry;

    // Key 健康度快照（key_id → score），用于 Gauge 动态注册
    private final ConcurrentHashMap<String, Integer> keyHealthScores  = new ConcurrentHashMap<>();
    // 当前活跃任务数
    private final AtomicInteger activeTaskCount = new AtomicInteger(0);

    @PostConstruct
    void initGauges() {
        // 全平台活跃任务数仪表盘
        Gauge.builder("token_api_active_tasks", activeTaskCount, AtomicInteger::get)
                .description("当前正在处理的 AI 生成任务数")
                .register(registry);
    }

    // ── 任务指标 ──────────────────────────────────────────────────────────────

    /**
     * 任务入队时调用。
     */
    public void recordTaskQueued(String provider, String plan) {
        activeTaskCount.incrementAndGet();
        Counter.builder("token_api_tasks_total")
                .tag("provider", nvl(provider))
                .tag("plan",     nvl(plan))
                .tag("status",   "queued")
                .description("AI 生成任务总数")
                .register(registry)
                .increment();
    }

    /**
     * 任务完成（成功或失败）时调用。
     *
     * @param success    是否成功
     * @param durationMs 从 Worker 取到任务到生成完成的总耗时
     * @param tokens     输出 Token 数（失败时传 0）
     */
    public void recordTaskCompleted(String provider, String plan,
                                    boolean success, long durationMs, int tokens) {
        activeTaskCount.decrementAndGet();

        String status = success ? "done" : "failed";

        Counter.builder("token_api_tasks_total")
                .tag("provider", nvl(provider))
                .tag("plan",     nvl(plan))
                .tag("status",   status)
                .register(registry)
                .increment();

        Timer.builder("token_api_task_duration_ms")
                .tag("provider", nvl(provider))
                .tag("status",   status)
                .description("AI 生成任务耗时（毫秒）")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry)
                .record(durationMs, TimeUnit.MILLISECONDS);

        if (success && tokens > 0) {
            recordTokensConsumed(provider, plan, tokens);
        }
    }

    /**
     * 任务取消时调用。
     */
    public void recordTaskCancelled(String provider, String plan) {
        activeTaskCount.decrementAndGet();
        Counter.builder("token_api_tasks_total")
                .tag("provider", nvl(provider))
                .tag("plan",     nvl(plan))
                .tag("status",   "cancelled")
                .register(registry)
                .increment();
    }

    // ── Token 消耗 ────────────────────────────────────────────────────────────

    public void recordTokensConsumed(String provider, String plan, int tokens) {
        Counter.builder("token_api_tokens_total")
                .tag("provider", nvl(provider))
                .tag("plan",     nvl(plan))
                .description("累计消耗的 AI Token 数（output）")
                .register(registry)
                .increment(tokens);
    }

    // ── 上游错误 ──────────────────────────────────────────────────────────────

    /**
     * 上游 API 异常时调用（429、5xx、认证失败等）。
     *
     * @param cause  错误分类：RATE_LIMIT / AUTH_ERROR / UPSTREAM_ERROR / TIMEOUT
     */
    public void recordUpstreamError(String provider, String cause) {
        Counter.builder("token_api_upstream_errors_total")
                .tag("provider", nvl(provider))
                .tag("cause",    nvl(cause))
                .description("上游 AI API 错误次数")
                .register(registry)
                .increment();
    }

    // ── Key 健康度 ────────────────────────────────────────────────────────────

    /**
     * Key 健康度变更时调用（由 KeyHealthChecker / KeySchedulerService 触发）。
     * 首次调用时会注册一个 Gauge，后续更新直接修改快照 Map。
     */
    public void updateKeyHealthScore(String keyId, String provider, int score) {
        keyHealthScores.put(keyId, score);
        // 懒注册 Gauge：只有当 Gauge 尚未注册时才注册
        registry.gaugeMapSize("token_api_key_count", Tags.empty(), keyHealthScores); // side effect: register if new

        // 为每个 key 注册独立的 health_score gauge
        String metricName = "token_api_key_health_score";
        Tags tags = Tags.of("key_id", keyId, "provider", nvl(provider));
        // 若已存在则跳过（Micrometer 保证幂等）
        try {
            Gauge.builder(metricName, keyHealthScores, m -> m.getOrDefault(keyId, 0))
                    .tags(tags)
                    .description("上游 Key 健康度（0-100）")
                    .register(registry);
        } catch (Exception ignored) {
            // 已注册时 Micrometer 会报 duplicate，直接更新 map 即可
        }
    }

    // ── 辅助 ─────────────────────────────────────────────────────────────────

    private String nvl(String v) {
        return v != null ? v : "unknown";
    }
}
