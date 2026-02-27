package com.tokenapi.service.service;

import com.tokenapi.service.common.exception.BusinessException;
import com.tokenapi.service.config.RabbitMQConfig;
import com.tokenapi.service.domain.dto.ChatRequest;
import com.tokenapi.service.domain.entity.Plan;
import com.tokenapi.service.repository.PlanRepository;
import com.tokenapi.service.repository.TaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ChatService 单元测试——重点覆盖配额检查逻辑。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    @Mock private TaskRepository      taskRepository;
    @Mock private PlanRepository      planRepository;
    @Mock private RabbitTemplate      rabbitTemplate;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private MetricsService      metricsService;
    @Mock private ValueOperations<String, String> valueOps;

    @InjectMocks
    private ChatService chatService;

    // ── 套餐配置 ──────────────────────────────────────────────────────────────

    private Plan freePlan() {
        Plan p = new Plan(); p.setId(1); p.setDailyTokenLimit(100_000L); return p;
    }

    private Plan adminPlan() {
        Plan p = new Plan(); p.setId(4); p.setDailyTokenLimit(-1L); return p;
    }

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        // 默认加载免费版和管理员套餐
        when(planRepository.findAll()).thenReturn(List.of(freePlan(), adminPlan()));
        chatService.reloadPlanLimits(); // 触发 @PostConstruct 逻辑
    }

    // ── 配额检查：正常通过 ─────────────────────────────────────────────────────

    @Test
    void checkQuota_whenRemaining_shouldPass() {
        when(valueOps.get(anyString())).thenReturn("50000"); // 还有余量
        // 不抛异常 = 通过
        assertThatNoException().isThrownBy(() -> invokeCreateTask("free"));
    }

    @Test
    void checkQuota_whenFirstRequest_shouldInitAndPass() {
        when(valueOps.get(anyString())).thenReturn(null); // Redis 未初始化
        assertThatNoException().isThrownBy(() -> invokeCreateTask("free"));
        // 验证初始化了配额
        verify(valueOps).set(anyString(), eq("100000"), any());
    }

    @Test
    void checkQuota_whenExhausted_shouldThrow429() {
        when(valueOps.get(anyString())).thenReturn("0");
        assertThatThrownBy(() -> invokeCreateTask("free"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("配额已用尽");
    }

    // ── 管理员无限制 ──────────────────────────────────────────────────────────

    @Test
    void checkQuota_adminPlan_shouldAlwaysPass() {
        // admin 配额 = -1（无限制），Redis 返回什么都不应被检查
        assertThatNoException().isThrownBy(() -> invokeCreateTask("admin"));
        verify(valueOps, never()).get(anyString());
    }

    @Test
    void checkQuota_adminPlan_negativeShouldNotBeTreatedAsExhausted() {
        // 确保 -1 不被当做"已用完"
        when(valueOps.get(anyString())).thenReturn("-1");
        assertThatNoException().isThrownBy(() -> invokeCreateTask("admin"));
    }

    // ── 辅助：直接触发 checkQuota（通过反射调用私有方法） ────────────────────

    private void invokeCreateTask(String plan) throws Exception {
        // 调用私有 checkQuota 方法
        var method = ChatService.class.getDeclaredMethod("checkQuota", Long.class, String.class);
        method.setAccessible(true);
        try {
            method.invoke(chatService, 1L, plan);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw e;
        }
    }
}
