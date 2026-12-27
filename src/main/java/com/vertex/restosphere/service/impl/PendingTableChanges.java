package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.dto.request.SplitItemRequest;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Notification;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.repository.NotificationRepository;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class PendingTableChanges {
    public static final Set<ApprovalRequest.Type> TYPES =
            EnumSet.of(ApprovalRequest.Type.MERGE_TABLE, ApprovalRequest.Type.SPLIT_TABLE);

    public record MergePayload(UUID otherSessionId, UUID representativeTableId) {}

    public record SplitPayload(UUID targetTableId, int guestCount, List<SplitItemRequest> items) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static final String PAID_NOTE = "Hóa đơn đã thanh toán, yêu cầu không còn hiệu lực.";

    private final ApprovalRequestRepository approvals;
    private final NotificationRepository notifications;

    public static String write(Object payload) {
        return JSON.writeValueAsString(payload);
    }

    public static MergePayload merge(ApprovalRequest r) {
        return JSON.readValue(r.getPayload(), MergePayload.class);
    }

    public static SplitPayload split(ApprovalRequest r) {
        return JSON.readValue(r.getPayload(), SplitPayload.class);
    }

    public static Set<UUID> sessionsOf(ApprovalRequest r) {
        Set<UUID> ids = new HashSet<>();
        ids.add(r.getTargetId());
        if (r.getType() == ApprovalRequest.Type.MERGE_TABLE) {
            ids.add(merge(r).otherSessionId());
        }
        return ids;
    }

    public boolean involves(Set<UUID> sessionIds) {
        return approvals.findByTypeInAndStatus(TYPES, ApprovalRequest.Status.PENDING).stream()
                .anyMatch(r -> sessionsOf(r).stream().anyMatch(sessionIds::contains));
    }

    public void requireNone(UUID... sessionIds) {
        if (involves(new HashSet<>(Arrays.asList(sessionIds)))) {
            throw ApiException.conflict("Bàn đang có yêu cầu ghép/tách chờ duyệt.");
        }
    }

    /** Closes every pending merge/split that touches these sessions, e.g. once their bill is paid. */
    public void expireFor(Set<UUID> sessionIds, String note) {
        approvals.findByTypeInAndStatus(TYPES, ApprovalRequest.Status.PENDING).stream()
                .filter(r -> sessionsOf(r).stream().anyMatch(sessionIds::contains))
                .forEach(r -> expire(r, note));
    }

    /** Ends a request nobody can act on any more; the system decides it, not a person. */
    public void expire(ApprovalRequest r, String note) {
        r.setStatus(ApprovalRequest.Status.REJECTED);
        r.setDecidedAt(Instant.now());
        r.setDecisionNote(note);
        String what = r.getType() == ApprovalRequest.Type.MERGE_TABLE ? "ghép bàn" : "tách bàn";
        var n = new Notification();
        n.setRecipient(r.getRequestedBy());
        n.setKind("TABLE_CHANGE_DECIDED");
        n.setTitle("Yêu cầu " + what + " đã hết hiệu lực");
        n.setBody(note);
        n.setPath(r.getId().toString());
        notifications.save(n);
    }
}
