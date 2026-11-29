package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.TableChangeDecisionRequest;
import com.vertex.restosphere.dto.request.TableChangeRequest;
import com.vertex.restosphere.dto.response.TableChangeResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import java.util.List;
import java.util.UUID;

public interface TableChangeRequestService {
    TableChangeResponse create(UUID actorId, TableChangeRequest request);

    List<TableChangeResponse> list(UUID actorId, ApprovalRequest.Status status);

    TableChangeResponse decide(UUID actorId, UUID requestId, TableChangeDecisionRequest request);

    TableChangeResponse withdraw(UUID actorId, UUID requestId);
}
