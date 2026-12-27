package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.TableSession;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderItemRepository extends JpaRepository<OrderItem, UUID> {

    boolean existsByMenuItemId(UUID menuItemId);

    java.util.List<OrderItem> findByOrderSessionId(UUID sessionId);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"menuItem", "chef"})
    java.util.List<OrderItem> findByOrderIdIn(java.util.Collection<UUID> orderIds);

    boolean existsByOrderSessionAndStatusIn(
            TableSession session, Collection<OrderItem.Status> statuses);

    /** Billable-side view of a bill: every session merged into it, carts not yet sent excluded. */
    @org.springframework.data.jpa.repository.Query(
            "select i from OrderItem i join i.order o where o.session.bill.id = :billId and"
                    + " i.status <> com.vertex.restosphere.entity.OrderItem.Status.DRAFT order by"
                    + " i.createdAt asc")
    java.util.List<OrderItem> findSentByBillId(
            @org.springframework.data.repository.query.Param("billId") UUID billId);

    @org.springframework.data.jpa.repository.Query(
            "select i from OrderItem i join fetch i.order o join fetch o.session s join fetch s.bill"
                    + " where i.id in :ids")
    java.util.List<OrderItem> findWithOrderByIdIn(
            @org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);
    /**
     * A renamed dish shows its new name on every bill and in the waiter history, so lines of the
     * same dish ordered before and after the rename stay one dish.
     */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query(
            "update OrderItem i set i.itemName = :name where i.menuItem.id = :menuItemId"
                    + " and i.itemName <> :name")
    int renameMenuItem(
            @org.springframework.data.repository.query.Param("menuItemId") UUID menuItemId,
            @org.springframework.data.repository.query.Param("name") String name);
}
