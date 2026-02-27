package com.tokenapi.service.domain.dto;

import com.tokenapi.service.common.enums.TaskStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 任务状态响应 DTO。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskResponse {

    private String      taskId;
    private TaskStatus  status;
    private String      model;
    private String      provider;
    private Integer     inputTokens;
    private Integer     outputTokens;
    private String      errorMsg;
    private LocalDateTime createdAt;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    /** 流式结果读取地址（客户端用于 SSE 连接） */
    private String streamUrl;
}
