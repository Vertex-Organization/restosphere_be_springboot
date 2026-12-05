package com.vertex.restosphere.dto.request;

import com.vertex.restosphere.common.enums.DiscountMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;

public record DiscountCodeCreateRequest(
        @NotBlank(message = "Vui lòng nhập mã giảm giá.") String code,
        @NotNull(message = "Vui lòng chọn loại giảm giá.") DiscountMode mode,
        @NotNull(message = "Vui lòng nhập giá trị giảm.") BigDecimal value,
        BigDecimal minSubtotal,
        BigDecimal maxDiscount,
        @NotNull(message = "Vui lòng nhập thời gian bắt đầu.") Instant startsAt,
        @NotNull(message = "Vui lòng nhập thời gian kết thúc.") Instant endsAt,
        Integer usageLimit,
        Boolean memberOnly,
        Boolean active) {}
