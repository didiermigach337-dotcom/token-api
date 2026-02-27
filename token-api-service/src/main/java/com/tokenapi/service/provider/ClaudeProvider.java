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
 * Claude AI Provider（Anthropic Messages API）。
 *
 * <h3>流式协议</h3>
 * Claude 返回 Server-Sent Events，关键事件类型：
 * <ul>
 *   <li>{@code content_block_delta} → {@code delta.text} 是文本 chunk</li>
 *   <li>{@code message_delta} → 包含 stop_reason 和 output token 数</li>
 *   <li>{@code message_stop} → 流式结束</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ClaudeProvider implements AiProvider {

    @Value("${token-api.upstream.claude.base-url:https://api.anthropic.com}")
    private String baseUrl;

    @Value("${token-api.upstream.claude.api-version:2023-06-01}")
    private String apiVersion;

    private final WebClient    webClient;
    private final ObjectMapper objectMapper;

    @Override
    public String getName() {
        return "claude";
    }

    @Override
    public int streamChat(TaskMessage task, String apiKey, Consumer<String> chunkConsumer) throws Exception {
        Map<String, Object> body = buildRequestBody(task);
        AtomicInteger outputTokens = new AtomicInteger(0);

        try {
            webClient.post()
                    .uri(baseUrl + "/v1/messages")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", apiVersion)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToFlux(String.class)   // 逐行读取 SSE 响应
                    .filter(line -> line.startsWith("data: "))
                    .map(line -> line.substring(6).trim())
                    .filter(data -> !data.isEmpty())
                    .doOnNext(data -> processEvent(data, chunkConsumer, outputTokens))
                    .onErrorMap(WebClientResponseException.class, this::mapHttpError)
                    .blockLast(Duration.ofSeconds(120));  // 虚拟线程：阻塞等待全部完成
        } catch (Exception e) {
            log.error("Claude API error: taskId={}, error={}", task.getTaskId(), e.getMessage());
            throw e;
        }

        log.debug("Claude stream completed: taskId={}, outputTokens={}", task.getTaskId(), outputTokens.get());
        return outputTokens.get();
    }

    // ── 私有方法 ──────────────────────────────────────────────────────────────

    private void processEvent(String data, Consumer<String> chunkConsumer, AtomicInteger outputTokens) {
        try {
            JsonNode node = objectMapper.readTree(data);
            String type   = node.path("type").asText();

            switch (type) {
                case "content_block_delta" -> {
                    String deltaType = node.path("delta").path("type").asText();
                    if ("text_delta".equals(deltaType)) {
                        String text = node.path("delta").path("text").asText("");
                        if (!text.isEmpty()) {
                            chunkConsumer.accept(text);
                        }
                    }
                }
                case "message_delta" -> {
                    // 获取实际 output token 数
                    int tokens = node.path("usage").path("output_tokens").asInt(0);
                    if (tokens > 0) outputTokens.set(tokens);
                }
                case "error" -> {
                    String errMsg = node.path("error").path("message").asText("Unknown error");
                    log.error("Claude API returned error event: {}", errMsg);
                    throw new RuntimeException("Claude error: " + errMsg);
                }
                // content_block_start、message_start、ping 等事件忽略
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Failed to parse Claude SSE event: {}", data, e);
        }
    }

    private Map<String, Object> buildRequestBody(TaskMessage task) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", task.getModel());
        body.put("max_tokens", task.getMaxTokens() != null ? task.getMaxTokens() : 4096);
        body.put("stream", true);

        if (task.getTemperature() != null) {
            body.put("temperature", task.getTemperature());
        }
        if (task.getSystem() != null && !task.getSystem().isBlank()) {
            body.put("system", task.getSystem());
        }

        List<Map<String, String>> messages = new ArrayList<>();
        for (TaskMessage.MessageItem item : task.getMessages()) {
            messages.add(Map.of("role", item.getRole(), "content", item.getContent()));
        }
        body.put("messages", messages);

        return body;
    }

    private Exception mapHttpError(WebClientResponseException e) {
        int status = e.getStatusCode().value();
        String body = e.getResponseBodyAsString();
        log.warn("Claude HTTP error: status={}, body={}", status, body);

        if (status == 429) {
            return new RuntimeException("RATE_LIMIT:" + body);
        } else if (status == 401 || status == 403) {
            return new RuntimeException("AUTH_ERROR:" + body);
        } else {
            return new RuntimeException("UPSTREAM_ERROR:" + status + ":" + body);
        }
    }
}
