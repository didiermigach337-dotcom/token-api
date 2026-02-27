package com.tokenapi.service.repository;

import com.tokenapi.service.common.enums.TaskStatus;
import com.tokenapi.service.domain.entity.Task;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface TaskRepository extends JpaRepository<Task, String> {

    List<Task> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<Task> findByStatus(TaskStatus status);

    Optional<Task> findByIdAndUserId(String id, Long userId);

    /** 统计指定时间范围内各状态的任务数 */
    @Query("SELECT t.status, COUNT(t) FROM Task t WHERE t.createdAt >= :from GROUP BY t.status")
    List<Object[]> countByStatusSince(LocalDateTime from);

    /** 统计指定时间范围内各供应商的任务数 */
    @Query("SELECT t.provider, COUNT(t) FROM Task t WHERE t.createdAt >= :from GROUP BY t.provider")
    List<Object[]> countByProviderSince(LocalDateTime from);

    /** 总任务数 */
    long count();
}
