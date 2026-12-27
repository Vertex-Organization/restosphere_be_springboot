package com.vertex.restosphere.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A free-text page of the public site, reached at {@code /pages/{slug}} once published. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "content_pages")
public class ContentPage extends BaseEntity {

    public enum Status {
        DRAFT,
        PUBLISHED,
        ARCHIVED
    }

    @Column(nullable = false, length = 120)
    private String title;

    @Column(nullable = false, unique = true, length = 80)
    private String slug;

    @Column(nullable = false, columnDefinition = "text")
    private String body = "";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.DRAFT;
}