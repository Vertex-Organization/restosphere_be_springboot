package com.vertex.restosphere.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.service.impl.PendingTableChanges;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record TableChangeRequestResponse(
        UUID id,
        String code,
        ApprovalRequest.Type type,
        ApprovalRequest.Status status,
        UUID sessionId,
        UUID otherSessionId,
        UUID targetTableId,
        Integer guestCount,
        List<SplitItemRequest> items,
        String reason,
        UUID requestedBy,
        Instant requestedAt,
        UUID decidedBy,
        Instant decidedAt,
        String decisionNote,
        boolean executed,
        UUID billId,
        String billCode) {

    /** No approval was needed, so the change was carried out at once and no request exists. */
    public static TableChangeRequestResponse done(
            ApprovalRequest.Type type,
            UUID sessionId,
            UUID otherSessionId,
            UUID targetTableId,
            Integer guestCount,
            List<SplitItemRequest> items,
            SessionChangeResponse change) {
        return new TableChangeRequestResponse(
                null,
                null,
                type,
                null,
                sessionId,
                otherSessionId,
                targetTableId,
                guestCount,
                items,
                null,
                null,
                null,
                null,
                null,
                null,
                true,
                change.billId(),
                change.billCode());
    }

    public static TableChangeRequestResponse from(ApprovalRequest r) {
        UUID other = null;
        UUID table = null;
        Integer guests = null;
        List<SplitItemRequest> items = null;
        if (r.getType() == ApprovalRequest.Type.MERGE_TABLE) {
            other = PendingTableChanges.merge(r).otherSessionId();
        } else {
            var split = PendingTableChanges.split(r);
            table = split.targetTableId();
            guests = split.guestCount();
            items = split.items();
        }
        return new TableChangeRequestResponse(
                r.getId(),
                Values.code("R", r),
                r.getType(),
                r.getStatus(),
                r.getTargetId(),
                other,
                table,
                guests,
                items,
                r.getReason(),
                r.getRequestedBy().getId(),
                r.getCreatedAt(),
                r.getDecidedBy() == null ? null : r.getDecidedBy().getId(),
                r.getDecidedAt(),
                r.getDecisionNote(),
                false,
                null,
                null);
    }
}
