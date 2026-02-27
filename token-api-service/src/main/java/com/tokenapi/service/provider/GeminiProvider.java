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
 * Google Gemini Provider（Generative Language API v1beta）。
 *
 * <h3>请求端点</h3>
 * <pre>
 *   POST {baseUrl}/v1beta/models/{model}:streamGenerateContent?alt=sse&key={apiKey}
 * </pre>
 *
 * <h3>流式 SSE 格式（每个 data: 行）</h3>
 * <pre>
 * {
 *   "candidates": [{
 *     "content": {"parts": [{"text": "chunk..."}], "role": "model"},
 *     "finishReason": "STOP"
 *   }],
 *   "usageMetadata": {
 *     "promptTokenCount": 10,
 *     "candidatesTokenCount": 50
 *   }
 * }
 * </pre>
 *
 * <h3>认证</h3>
 * API Key 通过 URL query 参数 {@code key=} 传递（Google 风格），不放 Header。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GeminiProvider implements AiProvider {

    @Value("${token-api.upstream.gemini.base-url:https://generativelanguage.googleapis.com}")
    private String baseUrl;

    private final WebClient    webClient;
    private final ObjectMapper objectMapper;

    @Override
    public String getName() {
        return "gemini";
    }

    @Override
    public int streamChat(TaskMessage task, String apiKey, Consumer<String> chunkConsumer) throws Exception {
        Map<String, Object> body = buildRequestBody(task);
        AtomicInteger outputTokens = new AtomicInteger(0);

        // Gemini API key 通过 query 参数传递
        String uri = baseUrl + "/v1beta/models/" + task.getModel()
                + ":streamGenerateContent?alt=sse&key=" + apiKey;

        try {
            webClient.post()
                    .uri(uri)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .bodyValue(body)
                    .retrieve()
                    .bodyToFlux(String.class)
                    .filter(line -> line.startsWith("data: "))
                    .map(line -> line.substring(6).trim())
                    .filter(data -> !data.isEmpty())
                    .doOnNext(data -> processEvent(data, chunkConsumer, outputTokens))
                    .onErrorMap(WebClientResponseException.class, this::mapHttpError)
                    .blockLast(Duration.ofSeconds(120));
        } catch (Exception e) {
            log.error("Gemini API error: taskId={}, error={}", task.getTaskId(), e.getMessage());
            throw e;
        }

        log.debug("Gemini stream completed: taskId={}, outputTokens={}", task.getTaskId(), outputTokens.get());
        return outputTokens.get();
    }

    // ── 私有方法 ──────────────────────────────────────────────────────────────

    private void processEvent(String data, Consumer<String> chunkConsumer, AtomicInteger outputTokens) {
        try {
            JsonNode node = objectMapper.readTree(data);

            // 提取 candidates[0].content.parts[0].text
            JsonNode candidates = node.path("candidates");
            if (candidates.isArray() && !candidates.isEmpty()) {
                JsonNode parts = candidates.get(0).path("content").path("parts");
                if (parts.isArray()) {
                    for (JsonNode part : parts) {
                        String text = part.path("text").asText(null);
                        if (text != null && !text.isEmpty()) {
                            chunkConsumer.accept(text);
                        }
                    }
                }
            }

            // 提取 usageMetadata.candidatesTokenCount（最后一条消息才有完整值）
            JsonNode usage = node.path("usageMetadata");
            if (!usage.isMissingNode()) {
                int tokens = usage.path("candidatesTokenCount").asInt(0);
                if (tokens > 0) outputTokens.set(tokens);
            }

            // 错误事件（Gemini 错误结构）
            JsonNode error = node.path("error");
            if (!error.isMissingNode()) {
                String errMsg = error.path("message").asText("Unknown Gemini error");
                int    code   = error.path("code").asInt(0);
                log.error("Gemini API error event: code={}, msg={}", code, errMsg);
                if (code == 429) {
                    throw new RuntimeException("RATE_LIMIT:" + errMsg);
                }
                throw new RuntimeException("UPSTREAM_ERROR:" + errMsg);
            }

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Failed to parse Gemini SSE event: {}", data, e);
        }
    }

    private Map<String, Object> buildRequestBody(TaskMessage task) {
        Map<String, Object> body = new HashMap<>();

        // systemInstruction（相当于 system prompt）
        if (task.getSystem() != null && !task.getSystem().isBlank()) {
            body.put("systemInstruction", Map.of(
                    "parts", List.of(Map.of("text", task.getSystem()))
            ));
        }

        // contents：将 messages 转为 Gemini 格式
        List<Map<String, Object>> contents = new ArrayList<>();
        for (TaskMessage.MessageItem item : task.getMessages()) {
            // Gemini role: "user" / "model"（assistant → model）
            String geminiRole = "assistant".equalsIgnoreCase(item.getRole()) ? "model" : "user";
            contents.add(Map.of(
                    "role",  geminiRole,
                    "parts", List.of(Map.of("text", item.getContent()))
            ));
        }
        body.put("contents", contents);

        // generationConfig
        Map<String, Object> genConfig = new HashMap<>();
        if (task.getMaxTokens() != null) {
            genConfig.put("maxOutputTokens", task.getMaxTokens());
        }
        if (task.getTemperature() != null) {
            genConfig.put("temperature", task.getTemperature());
        }
        if (!genConfig.isEmpty()) {
            body.put("generationConfig", genConfig);
        }

        return body;
    }

    private Exception mapHttpError(WebClientResponseException e) {
        int    status = e.getStatusCode().value();
        String body   = e.getResponseBodyAsString();
        log.warn("Gemini HTTP error: status={}, body={}", status, body);

        return switch (status) {
            case 429 -> new RuntimeException("RATE_LIMIT:" + body);
            case 400 -> new RuntimeException("AUTH_ERROR:" + body); // 400 常见于 key 无效
            case 403 -> new RuntimeException("AUTH_ERROR:" + body);
            default  -> new RuntimeException("UPSTREAM_ERROR:" + status + ":" + body);
        };
    }
}
