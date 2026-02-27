package com.tokenapi.service.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tokenapi.service.domain.dto.TaskMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * OpenAI Chat Completions Provider（支持 GPT-4o / o1 / o3 系列）。
 *
 * <h3>流式协议（OpenAI SSE 格式）</h3>
 * <pre>
 *   data: {"id":"chatcmpl-xxx","object":"chat.completion.chunk",
 *          "choices":[{"index":0,"delta":{"content":"Hello"},"finish_reason":null}]}
 *
 *   data: {"id":"chatcmpl-xxx","choices":[{"delta":{},"finish_reason":"stop"}],
 *          "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
 *
 *   data: [DONE]
 * </pre>
 *
 * <p>注意：OpenAI 在 stream_options 开启后才在流中返回 usage，
 * 此处显式传 {@code "stream_options": {"include_usage": true}}。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenAiProvider implements AiProvider {

    @Value("${token-api.upstream.openai.base-url:https://api.openai.com}")
    private String baseUrl;

    private final WebClient    webClient;
    private final ObjectMapper objectMapper;

    @Override
    public String getName() {
        return "openai";
    }

    @Override
    public int streamChat(TaskMessage task, String apiKey, Consumer<String> chunkConsumer) throws Exception {
        Map<String, Object> body = buildRequestBody(task);
        AtomicInteger outputTokens = new AtomicInteger(0);

        try {
            webClient.post()
                    .uri(baseUrl + "/v1/chat/completions")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToFlux(String.class)
                    .filter(line -> line.startsWith("data: "))
                    .map(line -> line.substring(6).trim())
                    .filter(data -> !data.isEmpty() && !"[DONE]".equals(data))
                    .doOnNext(data -> processEvent(data, chunkConsumer, outputTokens))
                    .onErrorMap(WebClientResponseException.class, this::mapHttpError)
                    .blockLast(Duration.ofSeconds(120));
        } catch (Exception e) {
            log.error("OpenAI API error: taskId={}, error={}", task.getTaskId(), e.getMessage());
            throw e;
        }

        log.debug("OpenAI stream completed: taskId={}, outputTokens={}", task.getTaskId(), outputTokens.get());
        return outputTokens.get();
    }

    // ── 私有方法 ──────────────────────────────────────────────────────────────

    private void processEvent(String data, Consumer<String> chunkConsumer, AtomicInteger outputTokens) {
        try {
            JsonNode node = objectMapper.readTree(data);

            // 提取 choices[0].delta.content
            JsonNode choices = node.path("choices");
            if (choices.isArray() && !choices.isEmpty()) {
                JsonNode delta = choices.get(0).path("delta");
                String content = delta.path("content").asText(null);
                if (content != null && !content.isEmpty()) {
                    chunkConsumer.accept(content);
                }

                // finish_reason = "stop" / "length" 表示正常结束，无需特殊处理
                String finishReason = choices.get(0).path("finish_reason").asText(null);
                if (finishReason != null && !finishReason.equals("null")) {
                    log.debug("OpenAI stream finished: reason={}", finishReason);
                }
            }

            // 提取 usage（stream_options.include_usage=true 时出现在最后一条）
            JsonNode usage = node.path("usage");
            if (!usage.isMissingNode()) {
                int tokens = usage.path("completion_tokens").asInt(0);
                if (tokens > 0) outputTokens.set(tokens);
            }

            // 错误事件
            JsonNode error = node.path("error");
            if (!error.isMissingNode()) {
                String errMsg = error.path("message").asText("Unknown OpenAI error");
                throw new RuntimeException("OpenAI error: " + errMsg);
            }

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Failed to parse OpenAI SSE event: {}", data, e);
        }
    }

    private Map<String, Object> buildRequestBody(TaskMessage task) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", task.getModel());
        body.put("stream", true);
        // 在流中返回 usage 信息
        body.put("stream_options", Map.of("include_usage", true));

        if (task.getMaxTokens() != null) {
            body.put("max_tokens", task.getMaxTokens());
        }
        if (task.getTemperature() != null) {
            body.put("temperature", task.getTemperature());
        }

        // 构建 messages（OpenAI 格式：system 作为 role=system 的 message）
        List<Map<String, String>> messages = new ArrayList<>();
        if (task.getSystem() != null && !task.getSystem().isBlank()) {
            messages.add(Map.of("role", "system", "content", task.getSystem()));
        }
        for (TaskMessage.MessageItem item : task.getMessages()) {
            messages.add(Map.of("role", item.getRole(), "content", item.getContent()));
        }
        body.put("messages", messages);

        return body;
    }

    private Exception mapHttpError(WebClientResponseException e) {
        int    status = e.getStatusCode().value();
        String body   = e.getResponseBodyAsString();
        log.warn("OpenAI HTTP error: status={}, body={}", status, body);

        return switch (status) {
            case 429 -> new RuntimeException("RATE_LIMIT:" + body);
            case 401, 403 -> new RuntimeException("AUTH_ERROR:" + body);
            default -> new RuntimeException("UPSTREAM_ERROR:" + status + ":" + body);
        };
    }
}
