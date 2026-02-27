package com.tokenapi.gateway.filter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 全局鉴权过滤器（最高优先级执行）。
 *
 * <p>支持两种凭证：
 * <ol>
 *   <li><b>JWT Token</b>：用于 Dashboard / Admin 登录后的访问</li>
 *   <li><b>用户 API Key</b>（格式：{@code pk-xxx}）：用于 API 直接调用</li>
 * </ol>
 *
 * <p>鉴权成功后，将 {@code X-User-Id} 和 {@code X-User-Plan} 透传到下游服务。
 */
@Slf4j
@Component
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    /** 跳过鉴权的路径前缀 */
    private static final List<String> SKIP_PATHS = List.of(
            "/v1/auth/login",
            "/v1/auth/register",
            "/v1/auth/refresh",
            "/actuator"
    );

    @Value("${token-api.jwt.secret}")
    private String jwtSecret;

    private final ReactiveStringRedisTemplate redisTemplate;

    public AuthGlobalFilter(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();

        // 白名单路径直接放行
        if (SKIP_PATHS.stream().anyMatch(path::startsWith)) {
            return chain.filter(exchange);
        }

        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return unauthorized(exchange, "Missing or invalid Authorization header");
        }

        String token = authHeader.substring(7);

        // 根据 token 格式分发鉴权逻辑
        if (token.startsWith("pk-")) {
            return verifyApiKey(token, exchange, chain);
        } else {
            return verifyJwt(token, exchange, chain);
        }
    }

    // ── JWT 鉴权 ──────────────────────────────────────────────────────────────

    private Mono<Void> verifyJwt(String token, ServerWebExchange exchange, GatewayFilterChain chain) {
        try {
            SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            String userId = claims.getSubject();
            String plan   = claims.get("plan", String.class);

            return chain.filter(withUserHeaders(exchange, userId, plan));
        } catch (JwtException e) {
            log.warn("JWT validation failed: {}", e.getMessage());
            return unauthorized(exchange, "Invalid or expired token");
        }
    }

    // ── API Key 鉴权（查 Redis 缓存） ─────────────────────────────────────────

    private Mono<Void> verifyApiKey(String apiKey, ServerWebExchange exchange, GatewayFilterChain chain) {
        // Redis key 格式：api_key:{hash}  → value: userId:plan
        String redisKey = "api_key:" + apiKey;
        return redisTemplate.opsForValue().get(redisKey)
                .flatMap(value -> {
                    // value 格式："{userId}:{plan}"
                    String[] parts = value.split(":", 2);
                    String userId = parts[0];
                    String plan   = parts.length > 1 ? parts[1] : "free";

                    // 写入 exchange attribute 供限流 KeyResolver 使用
                    exchange.getAttributes().put("userId", userId);

                    return chain.filter(withUserHeaders(exchange, userId, plan));
                })
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("API key not found or expired: {}", apiKey.substring(0, 8) + "***");
                    return unauthorized(exchange, "Invalid API key");
                }));
    }

    // ── 工具方法 ──────────────────────────────────────────────────────────────

    private ServerWebExchange withUserHeaders(ServerWebExchange exchange, String userId, String plan) {
        exchange.getAttributes().put("userId", userId);
        return exchange.mutate()
                .request(r -> r.headers(headers -> {
                    headers.set("X-User-Id", userId);
                    headers.set("X-User-Plan", plan != null ? plan : "free");
                    // 防止外部伪造这两个 header
                }))
                .build();
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String reason) {
        log.debug("Unauthorized: {}", reason);
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().set("Content-Type", "application/json");
        byte[] body = ("{\"code\":401,\"message\":\"" + reason + "\"}").getBytes(StandardCharsets.UTF_8);
        return exchange.getResponse().writeWith(
                Mono.just(exchange.getResponse().bufferFactory().wrap(body))
        );
    }

    @Override
    public int getOrder() {
        // 在所有 Gateway 内置 filter 之前执行
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
