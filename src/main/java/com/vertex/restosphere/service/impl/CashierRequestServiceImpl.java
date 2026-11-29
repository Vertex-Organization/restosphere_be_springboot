package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.CashierRemoveItemRequest;
import com.vertex.restosphere.dto.request.CashierReturnPaymentRequest;
import com.vertex.restosphere.dto.response.CashierBillResponse;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.CashierBillService;
import com.vertex.restosphere.service.CashierRequestService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceCommit;
import com.vertex.restosphere.service.WorkspaceStore;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CashierRequestServiceImpl implements CashierRequestService {
    private static final Set<OrderItem.Status> IN_KITCHEN =
            EnumSet.of(
                    OrderItem.Status.SUBMITTED, OrderItem.Status.PREPARING, OrderItem.Status.READY);

    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceStore store;
    private final BillingWorkflow billing;
    private final WorkspaceCommit writes;
    private final CashierBillService billViews;
    private final ServiceWorkflow events;

    @Transactional
    @Override
    public CashierBillResponse removeItem(
            UUID actorId, UUID billId, UUID itemId, CashierRemoveItemRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        Bill bill = store.get(Bill.class, billId.toString());
        billing.requireVersion(bill, req.billVersion());
        billing.editable(bill);
        OrderItem item = store.get(OrderItem.class, itemId.toString());
        if (!item.getOrder().getSession().getBill().getId().equals(bill.getId())
                || OrderItem.NOT_BILLABLE.contains(item.getStatus())) {
            throw ApiException.badRequest("itemId", "Dòng món không hợp lệ.");
        }
        boolean lastLine =
                billing.items(bill).stream()
                        .filter(i -> !OrderItem.NOT_BILLABLE.contains(i.getStatus()))
                        .allMatch(i -> i.getId().equals(item.getId()));
        if (lastLine) {
            throw ApiException.conflict("Hóa đơn phải còn ít nhất một món.");
        }
        String reason = req.reason().trim();
        billing.cancelPayosLinks(bill, "Hóa đơn thay đổi");
        boolean inKitchen = IN_KITCHEN.contains(item.getStatus());
        item.setStatus(OrderItem.Status.VOIDED);
        item.setRejectionReason(reason);
        billing.recalculate(bill);
        if (inKitchen) {
            events.notify(
                    Role.KITCHEN,
                    "ITEM_CANCELLED",
                    "Món đã bị hủy",
                    item.getItemName(),
                    item.getOrder().getId().toString());
        }
        events.audit(
                user,
                "remove-bill-line",
                bill.getId(),
                "BILL",
                "Bỏ món " + item.getItemName() + ": " + reason);
        writes.commit(user, "remove-bill-line");
        store.flush();
        return billViews.view(billId);
    }

    @Transactional
    @Override
    public CashierBillResponse returnPaymentRequest(
            UUID actorId, UUID billId, CashierReturnPaymentRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        Bill bill = store.get(Bill.class, billId.toString());
        billing.requireVersion(bill, req.billVersion());
        billing.recalculate(bill);
        billing.editable(bill);
        reason(req.reason());
        if (!bill.awaitingPayment()) {
            throw ApiException.conflict("Payment was not requested");
        }
        bill.getSessions().forEach(s -> s.setStatus(TableSession.Status.OPEN));
        bill.setRequestedAt(null);
        writes.commit(user, "return-payment-request");
        store.flush();
        return billViews.view(billId);
    }

    private static String reason(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || value.length() > 1000) {
            throw Values.invalid("reason is required (max 1000)");
        }
        return value;
    }
}
