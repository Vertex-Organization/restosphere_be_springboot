package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.MenuItemMeta;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MenuItemMetaRepository extends JpaRepository<MenuItemMeta, UUID> {}