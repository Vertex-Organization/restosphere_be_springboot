package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record TableChangeDecisionRequest(
        @NotNull Boolean approve,
        @Size(max = 500, message = "Lý do không được quá 500 ký tự.") String reason) {}
