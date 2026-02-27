package com.tokenapi.service.service;

import com.tokenapi.service.common.enums.TaskStatus;
import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.config.RabbitMQConfig;
import com.tokenapi.service.domain.dto.ChatRequest;
import com.tokenapi.service.domain.dto.TaskMessage;
import com.tokenapi.service.domain.dto.TaskResponse;
import com.tokenapi.service.domain.entity.Plan;
import com.tokenapi.service.domain.entity.Task;
import com.tokenapi.service.repository.PlanRepository;
import com.tokenapi.service.repository.TaskRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Chat 任务服务：配额检查、任务创建、入队、流式结果读取。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    /**
     * 套餐每日 Token 上限缓存（key = planKey 如 "free"，value = dailyTokenLimit）。
     * 启动时从 DB 加载，运行时可通过 {@link #reloadPlanLimits()} 刷新。
     * -1 表示无限制。
     */
    private final Map<String, Long> planDailyLimitCache = new ConcurrentHashMap<>();

    // 默认任务超时 60 秒排队 + 120 秒生成
    private static final long QUEUE_TIMEOUT_MS     = 60_000L;
    private static final long GENERATION_TIMEOUT_S = 120L;

    private static final String STREAM_KEY_PREFIX = "stream:";
    private static final String QUOTA_KEY_PREFIX  = "quota:";

    private final TaskRepository      taskRepository;
    private final PlanRepository      planRepository;
    private final RabbitTemplate      rabbitTemplate;
    private final StringRedisTemplate redisTemplate;
    private final MetricsService      metricsService;

    /** 启动时从 DB 加载套餐配额配置 */
    @PostConstruct
    public void reloadPlanLimits() {
        planRepository.findAll().forEach(plan ->
                planDailyLimitCache.put(plan.getPlanKey(), plan.getDailyTokenLimit()));
        log.info("Plan daily limits loaded: {}", planDailyLimitCache);
    }

    // ── 创建任务（入队） ─────────────────────────────────────────────────────

    /**
     * 校验配额 → 创建任务 → 发布到 RabbitMQ，返回 task_id。
     */
    @Transactional
    public String createTask(ChatRequest req, Long userId, String plan) {
        // 1. 配额检查
        checkQuota(userId, plan);

        // 2. 推断供应商
        String provider = inferProvider(req.getModel());

        // 3. 创建任务记录
        String taskId = UUID.randomUUID().toString();
        Task task = new Task();
        task.setId(taskId);
        task.setUserId(userId);
        task.setModel(req.getModel());
        task.setProvider(provider);
        task.setStatus(TaskStatus.QUEUED);
        task.setQueuedAt(LocalDateTime.now());
        taskRepository.save(task);

        // 4. 构建消息体
        List<TaskMessage.MessageItem> items = req.getMessages().stream()
                .map(m -> new TaskMessage.MessageItem(m.getRole(), m.getContent()))
                .collect(Collectors.toList());

        TaskMessage msg = TaskMessage.builder()
                .taskId(taskId)
                .userId(userId)
                .plan(plan)
                .model(req.getModel())
                .provider(provider)
                .messages(items)
                .system(req.getSystem())
                .maxTokens(req.getMaxTokens())
                .temperature(req.getTemperature())
                .enqueuedAt(System.currentTimeMillis())
                .deadlineMs(QUEUE_TIMEOUT_MS)
                .build();

        // 5. 路由到对应队列
        String routingKey = resolveRoutingKey(provider, plan);
        rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE_AI_TASKS, routingKey, msg);

        // 记录入队指标
        metricsService.recordTaskQueued(provider, plan);

        log.info("Task queued: taskId={}, userId={}, model={}, routingKey={}", taskId, userId, req.getModel(), routingKey);
        return taskId;
    }

    // ── 流式结果读取（Worker 往 Redis List 推，此处 BLPOP 消费） ──────────────

    /**
     * 从 Redis 阻塞读取一个 chunk（供 SSE 服务逐 token 推送给客户端）。
     *
     * @param taskId  任务 ID
     * @param timeout 等待超时（秒）
     * @return chunk 内容，{@code null} 表示超时，{@code "[DONE]"} 表示完成，
     *         {@code "[ERROR]:..."} 表示失败
     */
    public String pollChunk(String taskId, long timeout) {
        return redisTemplate.opsForList()
                .leftPop(STREAM_KEY_PREFIX + taskId, Duration.ofSeconds(timeout));
    }

    // ── 同步等待结果（非流式模式） ────────────────────────────────────────────

    /**
     * 阻塞等待任务完成，收集所有 chunk 拼接为完整响应（非流式客户端使用）。
     *
     * @param taskId 任务 ID
     * @return 完整响应文本
     */
    public String waitForResult(String taskId) {
        StringBuilder sb = new StringBuilder();
        long deadline = System.currentTimeMillis() + GENERATION_TIMEOUT_S * 1000L;

        while (System.currentTimeMillis() < deadline) {
            String chunk = pollChunk(taskId, 5);
            if (chunk == null) continue;
            if (chunk.startsWith("[ERROR]:")) {
                throw BusinessException.badRequest("生成失败：" + chunk.substring(8));
            }
            if ("[DONE]".equals(chunk)) break;
            sb.append(chunk);
        }

        return sb.toString();
    }

    // ── 配额相关 ──────────────────────────────────────────────────────────────

    /**
     * 检查用户今日配额是否充足。配额不足时抛出 429。
     * limit = -1 表示无限制，直接放行。
     */
    private void checkQuota(Long userId, String plan) {
        // 从缓存获取限额；未知套餐默认 100_000（降级保护）
        long limit = planDailyLimitCache.getOrDefault(plan, 100_000L);

        // -1 表示无限制（如 admin 套餐），直接放行
        if (limit == -1L) return;

        String quotaKey  = QUOTA_KEY_PREFIX + userId + ":daily";
        String remaining = redisTemplate.opsForValue().get(quotaKey);

        if (remaining == null) {
            // 初始化今日配额（TTL 到次日 0 点，这里简化为 24h）
            redisTemplate.opsForValue().set(quotaKey, String.valueOf(limit), Duration.ofHours(24));
            return; // 刚初始化，肯定有余量
        }

        if (Long.parseLong(remaining) <= 0) {
            throw BusinessException.tooManyRequests("今日 Token 配额已用尽，明日重置");
        }
    }

    /**
     * 任务完成后扣减实际消耗的 Token 配额。
     */
    public void deductQuota(Long userId, int tokens) {
        String quotaKey = QUOTA_KEY_PREFIX + userId + ":daily";
        redisTemplate.opsForValue().decrement(quotaKey, tokens);
        log.debug("Quota deducted: userId={}, tokens={}", userId, tokens);
    }

    // ── 辅助方法 ──────────────────────────────────────────────────────────────

    private String inferProvider(String model) {
        if (model == null) return "claude";
        String lower = model.toLowerCase();
        if (lower.startsWith("claude"))                              return "claude";
        if (lower.startsWith("gpt") || lower.startsWith("o1") || lower.startsWith("o3")) return "openai";
        if (lower.startsWith("gemini"))                             return "gemini";
        return "claude";
    }

    private String resolveRoutingKey(String provider, String plan) {
        // 专业版走高优先级队列
        if ("pro".equals(plan) && "claude".equals(provider)) {
            return RabbitMQConfig.RK_CLAUDE_PRIORITY;
        }
        return switch (provider) {
            case "openai" -> RabbitMQConfig.RK_OPENAI_NORMAL;
            case "gemini" -> RabbitMQConfig.RK_GEMINI_NORMAL;
            default       -> RabbitMQConfig.RK_CLAUDE_NORMAL;
        };
    }
}
