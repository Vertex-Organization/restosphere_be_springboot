package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.ClosedDay;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ClosedDayRepository extends JpaRepository<ClosedDay, UUID> {

    List<ClosedDay> findByEndDateGreaterThanEqualOrderByStartDate(LocalDate from);

    List<ClosedDay> findAllByOrderByStartDateDesc();

    @Query(
            "select count(d) > 0 from ClosedDay d where d.startDate <= :end and d.endDate >="
                    + " :start")
    boolean overlaps(LocalDate start, LocalDate end);

    @Query(
            "select d from ClosedDay d where d.startDate <= :day and d.endDate >= :day order by"
                    + " d.startDate limit 1")
    Optional<ClosedDay> covering(LocalDate day);
}
