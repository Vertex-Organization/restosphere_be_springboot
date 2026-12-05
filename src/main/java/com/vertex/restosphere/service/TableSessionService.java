package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.response.SessionChangeResponse;
import java.util.List;
import java.util.UUID;

public interface TableSessionService {

    SessionChangeResponse merge(UUID actorId, UUID targetSessionId, UUID sourceSessionId);

    SessionChangeResponse split(
            UUID actorId,
            UUID sessionId,
            UUID targetTableId,
            List<SplitItemRequest> items,
            int guestCount);

    SessionChangeResponse move(UUID actorId, UUID sessionId, UUID targetTableId);
}
