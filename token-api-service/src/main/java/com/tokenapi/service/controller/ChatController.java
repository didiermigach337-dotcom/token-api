package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.domain.dto.ChatRequest;
import com.tokenapi.service.service.ChatService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;

/**
 * Chat 接口（兼容 OpenAI 格式）。
 *
 * <h3>请求流程</h3>
 * <pre>
 *   POST /v1/chat/completions
 *     → 检查配额
 *     → 创建 Task，写入 MySQL
 *     → 发布到 RabbitMQ
 *     → stream=true：返回 SseEmitter，阻塞读取 Redis BLPOP，逐 token 推送
 *     → stream=false：等待所有 chunk 完成后返回完整文本
 * </pre>
 */
@Slf4j
@RestController
@RequestMapping("/v1")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    /**
     * 创建聊天补全（streaming / non-streaming 统一入口）。
     *
     * <p>返回类型为 {@code Object}，Spring MVC 会根据实际类型：
     * <ul>
     *   <li>SseEmitter → 设置 Content-Type: text/event-stream，长连接推送</li>
     *   <li>Result     → 设置 Content-Type: application/json，直接返回</li>
     * </ul>
     */
    @PostMapping("/chat/completions")
    public Object completions(
            @RequestHeader("X-User-Id") Long userId,
            @RequestHeader(value = "X-User-Plan", defaultValue = "free") String plan,
            @RequestBody @Valid ChatRequest req) {

        // 创建任务并入队
        String taskId = chatService.createTask(req, userId, plan);
        log.info("Task created: taskId={}, userId={}, stream={}", taskId, userId, req.isStream());

        if (req.isStream()) {
            return buildSseEmitter(taskId);
        } else {
            // 阻塞等待生成完成
            String content = chatService.waitForResult(taskId);
            return Result.ok(Map.of(
                    "task_id", taskId,
                    "content", content
            ));
        }
    }

    // ── SSE 流式推送 ──────────────────────────────────────────────────────────

    /**
     * 创建 SseEmitter，在虚拟线程中 BLPOP Redis，逐 chunk 推送给客户端。
     */
    private SseEmitter buildSseEmitter(String taskId) {
        // 120 秒超时（与上游 API 超时一致）
        SseEmitter emitter = new SseEmitter(120_000L);

        // JDK 21 虚拟线程：阻塞操作不占用平台线程
        Thread.ofVirtual().name("sse-" + taskId).start(() -> {
            try {
                // 先发送 task_id 让客户端知道绑定了哪个任务
                emitter.send(SseEmitter.event()
                        .name("task_created")
                        .data("{\"task_id\":\"" + taskId + "\"}"));

                // 循环读取 chunk
                while (true) {
                    String chunk = chatService.pollChunk(taskId, 30);

                    if (chunk == null) {
                        // 30s 内无数据，超时
                        emitter.send(SseEmitter.event().name("error").data("{\"error\":\"timeout\"}"));
                        emitter.complete();
                        break;
                    }

                    if (chunk.startsWith("[ERROR]:")) {
                        emitter.send(SseEmitter.event().name("error")
                                .data("{\"error\":\"" + chunk.substring(8) + "\"}"));
                        emitter.complete();
                        break;
                    }

                    if ("[DONE]".equals(chunk)) {
                        emitter.send(SseEmitter.event().name("done").data("[DONE]"));
                        emitter.complete();
                        break;
                    }

                    // 普通 chunk：兼容 OpenAI SSE 格式
                    emitter.send(SseEmitter.event()
                            .name("message")
                            .data("{\"choices\":[{\"delta\":{\"content\":"
                                    + "\"" + escapeJson(chunk) + "\"" + "}}]}"));
                }
            } catch (IOException e) {
                // 客户端断开连接，正常结束
                log.debug("SSE client disconnected: taskId={}", taskId);
                emitter.completeWithError(e);
            } catch (Exception e) {
                log.error("SSE error: taskId={}", taskId, e);
                emitter.completeWithError(e);
            }
        });

        emitter.onTimeout(emitter::complete);
        emitter.onError(e -> log.debug("SSE emitter error: {}", e.getMessage()));

        return emitter;
    }

    private String escapeJson(String text) {
        return text
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
