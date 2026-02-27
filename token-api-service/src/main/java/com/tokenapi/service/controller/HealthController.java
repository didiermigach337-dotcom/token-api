package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import org.springframework.boot.actuate.health.Health;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 健康检查与基础信息接口。
 */
@RestController
public class HealthController {

    @GetMapping("/v1/ping")
    public Result<Map<String, String>> ping() {
        return Result.ok(Map.of("status", "ok", "service", "token-api-service"));
    }
}
