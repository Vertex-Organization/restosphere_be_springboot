package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.DiscountCodeRedemption;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DiscountCodeRedemptionRepository
        extends JpaRepository<DiscountCodeRedemption, UUID> {

    boolean existsByDiscountCodeIdAndCustomerId(UUID discountCodeId, UUID customerId);

    boolean existsByBillId(UUID billId);

    boolean existsByDiscountCodeId(UUID discountCodeId);
}
