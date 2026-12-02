package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.response.SessionChangeResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import java.util.List;
import java.util.UUID;

/**
 * Ghép và tách phiên bàn. Phục vụ gửi yêu cầu; Thu ngân hoặc Quản lý duyệt thì mới thực hiện. Mỗi
 * bàn một phiên; ghép chỉ là chuyện thanh toán chung một hóa đơn.
 */
public interface TableSessionService {

    /** Phục vụ yêu cầu gộp hóa đơn của phiên nguồn vào phiên đích. */
    SessionChangeResponse merge(UUID actorId, UUID targetSessionId, UUID sourceSessionId);

    /** Phục vụ yêu cầu chuyển khách và món sang một bàn trống khác, có hóa đơn riêng. */
    SessionChangeResponse split(
            UUID actorId, UUID sessionId, UUID targetTableId, List<UUID> itemIds, int guestCount);

    /** Thu ngân/Quản lý duyệt (kiểm tra lại điều kiện rồi thực hiện) hoặc từ chối có lý do. */
    SessionChangeResponse decide(UUID actorId, UUID requestId, boolean approve, String reason);

    boolean isTableChange(ApprovalRequest request);
}
