package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record CashierDiscountCodeRequest(
        @NotBlank(message = "Vui lòng nhập mã giảm giá.") String code,
        String phone,
        @NotNull Long billVersion) {}
