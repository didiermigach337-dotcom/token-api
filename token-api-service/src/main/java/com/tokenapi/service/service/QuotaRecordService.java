package com.tokenapi.service.service;

import com.tokenapi.service.domain.entity.QuotaRecord;
import com.tokenapi.service.repository.QuotaRecordRepository;
import com.tokenapi.service.repository.UpstreamKeyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 配额消耗记录服务（异步落库，不阻塞 Worker 主流程）。
 *
 * <p>调用 {@link #asyncSave} 后立即返回，实际 DB 写入在独立线程池中执行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuotaRecordService {

    private final QuotaRecordRepository  quotaRecordRepository;
    private final UpstreamKeyRepository  upstreamKeyRepository;

    /**
     * 异步保存配额消耗记录（由 Worker 在任务完成后调用）。
     *
     * @param userId       用户 ID
     * @param taskId       任务 ID
     * @param model        模型名称
     * @param provider     供应商
     * @param inputTokens  输入 Token 数
     * @param outputTokens 输出 Token 数
     * @param keyId        使用的上游 Key ID（用于更新累计用量）
     */
    @Async("quotaAsyncExecutor")
    @Transactional
    public void asyncSave(Long userId, String taskId, String model, String provider,
                          int inputTokens, int outputTokens, Long keyId) {
        try {
            int total = inputTokens + outputTokens;

            // 1. 保存配额记录
            QuotaRecord record = new QuotaRecord();
            record.setUserId(userId);
            record.setTaskId(taskId);
            record.setModel(model);
            record.setProvider(provider);
            record.setInputTokens(inputTokens);
            record.setOutputTokens(outputTokens);
            record.setTotalTokens(total);
            quotaRecordRepository.save(record);

            // 2. 累计上游 Key 的 total_tokens（非阻塞路径，用 @Modifying 批量更新）
            if (keyId != null && total > 0) {
                upstreamKeyRepository.incrementTotalTokens(keyId, total);
            }

            log.debug("Quota saved: userId={}, taskId={}, total={}", userId, taskId, total);
        } catch (Exception e) {
            // 落库失败不影响主流程，记录错误日志（可接入告警）
            log.error("Failed to save quota record: userId={}, taskId={}", userId, taskId, e);
        }
    }

    // ── 查询接口（供用户/管理员使用） ─────────────────────────────────────────

    public List<QuotaRecord> getUserRecords(Long userId) {
        return quotaRecordRepository.findByUserIdOrderByRecordedAtDesc(userId);
    }

    public Long getUserDailyUsage(Long userId) {
        LocalDateTime dayStart = LocalDateTime.now().toLocalDate().atStartOfDay();
        LocalDateTime dayEnd   = dayStart.plusDays(1);
        return quotaRecordRepository.sumTokensByUserIdAndTimeRange(userId, dayStart, dayEnd);
    }

    public List<Object[]> getProviderStats(LocalDateTime from) {
        return quotaRecordRepository.sumTokensByProviderSince(from);
    }
}
