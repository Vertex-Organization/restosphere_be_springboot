package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.ReservationRulesRequest;
import com.vertex.restosphere.dto.response.ReservationRulesResponse;
import java.util.UUID;

public interface ReservationRuleService {
    ReservationRulesResponse get(UUID actorId);

    ReservationRulesResponse update(UUID actorId, ReservationRulesRequest request);
}
