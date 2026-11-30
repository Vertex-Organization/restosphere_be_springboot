package com.vertex.restosphere.entity;

import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.common.enums.MenuItemStatus;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(
        name = "approval_requests",
        indexes = {
            @Index(name = "idx_approval_requests_type_status", columnList = "type, status"),
            @Index(name = "idx_approval_requests_target_id", columnList = "target_id"),
            @Index(name = "idx_approval_requests_requested_by", columnList = "requested_by")
        })
public class ApprovalRequest extends BaseEntity {
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private DiscountMode discountMode;

    @Column(precision = 14, scale = 2)
    private BigDecimal discountValue;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private MenuItemStatus menuStatus;

    public enum Type {
        DISCOUNT,
        CANCEL_ITEM,
        RESERVATION,
        BILL_ADJUSTMENT,
        PAYMENT_VOID,
        MENU_STATUS,
        MERGE_TABLE,
        SPLIT_TABLE
    }

    public enum Status {
        PENDING,
        APPROVED,
        REJECTED,
        WITHDRAWN
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by", nullable = false)
    private Employee requestedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "decided_by")
    private Employee decidedBy;

    @Column(nullable = false, length = 50)
    private String targetType;

    @Column(nullable = false)
    private UUID targetId;

    @Column(precision = 14, scale = 0)
    private BigDecimal amount;

    @Column(nullable = false, length = 2000)
    private String reason;

    @Column(length = 2000)
    private String decisionNote;

    private Instant decidedAt;

    /** Ghép/tách bàn: bàn gửi yêu cầu (ghép vào hoặc tách ra). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_session_id")
    private TableSession sourceSession;

    /** Ghép bàn: bàn giữ hóa đơn sau khi ghép. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_session_id")
    private TableSession targetSession;

    /** Tách bàn: bàn trống nhận khách. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "target_table_id")
    private RestaurantTable targetTable;

    private Integer guestCount;

    @ManyToMany
    @JoinTable(
            name = "approval_request_items",
            joinColumns = @JoinColumn(name = "approval_request_id"),
            inverseJoinColumns = @JoinColumn(name = "order_item_id"))
    private Set<OrderItem> selectedItems = new HashSet<>();
}
