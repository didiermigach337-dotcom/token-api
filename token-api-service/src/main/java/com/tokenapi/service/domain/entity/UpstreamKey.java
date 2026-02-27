package com.tokenapi.service.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 上游 AI API Key（平台管理的密钥池）。
 *
 * <p>Redis 同步结构（Hash）：
 * <pre>
 *   ai_key:{id}
 *     provider       claude
 *     status         1
 *     rpm_limit      60
 *     tpm_limit      100000
 *     current_rpm    12       ← 每分钟重置
 *     current_tpm    45000    ← 每分钟重置
 *     cooldown_until 0        ← Unix 毫秒时间戳
 *     health_score   95
 * </pre>
 */
@Getter
@Setter
@Entity
@Table(name = "t_upstream_key", indexes = {
        @Index(name = "idx_provider_status", columnList = "provider, status")
})
public class UpstreamKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 供应商：claude / openai / gemini */
    @Column(nullable = false, length = 20)
    private String provider;

    @Column(name = "key_alias", length = 50)
    private String keyAlias;

    /** API Key 原文（生产环境建议 AES-256 加密） */
    @Column(name = "key_value", nullable = false, columnDefinition = "TEXT")
    private String keyValue;

    /** 1=可用 0=禁用 */
    @Column(nullable = false)
    private Integer status = 1;

    @Column(name = "rpm_limit", nullable = false)
    private Integer rpmLimit = 60;

    @Column(name = "tpm_limit", nullable = false)
    private Integer tpmLimit = 100000;

    @Column(name = "monthly_budget", precision = 10, scale = 2)
    private BigDecimal monthlyBudget;

    @Column(name = "monthly_usage", nullable = false, precision = 10, scale = 4)
    private BigDecimal monthlyUsage = BigDecimal.ZERO;

    @Column(name = "total_tokens", nullable = false)
    private Long totalTokens = 0L;

    @Column(name = "health_score", nullable = false)
    private Integer healthScore = 100;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
