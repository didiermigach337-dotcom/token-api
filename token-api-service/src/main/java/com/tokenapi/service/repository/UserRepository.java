package com.tokenapi.service.repository;

import com.tokenapi.service.domain.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /** 分页查询，支持按邮箱模糊过滤 */
    @Query("SELECT u FROM User u WHERE (:email IS NULL OR u.email LIKE %:email%)")
    Page<User> findByEmailContaining(String email, Pageable pageable);

    /** 直接更新套餐（避免先查再改） */
    @Modifying
    @Query("UPDATE User u SET u.planId = :planId WHERE u.id = :userId")
    int updatePlanId(Long userId, Integer planId);

    /** 直接更新状态 */
    @Modifying
    @Query("UPDATE User u SET u.status = :status WHERE u.id = :userId")
    int updateStatus(Long userId, Integer status);
}
