package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.DiscountCodeCreateRequest;
import com.vertex.restosphere.dto.request.DiscountCodeUpdateRequest;
import com.vertex.restosphere.dto.response.DiscountCodeResponse;
import java.util.List;
import java.util.UUID;

public interface ManagerDiscountCodeService {

    List<DiscountCodeResponse> list(UUID actorId);

    DiscountCodeResponse create(UUID actorId, DiscountCodeCreateRequest req);

    DiscountCodeResponse update(UUID actorId, UUID id, DiscountCodeUpdateRequest req);

    DiscountCodeResponse setActive(UUID actorId, UUID id, boolean active);

    void delete(UUID actorId, UUID id);
}
