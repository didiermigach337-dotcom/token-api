package com.tokenapi.service.domain.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 用户配额响应：当日已用 / 剩余 / 上限 Token 数 + 套餐信息。
 */
@Data
@Builder
public class UserQuotaResponse {

    /** 套餐名（free/basic/pro/admin） */
    private String plan;

    /** 套餐每日 Token 上限（-1 表示无限） */
    private Long dailyLimit;

    /** 今日已消耗 Token 数 */
    private Long usedToday;

    /** 今日剩余 Token 数（-1 表示无限） */
    private Long remainingToday;
}
