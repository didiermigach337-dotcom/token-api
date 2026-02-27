package com.tokenapi.service.domain.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * RabbitMQ 任务消息体。
 *
 * <p>由 ChatService 构建并发送，由 TaskWorker 消费。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskMessage implements Serializable {

    /** 任务 UUID */
    private String taskId;

    private Long   userId;

    /** 套餐名，影响优先级队列路由 */
    private String plan;

    /** 模型名称，如 claude-opus-4-6 */
    private String model;

    /** 供应商：claude / openai / gemini */
    private String provider;

    /** 对话消息列表 */
    private List<MessageItem> messages;

    /** system prompt（Claude 专有） */
    private String system;

    private Integer maxTokens;

    private Double temperature;

    /** 入队时间戳（毫秒），用于计算排队超时 */
    private long enqueuedAt;

    /** 任务最大生命周期（毫秒），超过则 Worker 丢弃 */
    private long deadlineMs;

    /** 消息条目 */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MessageItem implements Serializable {
        private String role;
        private String content;
    }
}
