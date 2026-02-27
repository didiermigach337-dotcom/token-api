package com.tokenapi.service.controller;

import com.tokenapi.service.common.Result;
import com.tokenapi.service.domain.dto.AdminKeyRequest;
import com.tokenapi.service.domain.entity.UpstreamKey;
import com.tokenapi.service.service.AdminKeyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 管理员上游 Key 管理接口。
 *
 * <p>所有接口需要 {@code X-User-Plan: admin}，
 * 由 {@link com.tokenapi.service.filter.AdminAuthInterceptor} 拦截校验。
 *
 * <h3>接口列表</h3>
 * <pre>
 *   GET    /v1/admin/keys              列出所有 Key
 *   POST   /v1/admin/keys              新增 Key
 *   GET    /v1/admin/keys/{id}         查询单个 Key 详情
 *   GET    /v1/admin/keys/{id}/stats   查询 Key 实时运行状态
 *   PUT    /v1/admin/keys/{id}         更新 Key 配置
 *   POST   /v1/admin/keys/{id}/enable  启用 Key
 *   POST   /v1/admin/keys/{id}/disable 禁用 Key
 *   POST   /v1/admin/keys/{id}/sync    手动同步 Key 到 Redis
 *   DELETE /v1/admin/keys/{id}         删除 Key
 * </pre>
 */
@RestController
@RequestMapping("/v1/admin/keys")
@RequiredArgsConstructor
public class AdminKeyController {

    private final AdminKeyService adminKeyService;

    /** 列出所有上游 Key（可按 provider 过滤） */
    @GetMapping
    public Result<List<UpstreamKey>> listKeys(
            @RequestParam(required = false) String provider) {
        return Result.ok(adminKeyService.listKeys(provider));
    }

    /** 新增上游 Key */
    @PostMapping
    public Result<UpstreamKey> createKey(@RequestBody @Valid AdminKeyRequest req) {
        return Result.ok(adminKeyService.createKey(req));
    }

    /** 查询单个 Key 详情（不返回 keyValue 明文） */
    @GetMapping("/{id}")
    public Result<UpstreamKey> getKey(@PathVariable Long id) {
        return Result.ok(adminKeyService.getKey(id));
    }

    /** 查询 Key 实时运行状态（Redis 数据 + DB 统计合并） */
    @GetMapping("/{id}/stats")
    public Result<Map<String, Object>> getKeyStats(@PathVariable Long id) {
        return Result.ok(adminKeyService.getKeyStats(id));
    }

    /** 更新 Key 配置 */
    @PutMapping("/{id}")
    public Result<UpstreamKey> updateKey(@PathVariable Long id,
                                         @RequestBody @Valid AdminKeyRequest req) {
        return Result.ok(adminKeyService.updateKey(id, req));
    }

    /** 启用 Key */
    @PostMapping("/{id}/enable")
    public Result<Void> enableKey(@PathVariable Long id) {
        adminKeyService.enableKey(id);
        return Result.ok("已启用", null);
    }

    /** 禁用 Key（暂停调度，保留统计数据） */
    @PostMapping("/{id}/disable")
    public Result<Void> disableKey(@PathVariable Long id) {
        adminKeyService.disableKey(id);
        return Result.ok("已禁用", null);
    }

    /** 手动将 Key 信息重新同步到 Redis（配置变更后使用） */
    @PostMapping("/{id}/sync")
    public Result<Void> syncKey(@PathVariable Long id) {
        adminKeyService.syncToRedis(id);
        return Result.ok("已同步到 Redis", null);
    }

    /** 永久删除 Key（慎用，无法恢复） */
    @DeleteMapping("/{id}")
    public Result<Void> deleteKey(@PathVariable Long id) {
        adminKeyService.deleteKey(id);
        return Result.ok("已删除", null);
    }
}
