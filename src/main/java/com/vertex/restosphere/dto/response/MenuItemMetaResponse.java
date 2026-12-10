package com.vertex.restosphere.dto.response;

import com.vertex.restosphere.entity.MenuItemMeta;
import java.util.UUID;

public record MenuItemMetaResponse(UUID menuItemId, boolean featured, boolean hidden) {

    public static MenuItemMetaResponse from(MenuItemMeta m) {
        return new MenuItemMetaResponse(m.getMenuItemId(), m.isFeatured(), m.isHidden());
    }
}