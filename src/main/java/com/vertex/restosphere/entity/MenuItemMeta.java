package com.vertex.restosphere.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UpdateTimestamp;

/** Storefront flags of one dish: highlighted on the menu, or a draft kept off the storefront. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "menu_item_meta")
public class MenuItemMeta {

    @Id
    @Column(name = "menu_item_id")
    private UUID menuItemId;

    @Column(nullable = false)
    private boolean featured;

    @Column(nullable = false)
    private boolean hidden;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}