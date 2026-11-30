package com.vertex.restosphere.dto.response;

import java.util.UUID;

/** Kết quả ghép/tách: {@code requestId} là yêu cầu chờ duyệt (khi Phục vụ gửi yêu cầu). */
public record SessionChangeResponse(UUID sessionId, UUID billId, String billCode, UUID requestId) {}
