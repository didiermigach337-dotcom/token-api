package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.domain.dto.TaskResponse;
import com.tokenapi.service.service.ChatService;
import com.tokenapi.service.service.TaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

/**
 * 任务管理接口。
 */
@Slf4j
@RestController
@RequestMapping("/v1/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;
    private final ChatService chatService;

    /** 查询任务状态 */
    @GetMapping("/{taskId}")
    public Result<TaskResponse> getTask(
            @PathVariable String taskId,
            @RequestHeader("X-User-Id") Long userId) {
        return Result.ok(taskService.getTask(taskId, userId));
    }

    /** 取消任务 */
    @PostMapping("/{taskId}/cancel")
    public Result<Void> cancelTask(
            @PathVariable String taskId,
            @RequestHeader("X-User-Id") Long userId) {
        taskService.cancelTask(taskId, userId);
        return Result.ok("已取消", null);
    }

    /**
     * SSE 流式结果订阅（客户端通过 task_id 连接此端点读取结果）。
     *
     * <p>与 {@code POST /v1/chat/completions?stream=true} 功能相同，
     * 适用于客户端已拿到 task_id 后再连接的场景。
     */
    @GetMapping(value = "/{taskId}/stream", produces = "text/event-stream")
    public SseEmitter streamTask(
            @PathVariable String taskId,
            @RequestHeader("X-User-Id") Long userId) {

        // 校验任务归属
        taskService.getTask(taskId, userId);

        SseEmitter emitter = new SseEmitter(120_000L);

        Thread.ofVirtual().name("sse-sub-" + taskId).start(() -> {
            try {
                while (true) {
                    String chunk = chatService.pollChunk(taskId, 30);
                    if (chunk == null) {
                        emitter.complete();
                        break;
                    }
                    if ("[DONE]".equals(chunk)) {
                        emitter.send(SseEmitter.event().name("done").data("[DONE]"));
                        emitter.complete();
                        break;
                    }
                    if (chunk.startsWith("[ERROR]:")) {
                        emitter.send(SseEmitter.event().name("error").data(chunk.substring(8)));
                        emitter.complete();
                        break;
                    }
                    emitter.send(SseEmitter.event().name("message").data(chunk));
                }
            } catch (IOException e) {
                emitter.completeWithError(e);
            }
        });

        emitter.onTimeout(emitter::complete);
        return emitter;
    }
}
