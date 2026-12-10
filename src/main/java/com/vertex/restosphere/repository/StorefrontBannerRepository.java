package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.StorefrontBanner;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StorefrontBannerRepository extends JpaRepository<StorefrontBanner, UUID> {

    List<StorefrontBanner> findAllByOrderBySortOrderAscCreatedAtAsc();

    List<StorefrontBanner> findByVisibleTrueOrderBySortOrderAscCreatedAtAsc();

    @Query("select coalesce(max(b.sortOrder), 0) + 1 from StorefrontBanner b")
    int nextSortOrder();
}