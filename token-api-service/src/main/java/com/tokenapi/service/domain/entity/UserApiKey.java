package com.tokenapi.service.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 用户 API Key（用户调用本平台接口时携带的凭证）。
 *
 * <p>格式：{@code pk-{32位随机字符串}}，数据库只存前缀和 BCrypt 哈希。
 * 网关从 Redis 查询：{@code api_key:{fullKey} → "{keyId}:{userId}:{plan}"}
 */
@Getter
@Setter
@Entity
@Table(name = "t_user_api_key", indexes = {
        @Index(name = "idx_user_id",    columnList = "user_id"),
        @Index(name = "idx_key_prefix", columnList = "key_prefix")
})
public class UserApiKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "key_name", length = 50)
    private String keyName;

    /** 展示给用户的前缀，如 {@code pk-a1b2c3d4}（前 10 个字符） */
    @Column(name = "key_prefix", nullable = false, length = 12)
    private String keyPrefix;

    /** BCrypt 哈希，不存完整明文 */
    @Column(name = "key_hash", nullable = false, length = 100)
    private String keyHash;

    /** 1=启用 0=禁用 */
    @Column(nullable = false)
    private Integer status = 1;

    @Column(name = "last_used_at")
    private LocalDateTime lastUsedAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
