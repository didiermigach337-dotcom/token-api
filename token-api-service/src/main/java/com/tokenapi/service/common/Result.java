package com.tokenapi.service.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;

/**
 * 统一 API 响应包装器。
 *
 * <p>使用示例：
 * <pre>
 *   return Result.ok(data);
 *   return Result.fail(400, "参数错误");
 * </pre>
 *
 * @param <T> 数据类型
 */
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class Result<T> {

    private final int     code;
    private final String  message;
    private final T       data;

    private Result(int code, String message, T data) {
        this.code    = code;
        this.message = message;
        this.data    = data;
    }

    // ── 成功 ──────────────────────────────────────────────────────────────────

    public static <T> Result<T> ok() {
        return new Result<>(200, "success", null);
    }

    public static <T> Result<T> ok(T data) {
        return new Result<>(200, "success", data);
    }

    public static <T> Result<T> ok(String message, T data) {
        return new Result<>(200, message, data);
    }

    // ── 失败 ──────────────────────────────────────────────────────────────────

    public static <T> Result<T> fail(String message) {
        return new Result<>(500, message, null);
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null);
    }

    // ── 常用状态码 ─────────────────────────────────────────────────────────────

    public static <T> Result<T> badRequest(String message) {
        return new Result<>(400, message, null);
    }

    public static <T> Result<T> unauthorized() {
        return new Result<>(401, "Unauthorized", null);
    }

    public static <T> Result<T> forbidden() {
        return new Result<>(403, "Forbidden", null);
    }

    public static <T> Result<T> notFound(String message) {
        return new Result<>(404, message, null);
    }

    public static <T> Result<T> tooManyRequests() {
        return new Result<>(429, "Too many requests, please try again later", null);
    }

    public boolean isSuccess() {
        return this.code == 200;
    }
}
