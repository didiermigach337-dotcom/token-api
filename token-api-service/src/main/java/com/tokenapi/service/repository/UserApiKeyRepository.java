package com.tokenapi.service.repository;

import com.tokenapi.service.domain.entity.UserApiKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserApiKeyRepository extends JpaRepository<UserApiKey, Long> {

    List<UserApiKey> findByUserIdAndStatus(Long userId, Integer status);

    List<UserApiKey> findByUserId(Long userId);
}
