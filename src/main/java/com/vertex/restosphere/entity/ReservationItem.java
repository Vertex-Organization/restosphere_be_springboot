package com.vertex.restosphere.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Check;

@Getter
@Setter
@Entity
@Table(
        name = "reservation_items",
        indexes = {
            @Index(name = "idx_reservation_items_reservation_id", columnList = "reservation_id"),
            @Index(name = "idx_reservation_items_menu_item_id", columnList = "menu_item_id")
        })
@Check(constraints = "quantity > 0 and unit_price >= 0")
public class ReservationItem extends BaseEntity {
    public enum Status {
        WAITING,
        PREPARING,
        READY,
        REJECTED,
        CANCELLED
    }

    @Version private long version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.WAITING;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "chef_id")
    private Employee chef;

    private Instant startedAt;
    private Instant readyAt;

    @Column(length = 1000)
    private String rejectionReason;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false)
    private Reservation reservation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "menu_item_id", nullable = false)
    private MenuItem menuItem;

    @Column(nullable = false, precision = 10, scale = 3)
    private BigDecimal quantity;

    @Column(nullable = false, precision = 12, scale = 0)
    private BigDecimal unitPrice;

    @Column(length = 1000)
    private String note;
}
