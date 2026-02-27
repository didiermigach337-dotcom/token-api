package com.tokenapi.service.domain.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 管理员操作上游 Key 的请求体（新增 / 更新共用）。
 */
@Data
public class AdminKeyRequest {

    /** 供应商：claude / openai / gemini */
    @NotBlank(message = "provider 不能为空")
    @Pattern(regexp = "claude|openai|gemini", message = "provider 只能为 claude/openai/gemini")
    private String provider;

    /** 备注名，如 claude-key-01 */
    @Size(max = 50, message = "keyAlias 不超过 50 个字符")
    private String keyAlias;

    /**
     * API Key 原文。
     * 新增时必填；更新时若传空则不修改原 Key。
     */
    @Size(max = 500, message = "keyValue 过长")
    private String keyValue;

    /** 该 Key 的 RPM 上限（默认 60） */
    @Min(value = 1, message = "rpmLimit 最小为 1")
    @Max(value = 100000, message = "rpmLimit 最大为 100000")
    private Integer rpmLimit = 60;

    /** 该 Key 的 TPM 上限（默认 100000） */
    @Min(value = 1000, message = "tpmLimit 最小为 1000")
    private Integer tpmLimit = 100000;

    /** 月预算（美元），null 表示不限制 */
    @DecimalMin(value = "0.0", inclusive = false, message = "monthlyBudget 必须大于 0")
    private BigDecimal monthlyBudget;
}
