package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.response.TableChangeViewResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import java.util.List;
import java.util.UUID;

public interface TableChangeViewService {

    List<TableChangeViewResponse> list(UUID actorId, ApprovalRequest.Status status);
}
