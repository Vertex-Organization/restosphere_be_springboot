package com.vertex.restosphere.repository;

import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.TableSession;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApprovalQueryRepository extends JpaRepository<ApprovalRequest, UUID> {

    @Query("select s from TableSession s join fetch s.bill where s.id in :sessionIds")
    List<TableSession> findSessionsWithBillByIdIn(Collection<UUID> sessionIds);
}
