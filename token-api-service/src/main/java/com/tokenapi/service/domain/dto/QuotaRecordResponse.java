package com.tokenapi.service.domain.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户配额消耗记录 DTO（屏蔽内部字段，如 keyId）。
 */
@Data
@Builder
public class QuotaRecordResponse {

    private Long id;
    private String taskId;
    private String model;
    private String provider;
    private Integer inputTokens;
    private Integer outputTokens;
    private Integer totalTokens;
    private LocalDateTime recordedAt;
}
