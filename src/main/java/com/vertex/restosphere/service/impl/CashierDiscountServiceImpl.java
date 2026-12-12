package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.response.CashierBillResponse;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.CashierBillService;
import com.vertex.restosphere.service.CashierDiscountService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.WorkspaceCommit;
import com.vertex.restosphere.service.WorkspaceStore;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CashierDiscountServiceImpl implements CashierDiscountService {
    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceStore store;
    private final BillingWorkflow billing;
    private final WorkspaceCommit writes;
    private final CashierBillService billViews;

    @Transactional
    @Override
    public CashierBillResponse remove(UUID actorId, UUID billId, long billVersion) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        Bill bill = prepare(billId, billVersion);
        bill.setDiscountValue(null);
        bill.setDiscountMode(null);
        bill.setApprovalRequest(null);
        bill.setDiscountCode(null);
        bill.setDiscountCustomer(null);
        billing.recalculate(bill);
        writes.commit(user, "remove-discount");
        store.flush();
        return billViews.view(billId);
    }

    private Bill prepare(UUID billId, long billVersion) {
        Bill bill = store.get(Bill.class, billId.toString());
        billing.requireVersion(bill, billVersion);
        billing.recalculate(bill);
        billing.editable(bill);
        return bill;
    }
}
