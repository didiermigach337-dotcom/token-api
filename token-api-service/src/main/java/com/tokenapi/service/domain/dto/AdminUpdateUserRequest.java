package com.tokenapi.service.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * Admin 修改用户套餐的请求体。
 */
@Data
public class AdminUpdateUserRequest {

    @NotNull(message = "planId 不能为空")
    @Min(value = 1, message = "planId 最小为 1")
    @Max(value = 4, message = "planId 最大为 4")
    private Integer planId;
}
