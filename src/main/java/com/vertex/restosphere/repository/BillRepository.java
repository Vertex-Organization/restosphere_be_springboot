package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.Bill;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BillRepository extends JpaRepository<Bill, UUID> {

    boolean existsByStatus(Bill.Status status);

    boolean existsByDiscountCodeId(UUID discountCodeId);

    /** Bills still open that carry this code: it is not redeemed until the bill is paid. */
    long countByDiscountCodeIdAndStatus(UUID discountCodeId, Bill.Status status);

    boolean existsByDiscountCodeIdAndDiscountCustomerIdAndStatus(
            UUID discountCodeId, UUID customerId, Bill.Status status);

    @org.springframework.data.jpa.repository.EntityGraph(
            attributePaths = {"sessions", "sessions.table", "sessions.table.area"})
    java.util.List<Bill> findAllByOrderByCreatedAtAsc();

    @org.springframework.data.jpa.repository.EntityGraph(
            attributePaths = {
                "sessions",
                "sessions.table",
                "sessions.table.area",
                "sessions.waiter"
            })
    java.util.Optional<Bill> findDetailedById(UUID id);
}
