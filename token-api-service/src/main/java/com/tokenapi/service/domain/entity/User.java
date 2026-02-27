package com.tokenapi.service.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * 用户实体。
 */
@Getter
@Setter
@Entity
@Table(name = "t_user", indexes = {
        @Index(name = "uk_email", columnList = "email", unique = true)
})
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String email;

    @Column(length = 50)
    private String nickname;

    /** bcrypt 哈希，不存明文 */
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    /** 套餐 ID，关联 t_plan */
    @Column(name = "plan_id", nullable = false)
    private Integer planId = 1;

    /** 1=正常 0=禁用 */
    @Column(nullable = false)
    private Integer status = 1;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
