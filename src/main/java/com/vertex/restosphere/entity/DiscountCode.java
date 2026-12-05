package com.vertex.restosphere.entity;

import com.vertex.restosphere.common.enums.DiscountMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "discount_codes")
public class DiscountCode extends BaseEntity {
    @Version private long version;

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DiscountMode mode;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal value;

    @Column(nullable = false, precision = 14, scale = 0)
    private BigDecimal minSubtotal = BigDecimal.ZERO;

    @Column(precision = 14, scale = 0)
    private BigDecimal maxDiscount;

    @Column(nullable = false)
    private Instant startsAt;

    @Column(nullable = false)
    private Instant endsAt;

    private Integer usageLimit;

    @Column(nullable = false)
    private int usedCount;

    @Column(nullable = false)
    private boolean memberOnly;

    @Column(nullable = false)
    private boolean active = true;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_id")
    private Employee createdBy;
}
