package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import java.time.Instant;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TableChangeRequestState {
    private final ApprovalRequestRepository requests;

    public void requireNoPending(Collection<UUID> sessionIds) {
        if (!requests.findPendingInvolving(sessionIds).isEmpty()) {
            throw ApiException.conflict("Bàn này đang có yêu cầu gộp/tách chờ duyệt.");
        }
    }

    public void withdrawRelated(Collection<UUID> sessionIds) {
        for (var request : requests.findPendingInvolving(sessionIds)) {
            request.setStatus(ApprovalRequest.Status.WITHDRAWN);
            request.setDecidedAt(Instant.now());
            request.setDecisionNote("Phiên bàn đã thay đổi hoặc đóng.");
        }
    }
}
