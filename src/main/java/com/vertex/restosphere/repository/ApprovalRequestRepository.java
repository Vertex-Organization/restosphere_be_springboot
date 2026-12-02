package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.ApprovalRequest;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, UUID> {

    /** A merge/split request still waiting for approval that involves one of these sessions. */
    @org.springframework.data.jpa.repository.Query(
            "select count(r) > 0 from ApprovalRequest r left join r.sourceSession s"
                    + " left join r.targetSession t where r.status ="
                    + " com.vertex.restosphere.entity.ApprovalRequest.Status.PENDING"
                    + " and (s.id in :sessionIds or t.id in :sessionIds)")
    boolean hasPendingTableChange(java.util.Collection<UUID> sessionIds);

    boolean existsByTargetTableIdAndStatus(UUID tableId, ApprovalRequest.Status status);

    boolean existsByTypeAndTargetIdAndStatus(
            ApprovalRequest.Type type, UUID targetId, ApprovalRequest.Status status);

    @org.springframework.data.jpa.repository.EntityGraph(
            attributePaths = {"requestedBy", "decidedBy"})
    java.util.List<ApprovalRequest> findByTypeOrderByCreatedAtAsc(ApprovalRequest.Type type);

    java.util.List<ApprovalRequest> findByTypeInOrderByCreatedAtAsc(
            java.util.Collection<ApprovalRequest.Type> types);
}
