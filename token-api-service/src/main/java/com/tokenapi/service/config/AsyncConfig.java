package com.tokenapi.service.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

/**
 * 异步任务线程池配置。
 *
 * <p>用于 {@link com.tokenapi.service.service.QuotaRecordService} 的异步落库，
 * 不阻塞 Worker 主流程。
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean(name = "quotaAsyncExecutor")
    public Executor quotaAsyncExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(500);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("quota-async-");
        // 队列满时由调用者线程执行（降级，不丢数据）
        executor.setRejectedExecutionHandler((r, e) -> r.run());
        executor.initialize();
        return executor;
    }
}
