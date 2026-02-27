package com.tokenapi.service.filter;

import com.tokenapi.service.common.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Admin 接口鉴权拦截器。
 *
 * <p>检查网关透传的 {@code X-User-Plan} header 是否为 {@code admin}。
 * 如需提升为 admin，在数据库将对应用户的 {@code plan_id} 设为 4（admin 套餐）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminAuthInterceptor implements HandlerInterceptor {

    private static final String ADMIN_PLAN = "admin";

    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request,
                             HttpServletResponse response,
                             Object handler) throws Exception {
        String plan   = request.getHeader("X-User-Plan");
        String userId = request.getHeader("X-User-Id");

        if (!ADMIN_PLAN.equals(plan)) {
            log.warn("Admin access denied: userId={}, plan={}, path={}", userId, plan, request.getRequestURI());
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(
                    objectMapper.writeValueAsString(Result.fail(403, "Admin access required"))
            );
            return false;
        }

        log.debug("Admin request: userId={}, path={}", userId, request.getRequestURI());
        return true;
    }
}
