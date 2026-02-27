package com.tokenapi.service.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/**
 * Chat 请求体（兼容 OpenAI 格式）。
 */
@Data
public class ChatRequest {

    /** 模型名称，如 claude-opus-4-6、gpt-4o */
    @NotBlank(message = "model 不能为空")
    private String model;

    /** 消息列表 */
    @NotEmpty(message = "messages 不能为空")
    private List<Message> messages;

    /** 最大生成 Token 数 */
    @Min(1) @Max(32768)
    private Integer maxTokens = 4096;

    /** 是否流式返回 */
    private boolean stream = true;

    /** 温度参数 */
    private Double temperature;

    /** system prompt */
    private String system;

    @Data
    public static class Message {
        /** user / assistant / system */
        @NotBlank
        private String role;

        @NotBlank
        private String content;
    }
}
