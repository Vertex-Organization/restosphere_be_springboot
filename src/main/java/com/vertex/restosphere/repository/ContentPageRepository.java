package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.ContentPage;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContentPageRepository extends JpaRepository<ContentPage, UUID> {

    List<ContentPage> findAllByOrderByUpdatedAtDesc();

    List<ContentPage> findByStatusOrderByTitle(ContentPage.Status status);

    Optional<ContentPage> findBySlugAndStatus(String slug, ContentPage.Status status);

    boolean existsBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, UUID id);
}