package com.tokenapi.service.domain.entity;

import com.tokenapi.service.common.enums.TaskStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * AI 生成任务实体。
 */
@Getter
@Setter
@Entity
@Table(name = "t_task", indexes = {
        @Index(name = "idx_user_id",    columnList = "user_id"),
        @Index(name = "idx_status",     columnList = "status"),
        @Index(name = "idx_created_at", columnList = "created_at")
})
public class Task {

    /** UUID，由业务层生成 */
    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 模型名称，如 claude-opus-4-6、gpt-4o */
    @Column(length = 50)
    private String model;

    /** 供应商：claude / openai / gemini */
    @Column(length = 20)
    private String provider;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TaskStatus status = TaskStatus.PENDING;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    /** 实际消费的上游 Key ID */
    @Column(name = "upstream_key_id")
    private Long upstreamKeyId;

    @Column(name = "error_msg", length = 500)
    private String errorMsg;

    @Column(name = "queued_at")
    private LocalDateTime queuedAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
