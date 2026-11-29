package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.ClosedDayRequest;
import com.vertex.restosphere.dto.response.ClosedDayResponse;
import java.util.List;
import java.util.UUID;

public interface ClosedDayService {
    List<ClosedDayResponse> list(UUID actorId);

    ClosedDayResponse create(UUID actorId, ClosedDayRequest request);

    void delete(UUID actorId, UUID id);
}
