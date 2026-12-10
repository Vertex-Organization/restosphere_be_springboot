package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationItem;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ReservationItemRepository extends JpaRepository<ReservationItem, UUID> {

    boolean existsByMenuItemId(UUID menuItemId);

    @Query("select i from ReservationItem i join fetch i.menuItem where i.reservation.id in :ids")
    List<ReservationItem> findWithMenuItemByReservationIdIn(Collection<UUID> ids);

    List<ReservationItem> findByReservation(Reservation reservation);

    @Query(
            "select count(distinct i.reservation.id) from ReservationItem i"
                    + " where i.menuItem.id = :menuItemId"
                    + " and i.reservation.status = com.vertex.restosphere.entity.Reservation.Status.CONFIRMED"
                    + " and i.reservation.endsAt > :now"
                    + " and i.status in (com.vertex.restosphere.entity.ReservationItem.Status.WAITING,"
                    + " com.vertex.restosphere.entity.ReservationItem.Status.PREPARING,"
                    + " com.vertex.restosphere.entity.ReservationItem.Status.READY)")
    long countUpcomingConfirmedWithItem(UUID menuItemId, Instant now);
}
