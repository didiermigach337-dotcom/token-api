package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.domain.dto.AdminStatsResponse;
import com.tokenapi.service.repository.TaskRepository;
import com.tokenapi.service.repository.UserRepository;
import com.tokenapi.service.service.QuotaRecordService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin 统计接口（受 AdminAuthInterceptor 保护）。
 *
 * <pre>
 *   GET /v1/admin/stats/overview   — 平台概览（今日/指定日期）
 *   GET /v1/admin/stats/providers  — 各供应商 Token 用量（近 N 天）
 * </pre>
 */
@RestController
@RequestMapping("/v1/admin/stats")
@RequiredArgsConstructor
public class AdminStatsController {

    private final UserRepository      userRepository;
    private final TaskRepository      taskRepository;
    private final QuotaRecordService  quotaRecordService;

    /**
     * GET /v1/admin/stats/overview?date=2024-01-15
     *
     * <p>date 参数缺省时默认为今日。
     */
    @GetMapping("/overview")
    public Result<AdminStatsResponse> overview(
            @RequestParam(required = false) String date) {

        LocalDate targetDate  = (date != null) ? LocalDate.parse(date) : LocalDate.now();
        LocalDateTime dayStart = targetDate.atStartOfDay();
        LocalDateTime dayEnd   = dayStart.plusDays(1);

        // 1. 用户总数
        long totalUsers = userRepository.count();

        // 2. 今日任务数（各状态）
        List<Object[]> statusRows = taskRepository.countByStatusSince(dayStart);
        Map<String, Long> tasksByStatus = new HashMap<>();
        long tasksToday = 0L;
        for (Object[] row : statusRows) {
            String statusName = row[0].toString();
            long   cnt        = ((Number) row[1]).longValue();
            tasksByStatus.put(statusName, cnt);
            tasksToday += cnt;
        }

        // 3. 今日任务数（各供应商）
        List<Object[]> providerRows = taskRepository.countByProviderSince(dayStart);
        Map<String, Long> tasksByProvider = new HashMap<>();
        for (Object[] row : providerRows) {
            tasksByProvider.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }

        // 4. 今日 Token 用量（各供应商）
        List<Object[]> tokenRows = quotaRecordService.getProviderStats(dayStart);
        Map<String, Long> tokensByProvider = new HashMap<>();
        long totalTokensToday = 0L;
        for (Object[] row : tokenRows) {
            long tokens = ((Number) row[1]).longValue();
            tokensByProvider.put(String.valueOf(row[0]), tokens);
            totalTokensToday += tokens;
        }

        return Result.ok(AdminStatsResponse.builder()
                .totalUsers(totalUsers)
                .tasksToday(tasksToday)
                .tasksByStatus(tasksByStatus)
                .tasksByProvider(tasksByProvider)
                .tokensByProvider(tokensByProvider)
                .totalTokensToday(totalTokensToday)
                .build());
    }

    /**
     * GET /v1/admin/stats/providers?days=7
     *
     * <p>返回最近 N 天各供应商 Token 用量汇总（默认 7 天）。
     */
    @GetMapping("/providers")
    public Result<Map<String, Long>> providers(
            @RequestParam(defaultValue = "7") int days) {

        LocalDateTime from = LocalDate.now().minusDays(days - 1L).atStartOfDay();

        List<Object[]> rows = quotaRecordService.getProviderStats(from);
        Map<String, Long> result = new HashMap<>();
        for (Object[] row : rows) {
            result.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        return Result.ok(result);
    }
}
