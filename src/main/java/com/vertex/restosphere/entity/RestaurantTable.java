package com.vertex.restosphere.entity;

import com.vertex.restosphere.common.enums.TableStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "restaurant_tables",
        indexes =
                @Index(name = "idx_restaurant_tables_area_status", columnList = "area_id, status"))
public class RestaurantTable extends BaseEntity {

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "area_id", nullable = false)
    private Area area;

    @Column(nullable = false)
    private int capacity;

    private Integer floorSlot;

    // Free placement on the floor image in percent (center, size); null = legacy slot.
    @Column(name = "plan_x")
    private Double planX;

    @Column(name = "plan_y")
    private Double planY;

    @Column(name = "plan_w")
    private Double planW;

    @Column(name = "plan_h")
    private Double planH;

    private Integer planRotation;

    @Column(length = 10)
    private String planShape;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TableStatus status = TableStatus.AVAILABLE;
}
