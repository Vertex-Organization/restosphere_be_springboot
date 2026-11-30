package com.vertex.restosphere.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.entity.DiscountCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiscountCodeResponse(
        UUID id,
        String code,
        DiscountMode mode,
        BigDecimal value,
        BigDecimal minSubtotal,
        BigDecimal maxDiscount,
        Instant startsAt,
        Instant endsAt,
        Integer usageLimit,
        int usedCount,
        boolean memberOnly,
        boolean active,
        String createdBy,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public static DiscountCodeResponse from(DiscountCode c) {
        return new DiscountCodeResponse(
                c.getId(),
                c.getCode(),
                c.getMode(),
                c.getValue(),
                c.getMinSubtotal(),
                c.getMaxDiscount(),
                c.getStartsAt(),
                c.getEndsAt(),
                c.getUsageLimit(),
                c.getUsedCount(),
                c.isMemberOnly(),
                c.isActive(),
                Values.id(c.getCreatedBy()),
                c.getCreatedAt(),
                c.getUpdatedAt(),
                c.getVersion());
    }
}
