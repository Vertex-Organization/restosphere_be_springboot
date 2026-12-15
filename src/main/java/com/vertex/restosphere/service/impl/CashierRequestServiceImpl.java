package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.ApprovalDecisionRequest;
import com.vertex.restosphere.dto.request.CashierAdjustmentRequestRequest;
import com.vertex.restosphere.dto.request.CashierReasonRequest;
import com.vertex.restosphere.dto.response.CashierRequestResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.ApprovalRequestRepository;
import com.vertex.restosphere.repository.BillRepository;
import com.vertex.restosphere.repository.OrderItemRepository;
import com.vertex.restosphere.repository.PaymentRepository;
import com.vertex.restosphere.repository.TableSessionRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.CashierRequestService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.TableChangeRequestService;
import com.vertex.restosphere.service.WorkspaceCommit;
import com.vertex.restosphere.service.WorkspaceStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CashierRequestServiceImpl implements CashierRequestService {
    private static final Set<ApprovalRequest.Type> TYPES =
            Set.of(
                    ApprovalRequest.Type.DISCOUNT,
                    ApprovalRequest.Type.BILL_ADJUSTMENT,
                    ApprovalRequest.Type.PAYMENT_VOID,
                    ApprovalRequest.Type.CANCEL_ITEM,
                    ApprovalRequest.Type.MERGE_TABLE,
                    ApprovalRequest.Type.SPLIT_TABLE);
    private static final Set<OrderItem.Status> REMOVED = OrderItem.NOT_BILLABLE;

    private record Ref(UUID billId, UUID paymentId, UUID itemId) {}

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceStore store;
    private final BillingWorkflow billing;
    private final WorkspaceCommit writes;
    private final ApprovalRequestRepository requests;
    private final BillRepository bills;
    private final PaymentRepository payments;
    private final OrderItemRepository orderItems;
    private final TableSessionRepository tableSessions;
    private final TableChangeRequestService tableChanges;

    @Transactional(readOnly = true)
    @Override
    public List<CashierRequestResponse> list(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        return toResponses(requests.findByTypeInOrderByCreatedAtAsc(TYPES));
    }

    @Transactional
    @Override
    public CashierRequestResponse requestAdjustment(
            UUID actorId, UUID billId, CashierAdjustmentRequestRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        Bill bill = store.get(Bill.class, billId.toString());
        billing.editable(bill);
        String itemId = req.itemId() == null ? "" : req.itemId().trim();
        if (itemId.isEmpty() || itemId.length() > 100) {
            throw Values.invalid("itemId is required (max 100)");
        }
        OrderItem item = store.get(OrderItem.class, itemId);
        if (!item.getOrder().getSession().getBill().getId().equals(bill.getId())
                || REMOVED.contains(item.getStatus())) {
            throw Values.invalid("Invalid bill line");
        }
        ApprovalRequest r =
                billing.request(
                        ApprovalRequest.Type.BILL_ADJUSTMENT,
                        "ORDER_ITEM",
                        item.getId(),
                        Values.whole(item.getUnitPrice().multiply(item.getQuantity())),
                        reason(req.reason()),
                        user);
        writes.commit(user, "request-adjustment");
        store.flush();
        return CashierRequestResponse.from(r, bill.getId(), null, item.getId());
    }

    @Transactional
    @Override
    public CashierRequestResponse requestVoid(
            UUID actorId, UUID paymentId, CashierReasonRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        Payment payment = store.get(Payment.class, paymentId.toString());
        if (payment.getStatus() != Payment.Status.COMPLETED
                || payment.getBill() == null
                || payment.getReservation() != null) {
            throw ApiException.conflict("Only successful bill payments may be voided");
        }
        if (payment.getMethod() != Payment.Method.CASH) {
            throw ApiException.conflict(
                    "Chỉ hủy được giao dịch tiền mặt. Giao dịch payOS tiền đã vào tài khoản.");
        }
        if (payment.getCashierShift() == null || payment.getCashierShift().getClosedAt() != null) {
            throw ApiException.conflict("Ca của giao dịch này đã đóng, không hủy được nữa.");
        }
        ApprovalRequest r =
                billing.request(
                        ApprovalRequest.Type.PAYMENT_VOID,
                        "PAYMENT",
                        payment.getId(),
                        payment.getAmount(),
                        reason(req.reason()),
                        user);
        writes.commit(user, "request-void");
        store.flush();
        return CashierRequestResponse.from(r, payment.getBill().getId(), payment.getId(), null);
    }

    /** Cashier decides a waiter's merge/split or dish cancellation. */
    @Transactional
    @Override
    public CashierRequestResponse decide(UUID actorId, UUID requestId, ApprovalDecisionRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        ApprovalRequest r = store.get(ApprovalRequest.class, requestId.toString());
        if (PendingTableChanges.TYPES.contains(r.getType())) {
            tableChanges.decide(actorId, requestId, req);
            return toResponses(List.of(r)).getFirst();
        }
        if (r.getType() != ApprovalRequest.Type.CANCEL_ITEM) {
            throw ApiException.notFound("Request");
        }
        boolean approve = Boolean.TRUE.equals(req.approve());
        String note = req.reason() == null ? "" : req.reason().strip();
        if (note.length() > 200 || (!approve && note.length() < 5)) {
            throw ApiException.badRequest("reason", "Lý do phải từ 5 đến 200 ký tự.");
        }
        billing.decide(requestId, approve, note.isEmpty() ? null : note, user);
        writes.commit(user, approve ? "approve-cancel-item" : "reject-cancel-item");
        store.flush();
        return toResponses(List.of(r)).getFirst();
    }

    @Transactional
    @Override
    public CashierRequestResponse withdraw(UUID actorId, UUID requestId) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        ApprovalRequest r = store.get(ApprovalRequest.class, requestId.toString());
        if (!r.getRequestedBy().getId().equals(user.getId())
                || r.getStatus() != ApprovalRequest.Status.PENDING) {
            throw ApiException.conflict("Request cannot be withdrawn");
        }
        r.setStatus(ApprovalRequest.Status.WITHDRAWN);
        writes.commit(user, "withdraw-request");
        store.flush();
        return toResponses(List.of(r)).getFirst();
    }

    private static String reason(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || value.length() > 1000) {
            throw Values.invalid("reason is required (max 1000)");
        }
        return value;
    }

    private List<CashierRequestResponse> toResponses(List<ApprovalRequest> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        List<UUID> paymentIds = new ArrayList<>();
        List<UUID> itemIds = new ArrayList<>();
        List<UUID> sessionIds = new ArrayList<>();
        for (ApprovalRequest r : found) {
            if ("PAYMENT".equals(r.getTargetType())) {
                paymentIds.add(r.getTargetId());
            } else if ("ORDER_ITEM".equals(r.getTargetType())) {
                itemIds.add(r.getTargetId());
            } else if ("TABLE_SESSION".equals(r.getTargetType())) {
                sessionIds.add(r.getTargetId());
            }
        }
        Map<UUID, UUID> billByPayment = new HashMap<>();
        if (!paymentIds.isEmpty()) {
            payments.findAllById(paymentIds)
                    .forEach(p -> billByPayment.put(p.getId(), p.getBill().getId()));
        }
        Map<UUID, UUID> billByItem = new HashMap<>();
        if (!itemIds.isEmpty()) {
            orderItems
                    .findWithOrderByIdIn(itemIds)
                    .forEach(
                            i ->
                                    billByItem.put(
                                            i.getId(),
                                            i.getOrder().getSession().getBill().getId()));
        }
        Map<UUID, UUID> billBySession = new HashMap<>();
        if (!sessionIds.isEmpty()) {
            tableSessions
                    .findAllById(sessionIds)
                    .forEach(s -> billBySession.put(s.getId(), s.getBill().getId()));
        }
        return found.stream()
                .map(
                        r -> {
                            Ref ref =
                                    switch (r.getTargetType()) {
                                        case "BILL" -> new Ref(r.getTargetId(), null, null);
                                        case "TABLE_SESSION" ->
                                                new Ref(
                                                        billBySession.get(r.getTargetId()),
                                                        null,
                                                        null);
                                        case "PAYMENT" ->
                                                new Ref(
                                                        billByPayment.get(r.getTargetId()),
                                                        r.getTargetId(),
                                                        null);
                                        default ->
                                                new Ref(
                                                        billByItem.get(r.getTargetId()),
                                                        null,
                                                        r.getTargetId());
                                    };
                            return CashierRequestResponse.from(
                                    r, ref.billId(), ref.paymentId(), ref.itemId());
                        })
                .toList();
    }
}
