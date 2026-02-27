package com.tokenapi.service.worker;

import com.rabbitmq.client.Channel;
import com.tokenapi.service.config.RabbitMQConfig;
import com.tokenapi.service.domain.dto.TaskMessage;
import com.tokenapi.service.domain.entity.UpstreamKey;
import com.tokenapi.service.provider.AiProvider;
import com.tokenapi.service.service.ChatService;
import com.tokenapi.service.service.KeySchedulerService;
import com.tokenapi.service.service.MetricsService;
import com.tokenapi.service.service.QuotaRecordService;
import com.tokenapi.service.service.TaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * AI 生成任务消费者（RabbitMQ Worker）。
 *
 * <h3>执行流程</h3>
 * <pre>
 *   1. 从 MQ 取任务（prefetch=1）
 *   2. 检查是否超时 / 已取消
 *   3. 调用 KeyScheduler 选出最优 Key
 *   4. 调用对应 AiProvider 流式生成
 *      ├── 每个 chunk → RPUSH 到 Redis List（SSE 端点 BLPOP 消费）
 *      └── 生成中检查 cancel 标记
 *   5. 完成：更新任务状态 + 扣减配额 + ACK
 *   6. 异常：
 *      ├── 429 → Key 冷却 60s + 重入队（nack + requeue）
 *      ├── 其他 → 标记失败 + nack（进 DLQ）
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskWorker {

    private static final String STREAM_KEY_PREFIX = "stream:";
    private static final Duration STREAM_TTL      = Duration.ofMinutes(10);

    private final KeySchedulerService keySchedulerService;
    private final TaskService         taskService;
    private final ChatService         chatService;
    private final QuotaRecordService  quotaRecordService;
    private final MetricsService      metricsService;
    private final StringRedisTemplate redisTemplate;

    /** provider name → AiProvider 实现，由 Spring 自动注入所有实现类 */
    private final List<AiProvider> aiProviders;

    // 所有任务队列统一监听（Spring AMQP 会为每个 @RabbitListener 创建独立 consumer）
    @RabbitListener(
            queues = {
                    RabbitMQConfig.QUEUE_CLAUDE_PRIORITY,
                    RabbitMQConfig.QUEUE_CLAUDE_NORMAL,
                    RabbitMQConfig.QUEUE_OPENAI_NORMAL,
                    RabbitMQConfig.QUEUE_GEMINI_NORMAL
            },
            containerFactory = "rabbitListenerContainerFactory"
    )
    public void handleTask(TaskMessage msg, Channel channel,
                           @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) {
        String taskId = msg.getTaskId();
        log.info("Task received: taskId={}, model={}, userId={}", taskId, msg.getModel(), msg.getUserId());

        // selectedKeyId 在 try 外声明，确保 catch 块中的 handleError 能拿到
        Long selectedKeyId = null;

        try {
            // ── 1. 超时检查 ────────────────────────────────────────────────────
            long waitMs = System.currentTimeMillis() - msg.getEnqueuedAt();
            if (waitMs > msg.getDeadlineMs()) {
                log.warn("Task expired in queue: taskId={}, waitMs={}", taskId, waitMs);
                pushError(taskId, "排队超时，请重新发起请求");
                taskService.markFailed(taskId, "排队超时");
                channel.basicAck(deliveryTag, false);
                return;
            }

            // ── 2. 取消检查 ────────────────────────────────────────────────────
            if (taskService.isCancelled(taskId)) {
                log.info("Task already cancelled: taskId={}", taskId);
                channel.basicAck(deliveryTag, false);
                return;
            }

            // ── 3. 选出最优 Key ────────────────────────────────────────────────
            UpstreamKey key = keySchedulerService.selectKey(msg.getProvider());
            selectedKeyId = key.getId();   // 赋值后 catch 块可用

            // ── 4. 更新任务状态为 PROCESSING ──────────────────────────────────
            taskService.markProcessing(taskId, key.getId());

            // ── 5. 调用 AI Provider 流式生成 ───────────────────────────────────
            String     listKey  = STREAM_KEY_PREFIX + taskId;
            String     keyIdStr = String.valueOf(key.getId());
            AiProvider provider = resolveProvider(msg.getProvider());

            int[] outputTokenRef = {0};
            long  startMs        = System.currentTimeMillis();
            outputTokenRef[0] = provider.streamChat(msg, key.getKeyValue(), chunk -> {
                // 取消检查（在生成中途检查，让取消尽快生效）
                if (taskService.isCancelled(taskId)) {
                    throw new RuntimeException("CANCELLED");
                }
                // 推送 chunk 到 Redis List（SSE 端点 BLPOP 消费）
                redisTemplate.opsForList().rightPush(listKey, chunk);
            });

            // ── 6. 完成处理 ────────────────────────────────────────────────────
            long durationMs = System.currentTimeMillis() - startMs;
            pushDone(listKey);
            taskService.markDone(taskId, 0, outputTokenRef[0]);
            chatService.deductQuota(msg.getUserId(), outputTokenRef[0]);
            keySchedulerService.correctTpm(keyIdStr, outputTokenRef[0]);

            // 异步落库配额记录
            quotaRecordService.asyncSave(msg.getUserId(), taskId, msg.getModel(), msg.getProvider(),
                    0, outputTokenRef[0], key.getId());

            // 记录 Prometheus 指标
            metricsService.recordTaskCompleted(msg.getProvider(), msg.getPlan(), true, durationMs, outputTokenRef[0]);

            channel.basicAck(deliveryTag, false);
            log.info("Task done: taskId={}, outputTokens={}", taskId, outputTokenRef[0]);

        } catch (Exception e) {
            handleError(e, msg, channel, deliveryTag, selectedKeyId);
        }
    }

    // ── 错误处理 ──────────────────────────────────────────────────────────────

    private void handleError(Exception e, TaskMessage msg, Channel channel,
                             long deliveryTag, Long selectedKeyId) {
        String taskId = msg.getTaskId();
        String errMsg = e.getMessage() != null ? e.getMessage() : "Unknown error";

        try {
            if ("CANCELLED".equals(errMsg)) {
                // 用户主动取消，正常 ACK
                log.info("Task cancelled during processing: taskId={}", taskId);
                pushDone(STREAM_KEY_PREFIX + taskId);
                channel.basicAck(deliveryTag, false);
                return;
            }

            if (errMsg.startsWith("RATE_LIMIT:")) {
                // 429 → 对触发限流的 Key 冷却 60s + 任务进 DLQ
                log.warn("Rate limited on task: taskId={}, keyId={}", taskId, selectedKeyId);
                if (selectedKeyId != null) {
                    keySchedulerService.cooldown(String.valueOf(selectedKeyId), 60);
                }
                metricsService.recordUpstreamError(msg.getProvider(), "RATE_LIMIT");
                metricsService.recordTaskCompleted(msg.getProvider(), msg.getPlan(), false, 0, 0);
                // nack + requeue = false → 进 DLQ（避免无限循环）
                // 如需重试可 requeue=true，但要控制重试次数
                pushError(taskId, "服务暂时限流，请稍后重试");
                taskService.markFailed(taskId, "上游限流（429）");
                channel.basicNack(deliveryTag, false, false);
            } else if (errMsg.startsWith("AUTH_ERROR:")) {
                // Key 认证失败 → 将该 Key 健康度降为 0
                log.error("Auth error for key: taskId={}, keyId={}", taskId, selectedKeyId);
                if (selectedKeyId != null) {
                    keySchedulerService.updateHealthScore(String.valueOf(selectedKeyId), 0);
                }
                metricsService.recordUpstreamError(msg.getProvider(), "AUTH_ERROR");
                metricsService.recordTaskCompleted(msg.getProvider(), msg.getPlan(), false, 0, 0);
                pushError(taskId, "服务配置错误，请联系管理员");
                taskService.markFailed(taskId, "上游认证失败");
                channel.basicNack(deliveryTag, false, false);
            } else {
                log.error("Task failed: taskId={}, error={}", taskId, errMsg, e);
                metricsService.recordUpstreamError(msg.getProvider(), "UPSTREAM_ERROR");
                metricsService.recordTaskCompleted(msg.getProvider(), msg.getPlan(), false, 0, 0);
                pushError(taskId, "生成失败：" + errMsg);
                taskService.markFailed(taskId, errMsg);
                channel.basicNack(deliveryTag, false, false);
            }
        } catch (Exception ackEx) {
            log.error("Failed to handle error ACK: taskId={}", taskId, ackEx);
        }
    }

    // ── 辅助方法 ──────────────────────────────────────────────────────────────

    private void pushDone(String listKey) {
        redisTemplate.opsForList().rightPush(listKey, "[DONE]");
        redisTemplate.expire(listKey, STREAM_TTL);
    }

    private void pushError(String taskId, String reason) {
        String listKey = STREAM_KEY_PREFIX + taskId;
        redisTemplate.opsForList().rightPush(listKey, "[ERROR]:" + reason);
        redisTemplate.expire(listKey, STREAM_TTL);
    }

    private AiProvider resolveProvider(String providerName) {
        return aiProviders.stream()
                .filter(p -> p.getName().equalsIgnoreCase(providerName))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("Unsupported provider: " + providerName));
    }
}
