package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.dto.response.SessionChangeResponse;
import java.util.List;
import java.util.UUID;

public interface TableSessionService {

    default SessionChangeResponse merge(UUID actorId, UUID targetSessionId, UUID sourceSessionId) {
        return merge(actorId, targetSessionId, sourceSessionId, null);
    }

    /** {@code representativeTableId} may be null: see {@code TableChanges.merge}. */
    SessionChangeResponse merge(
            UUID actorId, UUID targetSessionId, UUID sourceSessionId, UUID representativeTableId);

    /** Show the merged bill of {@code sessionId} as {@code tableId}, one of its tables. */
    SessionChangeResponse changeRepresentative(UUID actorId, UUID sessionId, UUID tableId);

    SessionChangeResponse split(
            UUID actorId,
            UUID sessionId,
            UUID targetTableId,
            List<SplitItemRequest> items,
            int guestCount);

    SessionChangeResponse move(UUID actorId, UUID sessionId, UUID targetTableId);
}
