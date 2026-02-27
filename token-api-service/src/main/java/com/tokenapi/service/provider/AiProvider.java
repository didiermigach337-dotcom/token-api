package com.tokenapi.service.provider;

import com.tokenapi.service.domain.dto.TaskMessage;

import java.util.function.Consumer;

/**
 * AI 供应商抽象接口。
 *
 * <p>每个实现类对应一个上游 AI 服务提供商（Claude / OpenAI / Gemini 等）。
 * Worker 通过此接口统一调用，屏蔽各供应商 API 差异。
 */
public interface AiProvider {

    /** 供应商名称，如 "claude"、"openai" */
    String getName();

    /**
     * 流式调用上游 AI API。
     *
     * <p>每生成一个 token（chunk），调用 {@code chunkConsumer} 推送文本片段；
     * 完成后返回实际消耗的 output token 数。
     *
     * @param task          任务消息体
     * @param apiKey        上游 API Key
     * @param chunkConsumer 每个 chunk 的回调（纯文本内容，不含 SSE 协议头）
     * @return 实际 output token 数（用于配额扣减）
     * @throws Exception 上游请求失败、超时、认证错误等
     */
    int streamChat(TaskMessage task, String apiKey, Consumer<String> chunkConsumer) throws Exception;
}
