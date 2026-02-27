package com.tokenapi.gateway.config;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

@Configuration
public class RateLimiterConfig {

    /**
     * 基于用户 ID 的限流 Key。
     * AuthGlobalFilter 鉴权成功后将 userId 写入 exchange attributes，
     * 此处取出作为 Redis 限流 key。
     */
    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> Mono.justOrEmpty(
                (String) exchange.getAttribute("userId")
        ).defaultIfEmpty("anonymous");
    }
}
