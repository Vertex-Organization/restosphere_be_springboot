package com.vertex.restosphere.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record TableChangeRequest(
        @NotNull Type type,
        @NotNull UUID sessionId,
        UUID sourceSessionId,
        UUID targetTableId,
        List<@NotNull @Valid SplitItemRequest> items,
        Integer guestCount,
        @Size(max = 500, message = "Lý do không được quá 500 ký tự.") String reason) {
    public enum Type {
        MERGE,
        SPLIT
    }
}
