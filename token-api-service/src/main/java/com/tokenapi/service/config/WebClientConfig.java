package com.tokenapi.service.config;

import io.netty.channel.ChannelOption;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;

/**
 * WebClient 配置（仅用于 Worker 调用上游 AI API，不替换 Spring MVC）。
 *
 * <p>关键参数：
 * <ul>
 *   <li>连接超时：5 秒</li>
 *   <li>响应超时：120 秒（流式生成可能较长）</li>
 *   <li>不设置 maxInMemorySize，流式读取不缓存响应体</li>
 * </ul>
 */
@Configuration
public class WebClientConfig {

    @Bean
    public WebClient webClient() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 5_000)
                .responseTimeout(Duration.ofSeconds(120));

        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                // 流式模式不限制内存缓冲（每个 chunk 立即处理）
                .codecs(config -> config.defaultCodecs().maxInMemorySize(256 * 1024))
                .build();
    }
}
