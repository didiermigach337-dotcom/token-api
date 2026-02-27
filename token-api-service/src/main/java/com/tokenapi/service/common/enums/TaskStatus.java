package com.tokenapi.service.common.enums;

/**
 * 任务状态枚举。
 *
 * <p>状态流转：
 * <pre>
 *   PENDING → QUEUED → PROCESSING → DONE
 *                  ↘              ↘
 *               CANCELLED        FAILED
 * </pre>
 */
public enum TaskStatus {

    /** 已创建，尚未入队 */
    PENDING,

    /** 已进入 RabbitMQ 队列，等待 Worker 消费 */
    QUEUED,

    /** Worker 正在处理，上游 API 调用中 */
    PROCESSING,

    /** 生成完成 */
    DONE,

    /** 生成失败（上游错误、重试耗尽） */
    FAILED,

    /** 用户主动取消 */
    CANCELLED
}
