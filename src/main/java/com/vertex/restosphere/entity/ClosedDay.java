package com.vertex.restosphere.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "closed_days")
public class ClosedDay extends BaseEntity {
    @Column(nullable = false, unique = true)
    private LocalDate day;

    private String reason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private Employee createdBy;
}
