package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.entity.DiscountCode;
import java.math.BigDecimal;
import java.time.Instant;

/** Mã giảm giá dành cho thành viên đang dùng được, báo cho khách ngay sau khi đăng ký. */
public record MemberOfferResponse(
        String code,
        DiscountMode mode,
        BigDecimal value,
        BigDecimal minSubtotal,
        BigDecimal maxDiscount,
        Instant endsAt) {

    public static MemberOfferResponse from(DiscountCode c) {
        return new MemberOfferResponse(
                c.getCode(),
                c.getMode(),
                c.getValue(),
                c.getMinSubtotal(),
                c.getMaxDiscount(),
                c.getEndsAt());
    }
}
