package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.ClosedDayRequest;
import com.vertex.restosphere.dto.response.ClosedDayResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Days the restaurant takes no bookings on, separate from the online-booking switch. */
public interface ClosedDayService {

    List<ClosedDayResponse> list(UUID actorId);

    ClosedDayResponse create(UUID actorId, ClosedDayRequest req);

    void delete(UUID actorId, UUID id);

    /** Closed days that end today or later, for booking forms. */
    List<ClosedDayResponse> upcoming(LocalDate today);

    Optional<ClosedDayResponse> covering(LocalDate day);
}
