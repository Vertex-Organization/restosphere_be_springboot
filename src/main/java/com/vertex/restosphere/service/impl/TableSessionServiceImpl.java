package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.id;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.dto.response.SessionChangeResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Notification;
import com.vertex.restosphere.entity.Order;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.repository.NotificationRepository;
import com.vertex.restosphere.repository.OrderItemRepository;
import com.vertex.restosphere.repository.OrderRepository;
import com.vertex.restosphere.repository.PaymentRepository;
import com.vertex.restosphere.repository.RestaurantTableRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.TableSessionService;
import com.vertex.restosphere.service.WorkspaceCommit;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class TableSessionServiceImpl implements TableSessionService {

    private static final Role[] DECIDERS = {Role.CASHIER, Role.MANAGER, Role.ADMIN};

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final BillingWorkflow billing;
    private final ServiceWorkflow events;
    private final WorkspaceCommit writes;
    private final TableSessionRepository sessions;
    private final RestaurantTableRepository tables;
    private final OrderRepository orders;
    private final OrderItemRepository orderItems;
    private final PaymentRepository payments;
    private final ApprovalRequestRepository approvals;
    private final NotificationRepository notifications;

    @Override
    public SessionChangeResponse merge(UUID actorId, UUID targetSessionId, UUID sourceSessionId) {
        Employee waiter = currentUser.require(actorId, Role.WAITER);
        restaurantLock.acquire();
        TableSession target = find(targetSessionId);
        TableSession source = find(sourceSessionId);
        checkMerge(waiter, target, source);
        requireNoPending(sessionIds(target.getBill(), source.getBill()));

        ApprovalRequest request =
                billing.request(
                        ApprovalRequest.Type.MERGE_TABLE,
                        "BILL",
                        target.getBill().getId(),
                        null,
                        "Ghép bàn "
                                + source.getTable().getCode()
                                + " vào bàn "
                                + target.getTable().getCode(),
                        waiter);
        request.setSourceSession(source);
        request.setTargetSession(target);
        return pending(waiter, request, target);
    }

    @Override
    public SessionChangeResponse split(
            UUID actorId, UUID sessionId, UUID targetTableId, List<UUID> itemIds, int guestCount) {
        Employee waiter = currentUser.require(actorId, Role.WAITER);
        restaurantLock.acquire();
        TableSession from = find(sessionId);
        RestaurantTable table = requireFreeTable(from, targetTableId);
        List<OrderItem> moved = checkSplit(waiter, from, itemIds, guestCount);
        requireNoPending(sessionIds(from.getBill()));
        if (approvals.existsByTargetTableIdAndStatus(
                table.getId(), ApprovalRequest.Status.PENDING)) {
            throw ApiException.conflict(
                    "Bàn " + table.getCode() + " đang chờ duyệt tách bàn khác.");
        }

        ApprovalRequest request =
                billing.request(
                        ApprovalRequest.Type.SPLIT_TABLE,
                        "BILL",
                        from.getBill().getId(),
                        null,
                        "Tách "
                                + guestCount
                                + " khách từ bàn "
                                + from.getTable().getCode()
                                + " sang bàn "
                                + table.getCode(),
                        waiter);
        request.setSourceSession(from);
        request.setTargetTable(table);
        request.setGuestCount(guestCount);
        request.getSelectedItems().addAll(moved);
        return pending(waiter, request, from);
    }

    @Override
    public SessionChangeResponse decide(
            UUID actorId, UUID requestId, boolean approve, String reason) {
        Employee decider = currentUser.require(actorId, DECIDERS);
        restaurantLock.acquire();
        ApprovalRequest r =
                approvals
                        .findById(requestId)
                        .filter(this::isTableChange)
                        .orElseThrow(() -> ApiException.notFound("Approval request"));
        if (r.getStatus() != ApprovalRequest.Status.PENDING) {
            throw ApiException.conflict("Yêu cầu đã được xử lý.");
        }
        String note = reason == null ? "" : reason.strip();
        if (!approve && note.isEmpty()) {
            throw ApiException.badRequest("reason", "Từ chối phải nhập lý do.");
        }

        SessionChangeResponse result =
                approve ? apply(r) : new SessionChangeResponse(null, null, null, r.getId());
        r.setStatus(approve ? ApprovalRequest.Status.APPROVED : ApprovalRequest.Status.REJECTED);
        r.setDecidedBy(decider);
        r.setDecidedAt(Instant.now());
        r.setDecisionNote(note);
        notifyRequester(r, approve);
        writes.commit(decider, approve ? "approve-table-change" : "reject-table-change");
        return result;
    }

    @Override
    public boolean isTableChange(ApprovalRequest r) {
        return r.getType() == ApprovalRequest.Type.MERGE_TABLE
                || r.getType() == ApprovalRequest.Type.SPLIT_TABLE;
    }

    // Approval re-checks every rule against the current state before changing anything.
    private SessionChangeResponse apply(ApprovalRequest r) {
        Employee waiter = r.getRequestedBy();
        if (r.getType() == ApprovalRequest.Type.MERGE_TABLE) {
            TableSession target = find(r.getTargetSession().getId());
            TableSession source = find(r.getSourceSession().getId());
            checkMerge(waiter, target, source);
            return doMerge(target, source);
        }
        TableSession from = find(r.getSourceSession().getId());
        RestaurantTable table = requireFreeTable(from, r.getTargetTable().getId());
        List<UUID> itemIds = r.getSelectedItems().stream().map(OrderItem::getId).toList();
        List<OrderItem> moved = checkSplit(waiter, from, itemIds, r.getGuestCount());
        return doSplit(from, table, moved, r.getGuestCount());
    }

    private SessionChangeResponse doMerge(TableSession target, TableSession source) {
        Bill keep = target.getBill();
        Bill voided = source.getBill();
        // Q&A 46: a paid deposit follows the merged bill.
        payments.findByBillIdInOrderByCreatedAtAsc(List.of(voided.getId())).stream()
                .filter(p -> p.getReservation() != null)
                .forEach(p -> p.setBill(keep));
        List<TableSession> moving = List.copyOf(voided.getSessions());
        moving.forEach(s -> s.setBill(keep));
        keep.getSessions().addAll(moving);
        voided.getSessions().clear();
        voided.setStatus(Bill.Status.VOIDED);
        billing.recalculate(keep);
        return new SessionChangeResponse(target.getId(), keep.getId(), keep.getCode(), null);
    }

    // Q&A 46: the deposit stays on the original bill; the new table starts a clean bill.
    private SessionChangeResponse doSplit(
            TableSession from, RestaurantTable table, List<OrderItem> moved, int guestCount) {
        Bill old = from.getBill();
        Bill bill = billing.open();
        TableSession session = new TableSession();
        session.setBill(bill);
        bill.getSessions().add(session);
        session.setTable(table);
        session.setWaiter(from.getWaiter());
        session.setAcceptedAt(Instant.now());
        session.setGuestCount(guestCount);
        from.setGuestCount(from.getGuestCount() - guestCount);
        session.setStartedAt(Instant.now());
        sessions.save(session);

        Order order = new Order();
        order.setSession(session);
        order.setWaiter(from.getWaiter());
        order.setStatus(Order.Status.SUBMITTED);
        order.setRoundNumber(1);
        order.setSubmittedAt(Instant.now());
        orders.save(order);
        moved.forEach(i -> i.setOrder(order));

        table.setStatus(TableStatus.OCCUPIED);
        billing.recalculate(old);
        billing.recalculate(bill);
        return new SessionChangeResponse(session.getId(), bill.getId(), bill.getCode(), null);
    }

    private void checkMerge(Employee waiter, TableSession target, TableSession source) {
        if (target.getId().equals(source.getId())) {
            throw ApiException.badRequest("Hãy chọn một bàn khác để ghép.");
        }
        Bill keep = target.getBill();
        Bill voided = source.getBill();
        if (keep.getId().equals(voided.getId())) {
            throw ApiException.conflict("Hai bàn này đã dùng chung một hóa đơn.");
        }
        requireMergeable(keep);
        requireMergeable(voided);
        keep.getSessions().forEach(s -> requireOwnOpenSession(waiter, s));
        voided.getSessions().forEach(s -> requireOwnOpenSession(waiter, s));
    }

    private List<OrderItem> checkSplit(
            Employee waiter, TableSession from, List<UUID> itemIds, int guestCount) {
        requireOwnOpenSession(waiter, from);
        requireMergeable(from.getBill());
        List<OrderItem> moved = movableItems(from, itemIds);
        if (guestCount < 1 || guestCount >= from.getGuestCount()) {
            throw ApiException.badRequest(
                    "guestCount",
                    "Số khách chuyển sang bàn mới phải từ 1 và nhỏ hơn số khách hiện tại của bàn ("
                            + from.getGuestCount()
                            + ").");
        }
        return moved;
    }

    private RestaurantTable requireFreeTable(TableSession from, UUID targetTableId) {
        var table =
                tables.findById(targetTableId).orElseThrow(() -> ApiException.notFound("Table"));
        if (table.getId().equals(from.getTable().getId())) {
            throw ApiException.badRequest("Hãy chọn một bàn trống khác để tách.");
        }
        if (table.getStatus() != TableStatus.AVAILABLE
                || sessions.existsByTableIdAndStatusNot(
                        table.getId(), TableSession.Status.CLOSED)) {
            throw ApiException.conflict("Bàn " + table.getCode() + " không còn trống.");
        }
        return table;
    }

    private SessionChangeResponse pending(
            Employee waiter, ApprovalRequest request, TableSession session) {
        events.notify(
                Role.CASHIER,
                "APPROVAL",
                "Có yêu cầu ghép/tách bàn mới",
                request.getReason(),
                id(request));
        writes.commit(waiter, "request-" + request.getType().name().toLowerCase());
        Bill bill = session.getBill();
        return new SessionChangeResponse(
                session.getId(), bill.getId(), bill.getCode(), request.getId());
    }

    // Q&A 73: only the requesting waiter receives the decision.
    private void notifyRequester(ApprovalRequest r, boolean approved) {
        String action = r.getType() == ApprovalRequest.Type.MERGE_TABLE ? "ghép" : "tách";
        var n = new Notification();
        n.setRecipient(r.getRequestedBy());
        n.setKind("REQUEST_DECIDED");
        n.setTitle((approved ? "Đã duyệt " : "Từ chối ") + action + " bàn");
        n.setBody(r.getDecisionNote().isEmpty() ? r.getReason() : r.getDecisionNote());
        n.setPath(id(r.getSourceSession()));
        notifications.save(n);
    }

    // Q&A 43: one pending merge/split per table.
    private void requireNoPending(List<UUID> sessionIds) {
        if (approvals.hasPendingTableChange(sessionIds)) {
            throw ApiException.conflict("Bàn đang có yêu cầu ghép/tách chờ duyệt.");
        }
    }

    private static List<UUID> sessionIds(Bill... bills) {
        var ids = new ArrayList<UUID>();
        for (Bill b : bills) b.getSessions().forEach(s -> ids.add(s.getId()));
        return ids;
    }

    private void requireOwnOpenSession(Employee waiter, TableSession session) {
        if (session.getWaiter() == null || !session.getWaiter().getId().equals(waiter.getId())) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN, "Bạn chỉ được ghép hoặc tách bàn do mình phụ trách.");
        }
        find(session.getId());
    }

    private TableSession find(UUID id) {
        TableSession s = sessions.findById(id).orElseThrow(() -> ApiException.notFound("Session"));
        if (s.getStatus() != TableSession.Status.OPEN || s.getGuestLeftAt() != null) {
            throw ApiException.conflict(
                    "Chỉ ghép hoặc tách được bàn đang phục vụ và chưa yêu cầu thanh toán.");
        }
        return s;
    }

    private List<OrderItem> movableItems(TableSession from, List<UUID> itemIds) {
        var unique = new HashSet<>(itemIds);
        if (unique.isEmpty()) {
            throw ApiException.badRequest("itemIds", "Hãy chọn món chuyển sang bàn mới.");
        }
        var owned = orderItems.findByOrderSessionId(from.getId());
        var chosen = owned.stream().filter(i -> unique.contains(i.getId())).toList();
        if (chosen.size() != unique.size()) {
            throw ApiException.badRequest("itemIds", "Có món không thuộc bàn đang tách.");
        }
        if (chosen.stream().anyMatch(i -> OrderItem.NOT_BILLABLE.contains(i.getStatus()))) {
            throw ApiException.badRequest(
                    "itemIds", "Chỉ tách được món đã gửi bếp và chưa bị hủy.");
        }
        return chosen;
    }

    // Shared by merge and split: money already collected on a bill cannot be re-shared safely.
    private void requireMergeable(Bill bill) {
        if (bill.getStatus() != Bill.Status.OPEN) {
            throw ApiException.conflict("Hóa đơn " + bill.getCode() + " đã đóng.");
        }
        if (bill.getDiscountValue() != null) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đã áp dụng giảm giá nên không ghép/tách được.");
        }
        if (approvals.existsByTypeAndTargetIdAndStatus(
                ApprovalRequest.Type.DISCOUNT, bill.getId(), ApprovalRequest.Status.PENDING)) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đang có yêu cầu giảm giá chờ duyệt.");
        }
        if (payments.existsByBillIdAndReservationIsNullAndStatus(
                bill.getId(), Payment.Status.COMPLETED)) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đã có thanh toán nên không ghép/tách được.");
        }
        if (payments.existsByBillIdAndStatus(bill.getId(), Payment.Status.PENDING)) {
            throw ApiException.conflict(
                    "Hóa đơn " + bill.getCode() + " đang có mã QR payOS chờ thanh toán.");
        }
    }
}
