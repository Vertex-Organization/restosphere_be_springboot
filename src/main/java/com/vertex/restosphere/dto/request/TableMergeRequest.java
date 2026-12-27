package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * {@code representativeTableId} is optional: one of the tables of the merged group. Left out, the
 * table that already has dishes is used, or else the first table.
 */
public record TableMergeRequest(
        @NotNull UUID otherSessionId,
        @Size(max = 1000, message = "Lý do tối đa 1000 ký tự.") String reason,
        UUID representativeTableId) {

    public TableMergeRequest(UUID otherSessionId, String reason) {
        this(otherSessionId, reason, null);
    }
}
