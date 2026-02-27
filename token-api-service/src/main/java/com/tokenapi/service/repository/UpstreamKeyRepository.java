package com.tokenapi.service.repository;

import com.tokenapi.service.domain.entity.UpstreamKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UpstreamKeyRepository extends JpaRepository<UpstreamKey, Long> {

    List<UpstreamKey> findByProviderAndStatus(String provider, Integer status);

    List<UpstreamKey> findByStatus(Integer status);

    @Modifying
    @Query("UPDATE UpstreamKey k SET k.healthScore = :score WHERE k.id = :id")
    void updateHealthScore(Long id, int score);

    @Modifying
    @Query("UPDATE UpstreamKey k SET k.totalTokens = k.totalTokens + :delta WHERE k.id = :id")
    void incrementTotalTokens(Long id, long delta);
}
