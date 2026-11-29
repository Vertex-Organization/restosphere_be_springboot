package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.ApprovalRequest;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, UUID> {
    @EntityGraph(attributePaths = {"requestedBy", "decidedBy"})
    @Query(
            "select r from ApprovalRequest r where r.type in :types and (:status is null or r.status = :status) and (:creator is null or r.requestedBy.id = :creator) order by r.createdAt desc, r.id desc")
    List<ApprovalRequest> findTableChanges(
            Collection<ApprovalRequest.Type> types, ApprovalRequest.Status status, UUID creator);

    @Query(
            value =
                    "select * from approval_requests where status = 'PENDING' and type in ('TABLE_MERGE', 'TABLE_SPLIT') and (target_id in (:sessionIds) or cast(cast(payload as jsonb)->>'sourceSessionId' as uuid) in (:sessionIds))",
            nativeQuery = true)
    List<ApprovalRequest> findPendingInvolving(Collection<UUID> sessionIds);
}
