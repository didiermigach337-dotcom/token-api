package com.tokenapi.service.domain.dto;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 管理员平台概览统计响应。
 */
@Data
@Builder
public class AdminStatsResponse {

    // ── 用户 ──
    /** 总注册用户数 */
    private Long totalUsers;

    // ── 任务 ──
    /** 今日总任务数 */
    private Long tasksToday;

    /** 各状态任务数（今日） */
    private Map<String, Long> tasksByStatus;

    /** 各供应商任务数（今日） */
    private Map<String, Long> tasksByProvider;

    // ── Token 用量 ──
    /** 今日全平台 Token 用量（各供应商） */
    private Map<String, Long> tokensByProvider;

    /** 今日全平台 Token 总量 */
    private Long totalTokensToday;
}
