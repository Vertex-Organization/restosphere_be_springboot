package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.ApprovalDecisionRequest;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.dto.request.TableSplitRequest;
import com.vertex.restosphere.dto.response.TableChangeRequestResponse;
import java.util.UUID;

public interface TableChangeRequestService {

    TableChangeRequestResponse requestMerge(UUID actorId, UUID sessionId, TableMergeRequest req);

    TableChangeRequestResponse requestSplit(UUID actorId, UUID sessionId, TableSplitRequest req);

    TableChangeRequestResponse withdraw(UUID actorId, UUID sessionId, UUID requestId);

    TableChangeRequestResponse decide(UUID actorId, UUID requestId, ApprovalDecisionRequest req);
}
