package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.DiscountCode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DiscountCodeRepository extends JpaRepository<DiscountCode, UUID> {

    Optional<DiscountCode> findByCode(String code);

    boolean existsByCode(String code);

    List<DiscountCode> findAllByOrderByCreatedAtDesc();

    /** Mã thành viên đang bật và đang trong thời gian áp dụng (startsAt <= now < endsAt). */
    List<DiscountCode>
            findByMemberOnlyTrueAndActiveTrueAndStartsAtLessThanEqualAndEndsAtAfterOrderByEndsAtAsc(
                    Instant startsBy, Instant endsAfter);
}
