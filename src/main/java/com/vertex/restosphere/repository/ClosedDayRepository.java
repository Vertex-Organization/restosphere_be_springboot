package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.ClosedDay;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClosedDayRepository extends JpaRepository<ClosedDay, UUID> {
    boolean existsByDay(LocalDate day);

    List<ClosedDay> findByDayGreaterThanEqualOrderByDayAsc(LocalDate from);

    List<ClosedDay> findByDayBetweenOrderByDayAsc(LocalDate from, LocalDate to);
}
