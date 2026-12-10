package com.vertex.restosphere.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Đổi bàn đại diện của hóa đơn ghép: một bàn đang thuộc nhóm. */
public record RepresentativeTableRequest(@NotNull UUID tableId) {}
