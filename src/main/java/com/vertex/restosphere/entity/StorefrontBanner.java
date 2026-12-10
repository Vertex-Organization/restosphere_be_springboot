package com.vertex.restosphere.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A promotional image on the public home page, shown in {@code sortOrder}. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "storefront_banners")
public class StorefrontBanner extends BaseEntity {

    @Column(nullable = false, length = 80)
    private String title;

    @Column(nullable = false, length = 500)
    private String description = "";

    @Column(nullable = false, length = 500)
    private String imageUrl;

    @Column(nullable = false, length = 500)
    private String link;

    @Column(nullable = false)
    private boolean visible = true;

    @Column(nullable = false)
    private int sortOrder;
}