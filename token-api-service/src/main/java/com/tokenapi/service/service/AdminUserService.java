package com.tokenapi.service.service;

import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.domain.entity.User;
import com.tokenapi.service.repository.PlanRepository;
import com.tokenapi.service.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin 用户管理服务：列表、套餐变更、禁用/启用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

    private final UserRepository userRepository;
    private final PlanRepository planRepository;

    /**
     * 分页查询用户列表。
     *
     * @param email  邮箱关键字（可空）
     * @param page   页码（0 起）
     * @param size   每页条数
     * @return 分页结果
     */
    public Page<User> listUsers(String email, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        return userRepository.findByEmailContaining(email, pageable);
    }

    /**
     * 获取单个用户详情。
     */
    public User getUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> BusinessException.notFound("用户不存在"));
    }

    /**
     * 修改用户套餐。
     *
     * @param userId 目标用户 ID
     * @param planId 新套餐 ID（1-4）
     */
    @Transactional
    public void updatePlan(Long userId, Integer planId) {
        if (!userRepository.existsById(userId)) {
            throw BusinessException.notFound("用户不存在");
        }
        if (!planRepository.existsById(planId)) {
            throw BusinessException.badRequest("套餐不存在: planId=" + planId);
        }
        int rows = userRepository.updatePlanId(userId, planId);
        if (rows == 0) {
            throw BusinessException.notFound("用户不存在");
        }
        log.info("Admin updated plan: userId={}, newPlanId={}", userId, planId);
    }

    /**
     * 禁用用户（status = 0）。
     */
    @Transactional
    public void disableUser(Long userId) {
        setStatus(userId, 0);
        log.info("Admin disabled user: userId={}", userId);
    }

    /**
     * 启用用户（status = 1）。
     */
    @Transactional
    public void enableUser(Long userId) {
        setStatus(userId, 1);
        log.info("Admin enabled user: userId={}", userId);
    }

    private void setStatus(Long userId, Integer status) {
        if (!userRepository.existsById(userId)) {
            throw BusinessException.notFound("用户不存在");
        }
        userRepository.updateStatus(userId, status);
    }
}
