-- ============================================================
-- Token API Platform - Database Schema
-- MySQL 8.0+
-- 执行顺序：按文件从上到下执行
-- ============================================================

CREATE DATABASE IF NOT EXISTS `token_api` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE `token_api`;

-- ============================================================
-- 1. 套餐表
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_plan` (
    `id`                    INT             NOT NULL AUTO_INCREMENT COMMENT '套餐ID',
    `name`                  VARCHAR(50)     NOT NULL COMMENT '套餐名称',
    `daily_token_limit`     BIGINT          NOT NULL DEFAULT 100000 COMMENT '每日Token上限，-1无限',
    `monthly_token_limit`   BIGINT          NOT NULL DEFAULT 3000000 COMMENT '每月Token上限，-1无限',
    `rpm_limit`             INT             NOT NULL DEFAULT 10 COMMENT '用户级每分钟请求数上限',
    `tpm_limit`             INT             NOT NULL DEFAULT 50000 COMMENT '用户级每分钟Token上限',
    `priority`              TINYINT         NOT NULL DEFAULT 1 COMMENT '队列优先级(1普通/5高)',
    `price_monthly`         DECIMAL(10, 2)  NOT NULL DEFAULT 0.00 COMMENT '月费（元）',
    `created_at`            DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
) ENGINE = InnoDB COMMENT '套餐配置表';

-- 初始套餐数据
INSERT INTO `t_plan` (`id`, `name`, `daily_token_limit`, `monthly_token_limit`, `rpm_limit`, `tpm_limit`, `priority`, `price_monthly`)
VALUES
    (1, '免费版',  100000,    3000000,   10,  50000,  1, 0.00),
    (2, '基础版',  1000000,   30000000,  30,  200000, 3, 29.00),
    (3, '专业版',  10000000,  300000000, 100, 1000000,5, 99.00),
    (4, '管理员',  -1,        -1,        1000,10000000,10,0.00)
ON DUPLICATE KEY UPDATE `name` = VALUES(`name`);

-- ============================================================
-- 2. 用户表
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_user` (
    `id`            BIGINT          NOT NULL AUTO_INCREMENT COMMENT '用户ID',
    `email`         VARCHAR(100)    NOT NULL COMMENT '邮箱（唯一）',
    `nickname`      VARCHAR(50)     NULL COMMENT '昵称',
    `password_hash` VARCHAR(100)    NOT NULL COMMENT 'BCrypt哈希，不存明文',
    `plan_id`       INT             NOT NULL DEFAULT 1 COMMENT '套餐ID',
    `status`        TINYINT         NOT NULL DEFAULT 1 COMMENT '1=正常 0=禁用',
    `created_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_email` (`email`)
) ENGINE = InnoDB COMMENT '用户表';

-- ============================================================
-- 3. 用户 API Key 表（用户调用平台接口使用）
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_user_api_key` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Key ID',
    `user_id`       BIGINT       NOT NULL COMMENT '用户ID',
    `key_name`      VARCHAR(50)  NULL COMMENT '用户自定义备注名',
    `key_prefix`    VARCHAR(12)  NOT NULL COMMENT '展示用前缀，如 pk-abc12345',
    `key_hash`      VARCHAR(100) NOT NULL COMMENT 'BCrypt哈希，不存完整明文',
    `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1=启用 0=禁用',
    `last_used_at`  DATETIME     NULL COMMENT '最后使用时间',
    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_key_prefix` (`key_prefix`)
) ENGINE = InnoDB COMMENT '用户API Key表';

-- ============================================================
-- 4. 配额记录表（Token 消耗明细）
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_quota_record` (
    `id`            BIGINT      NOT NULL AUTO_INCREMENT,
    `user_id`       BIGINT      NOT NULL,
    `task_id`       VARCHAR(36) NULL COMMENT '关联任务ID',
    `model`         VARCHAR(50) NULL,
    `provider`      VARCHAR(20) NULL COMMENT '供应商：claude/openai/gemini',
    `input_tokens`  INT         NOT NULL DEFAULT 0,
    `output_tokens` INT         NOT NULL DEFAULT 0,
    `total_tokens`  INT         NOT NULL DEFAULT 0,
    `recorded_at`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_date` (`user_id`, `recorded_at`)
) ENGINE = InnoDB COMMENT '配额消耗记录表';

-- ============================================================
-- 5. 任务表
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_task` (
    `id`                VARCHAR(36)  NOT NULL COMMENT '任务ID（UUID）',
    `user_id`           BIGINT       NOT NULL COMMENT '用户ID',
    `model`             VARCHAR(50)  NULL COMMENT '模型名称',
    `provider`          VARCHAR(20)  NULL COMMENT '供应商：claude/openai/gemini',
    `status`            VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '任务状态',
    `input_tokens`      INT          NULL COMMENT '输入Token数',
    `output_tokens`     INT          NULL COMMENT '输出Token数',
    `upstream_key_id`   BIGINT       NULL COMMENT '实际消费的上游Key ID',
    `error_msg`         VARCHAR(500) NULL COMMENT '失败原因',
    `queued_at`         DATETIME     NULL COMMENT '入队时间',
    `started_at`        DATETIME     NULL COMMENT '开始处理时间',
    `finished_at`       DATETIME     NULL COMMENT '完成时间',
    `created_at`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_id`   (`user_id`),
    KEY `idx_status`    (`status`),
    KEY `idx_created_at`(`created_at`)
) ENGINE = InnoDB COMMENT 'AI生成任务表';

-- ============================================================
-- 6. 上游 AI Key 表（平台管理的API密钥池）
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_upstream_key` (
    `id`              BIGINT         NOT NULL AUTO_INCREMENT COMMENT 'Key ID',
    `provider`        VARCHAR(20)    NOT NULL COMMENT '供应商：claude/openai/gemini',
    `key_alias`       VARCHAR(50)    NULL COMMENT '备注名，如 claude-key-01',
    `key_value`       TEXT           NOT NULL COMMENT 'API Key（生产环境应加密存储）',
    `status`          TINYINT        NOT NULL DEFAULT 1 COMMENT '1=可用 0=禁用',
    `rpm_limit`       INT            NOT NULL DEFAULT 60 COMMENT '该Key的RPM上限',
    `tpm_limit`       INT            NOT NULL DEFAULT 100000 COMMENT '该Key的TPM上限',
    `monthly_budget`  DECIMAL(10, 2) NULL COMMENT '月预算（美元），NULL=无限制',
    `monthly_usage`   DECIMAL(10, 4) NOT NULL DEFAULT 0 COMMENT '本月Token消耗折算费用',
    `total_tokens`    BIGINT         NOT NULL DEFAULT 0 COMMENT '历史累计Token数',
    `health_score`    INT            NOT NULL DEFAULT 100 COMMENT '健康度0-100，影响调度权重',
    `last_used_at`    DATETIME       NULL,
    `created_at`      DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_provider_status` (`provider`, `status`)
) ENGINE = InnoDB COMMENT '上游AI API Key池';

-- ============================================================
-- 7. Key 健康日志
-- ============================================================
CREATE TABLE IF NOT EXISTS `t_key_health_log` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT,
    `key_id`      BIGINT       NOT NULL,
    `check_type`  VARCHAR(20)  NOT NULL COMMENT 'heartbeat/error/recover',
    `http_code`   INT          NULL,
    `latency_ms`  INT          NULL,
    `error_msg`   VARCHAR(200) NULL,
    `checked_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_key_id`     (`key_id`),
    KEY `idx_checked_at` (`checked_at`)
) ENGINE = InnoDB COMMENT 'Key健康检测日志';
