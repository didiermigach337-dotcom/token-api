package com.tokenapi.service.common.enums;

/**
 * AI 供应商类型。
 */
public enum ProviderType {

    CLAUDE("claude"),
    OPENAI("openai"),
    GEMINI("gemini");

    private final String value;

    ProviderType(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }

    /** 根据模型名称推断供应商 */
    public static ProviderType fromModel(String model) {
        if (model == null) return CLAUDE;
        String lower = model.toLowerCase();
        if (lower.startsWith("claude"))  return CLAUDE;
        if (lower.startsWith("gpt") || lower.startsWith("o1") || lower.startsWith("o3")) return OPENAI;
        if (lower.startsWith("gemini")) return GEMINI;
        return CLAUDE; // 默认
    }

    public static ProviderType fromValue(String value) {
        for (ProviderType t : values()) {
            if (t.value.equalsIgnoreCase(value)) return t;
        }
        return CLAUDE;
    }
}
