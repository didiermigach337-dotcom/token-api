package com.tokenapi.service.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Getter
@Setter
@Entity
@Table(name = "t_plan")
public class Plan {

    @Id
    private Integer id;

    @Column(nullable = false, length = 50)
    private String name;

    /** 每日 Token 上限，-1 无限 */
    @Column(name = "daily_token_limit", nullable = false)
    private Long dailyTokenLimit;

    /** 每月 Token 上限，-1 无限 */
    @Column(name = "monthly_token_limit", nullable = false)
    private Long monthlyTokenLimit;

    /** 用户级每分钟请求数上限 */
    @Column(name = "rpm_limit", nullable = false)
    private Integer rpmLimit;

    /** 用户级每分钟 Token 上限 */
    @Column(name = "tpm_limit", nullable = false)
    private Integer tpmLimit;

    /** 队列优先级（1 普通 / 5 高 / 10 管理员） */
    @Column(nullable = false)
    private Byte priority;

    /** 月费（元） */
    @Column(name = "price_monthly", nullable = false, precision = 10, scale = 2)
    private BigDecimal priceMonthly;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /**
     * 返回套餐的英文 key（用于 JWT claim / Redis 路由）。
     * 与 AuthService.PLAN_NAMES 保持一致：1=free, 2=basic, 3=pro, 4=admin.
     */
    public String getPlanKey() {
        return switch (id) {
            case 1 -> "free";
            case 2 -> "basic";
            case 3 -> "pro";
            case 4 -> "admin";
            default -> "free";
        };
    }
}
