package com.tokenapi.service.service;

import com.tokenapi.service.common.enums.TaskStatus;
import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.dto.TaskResponse;
import com.tokenapi.service.domain.entity.Task;
import com.tokenapi.service.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 任务管理服务：查询、取消。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskService {

    private static final String CANCEL_KEY_PREFIX = "task:cancel:";

    private final TaskRepository      taskRepository;
    private final StringRedisTemplate redisTemplate;

    // ── 查询任务 ──────────────────────────────────────────────────────────────

    public TaskResponse getTask(String taskId, Long userId) {
        Task task = taskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> BusinessException.notFound("任务不存在或无权访问"));

        return toResponse(task);
    }

    // ── 取消任务 ──────────────────────────────────────────────────────────────

    /**
     * 标记取消：Redis 中设置 cancel 标记，Worker 轮询该标记后停止生成。
     */
    @Transactional
    public void cancelTask(String taskId, Long userId) {
        Task task = taskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> BusinessException.notFound("任务不存在或无权访问"));

        if (task.getStatus() == TaskStatus.DONE || task.getStatus() == TaskStatus.FAILED) {
            throw BusinessException.badRequest("任务已完成，无法取消");
        }

        // 1. Redis cancel 标记（Worker 检查此 key）
        redisTemplate.opsForValue().set(CANCEL_KEY_PREFIX + taskId, "1");

        // 2. 更新数据库状态
        task.setStatus(TaskStatus.CANCELLED);
        task.setFinishedAt(LocalDateTime.now());
        taskRepository.save(task);

        log.info("Task cancelled: taskId={}, userId={}", taskId, userId);
    }

    // ── 内部更新（Worker 调用） ────────────────────────────────────────────────

    @Transactional
    public void markProcessing(String taskId, Long keyId) {
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setStatus(TaskStatus.PROCESSING);
            task.setStartedAt(LocalDateTime.now());
            task.setUpstreamKeyId(keyId);
            taskRepository.save(task);
        });
    }

    @Transactional
    public void markDone(String taskId, int inputTokens, int outputTokens) {
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setStatus(TaskStatus.DONE);
            task.setInputTokens(inputTokens);
            task.setOutputTokens(outputTokens);
            task.setFinishedAt(LocalDateTime.now());
            taskRepository.save(task);
        });
    }

    @Transactional
    public void markFailed(String taskId, String errorMsg) {
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setStatus(TaskStatus.FAILED);
            task.setErrorMsg(errorMsg);
            task.setFinishedAt(LocalDateTime.now());
            taskRepository.save(task);
        });
    }

    /** 检查用户是否已请求取消该任务 */
    public boolean isCancelled(String taskId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(CANCEL_KEY_PREFIX + taskId));
    }

    // ── 工具 ─────────────────────────────────────────────────────────────────

    private TaskResponse toResponse(Task task) {
        return TaskResponse.builder()
                .taskId(task.getId())
                .status(task.getStatus())
                .model(task.getModel())
                .provider(task.getProvider())
                .inputTokens(task.getInputTokens())
                .outputTokens(task.getOutputTokens())
                .errorMsg(task.getErrorMsg())
                .createdAt(task.getCreatedAt())
                .startedAt(task.getStartedAt())
                .finishedAt(task.getFinishedAt())
                .streamUrl("/v1/tasks/" + task.getId() + "/stream")
                .build();
    }
}
