package com.vertex.restosphere.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

/** A day or range of days (restaurant timezone, inclusive) on which no booking may start. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(
        name = "closed_days",
        indexes = @Index(name = "idx_closed_days_end_date", columnList = "end_date"))
@Check(name = "ck_closed_days_range", constraints = "end_date >= start_date")
public class ClosedDay extends BaseEntity {

    @Column(nullable = false)
    private LocalDate startDate;

    @Column(nullable = false)
    private LocalDate endDate;

    @Column(length = 150)
    private String reason;

    public boolean covers(LocalDate day) {
        return !day.isBefore(startDate) && !day.isAfter(endDate);
    }
}
