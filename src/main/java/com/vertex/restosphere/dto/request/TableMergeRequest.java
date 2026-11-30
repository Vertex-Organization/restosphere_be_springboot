package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record TableMergeRequest(
        @NotNull UUID otherSessionId,
        @Size(max = 1000, message = "Lý do tối đa 1000 ký tự.") String reason) {}
