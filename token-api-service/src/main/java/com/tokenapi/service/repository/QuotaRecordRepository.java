package com.tokenapi.service.repository;

import com.tokenapi.service.domain.entity.QuotaRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface QuotaRecordRepository extends JpaRepository<QuotaRecord, Long> {

    List<QuotaRecord> findByUserIdOrderByRecordedAtDesc(Long userId);

    /** 查询某用户指定时间范围内的 Token 消耗总量 */
    @Query("SELECT COALESCE(SUM(q.totalTokens), 0) FROM QuotaRecord q " +
           "WHERE q.userId = :userId AND q.recordedAt >= :from AND q.recordedAt < :to")
    Long sumTokensByUserIdAndTimeRange(Long userId, LocalDateTime from, LocalDateTime to);

    /** 查询全平台各供应商 Token 用量（管理统计） */
    @Query("SELECT q.provider, SUM(q.totalTokens) FROM QuotaRecord q " +
           "WHERE q.recordedAt >= :from GROUP BY q.provider")
    List<Object[]> sumTokensByProviderSince(LocalDateTime from);
}
