package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Order;
import com.vertex.restosphere.entity.TableSession;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    // Don trong ngay + don cua phien chua dong; nap san ban, khu, waiter (khong N+1).
    @EntityGraph(attributePaths = {"session.table.area", "waiter"})
    @Query(
            "select o from Order o where o.status = :submitted and ((o.createdAt >= :from and o.createdAt < :to) "
                    + "or o.session.status <> :closed) order by o.createdAt asc, o.id asc")
    List<Order> findForManager(
            @Param("submitted") Order.Status submitted,
            @Param("closed") TableSession.Status closed,
            @Param("from") Instant from,
            @Param("to") Instant to);

    // Kitchen board: orders of a session still open, orders with a dish left to cook or carry, and
    // anything sent since {@code since} (the history page); old closed work is left out.
    @EntityGraph(attributePaths = {"session.table.area", "waiter"})
    @Query(
            "select o from Order o where o.status = :submitted and (o.session.status <> :closed"
                    + " or o.submittedAt >= :since or exists (select 1 from OrderItem i where"
                    + " i.order = o and i.status in :unfinished)) order by o.submittedAt asc")
    List<Order> findForKitchen(
            @Param("submitted") Order.Status submitted,
            @Param("closed") TableSession.Status closed,
            @Param("since") Instant since,
            @Param("unfinished") java.util.Collection<com.vertex.restosphere.entity.OrderItem.Status> unfinished);

    @Query("select coalesce(max(o.roundNumber), 0) from Order o where o.session = :session")
    int findLastRoundNumber(TableSession session);

    List<Order> findBySessionAndStatus(TableSession session, Order.Status status);

    Optional<Order> findBySessionAndWaiterAndStatus(
            TableSession session, Employee waiter, Order.Status status);
}
