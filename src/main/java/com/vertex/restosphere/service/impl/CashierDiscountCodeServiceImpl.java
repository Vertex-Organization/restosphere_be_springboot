package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.CashierDiscountCodeRequest;
import com.vertex.restosphere.dto.response.CashierBillResponse;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.Customer;
import com.vertex.restosphere.entity.DiscountCode;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.BillRepository;
import com.vertex.restosphere.repository.CustomerRepository;
import com.vertex.restosphere.repository.DiscountCodeRedemptionRepository;
import com.vertex.restosphere.repository.DiscountCodeRepository;
import com.vertex.restosphere.repository.PaymentRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.CashierBillService;
import com.vertex.restosphere.service.CashierDiscountCodeService;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.WorkspaceCommit;
import com.vertex.restosphere.service.WorkspaceStore;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CashierDiscountCodeServiceImpl implements CashierDiscountCodeService {
    private final CurrentUserService currentUser;
    private final RestaurantLock restaurantLock;
    private final WorkspaceStore store;
    private final BillingWorkflow billing;
    private final WorkspaceCommit writes;
    private final CashierBillService billViews;
    private final DiscountCodeRepository codes;
    private final BillRepository bills;
    private final DiscountCodeRedemptionRepository redemptions;
    private final CustomerRepository customers;
    private final PaymentRepository payments;

    @Transactional
    @Override
    public CashierBillResponse apply(UUID actorId, UUID billId, CashierDiscountCodeRequest req) {
        Employee user = currentUser.require(actorId, Role.ADMIN, Role.CASHIER);
        restaurantLock.acquire();
        Bill bill = store.get(Bill.class, billId.toString());
        billing.requireVersion(bill, req.billVersion());
        if (payments.existsByBillIdAndStatus(bill.getId(), Payment.Status.PENDING)) {
            throw ApiException.conflict("Hóa đơn đang có mã QR payOS chờ thanh toán.");
        }
        billing.recalculate(bill);
        billing.editable(bill);
        requireNoDiscount(bill);
        DiscountCode code = find(req.code());
        requireUsable(code, bill);
        Customer member = code.isMemberOnly() ? findMember(code, req.phone()) : null;
        bill.setDiscountMode(code.getMode());
        bill.setDiscountValue(code.getValue());
        bill.setDiscountReason("Mã giảm giá " + code.getCode());
        bill.setDiscountAppliedBy(user);
        bill.setDiscountAppliedAt(Instant.now());
        bill.setDiscountCode(code);
        bill.setDiscountCustomer(member);
        billing.recalculate(bill);
        writes.commit(user, "apply-discount-code");
        store.flush();
        return billViews.view(billId);
    }

    private static void requireNoDiscount(Bill bill) {
        if (bill.getDiscountCode() != null) {
            throw ApiException.conflict(
                    "Hóa đơn đã áp mã giảm giá, hãy gỡ giảm giá trước khi áp mã khác.");
        }
        if (bill.getDiscountValue() != null) {
            throw ApiException.conflict(
                    "Hóa đơn đang có giảm giá khác, hãy gỡ giảm giá trước khi áp mã.");
        }
    }

    private DiscountCode find(String raw) {
        String text = raw.trim().toUpperCase(Locale.ROOT);
        return codes.findByCode(text)
                .orElseThrow(() -> ApiException.badRequest("code", "Mã giảm giá không tồn tại."));
    }

    private void requireUsable(DiscountCode code, Bill bill) {
        Instant now = Instant.now();
        if (!code.isActive()) {
            throw ApiException.conflict("Mã giảm giá đã bị tắt.");
        }
        if (now.isBefore(code.getStartsAt())) {
            throw ApiException.conflict("Mã giảm giá chưa đến thời gian áp dụng.");
        }
        if (!now.isBefore(code.getEndsAt())) {
            throw ApiException.conflict("Mã giảm giá đã hết hạn.");
        }
        // A code is only counted as used once its bill is paid, so codes sitting on other open
        // bills count too; otherwise the limit is exceeded and payment fails after the cash is taken.
        long onOpenBills = bills.countByDiscountCodeIdAndStatus(code.getId(), Bill.Status.OPEN);
        if (code.getUsageLimit() != null && code.getUsedCount() + onOpenBills >= code.getUsageLimit()) {
            throw ApiException.conflict("Mã giảm giá đã hết lượt sử dụng.");
        }
        if (bill.getSubtotal().compareTo(code.getMinSubtotal()) < 0) {
            throw ApiException.conflict(
                    "Hóa đơn chưa đạt giá trị tối thiểu "
                            + code.getMinSubtotal().toPlainString()
                            + "đ để dùng mã này.");
        }
    }

    private Customer findMember(DiscountCode code, String phone) {
        if (phone == null || phone.isBlank()) {
            throw ApiException.badRequest(
                    "phone", "Mã này chỉ dành cho thành viên, vui lòng nhập số điện thoại.");
        }
        Customer member =
                customers
                        .findByPhone(Values.normalizePhone(phone.trim()))
                        .filter(Customer::isEnabled)
                        .orElseThrow(
                                () ->
                                        ApiException.conflict(
                                                "Số điện thoại này chưa là thành viên đang hoạt"
                                                        + " động."));
        if (redemptions.existsByDiscountCodeIdAndCustomerId(code.getId(), member.getId())) {
            throw ApiException.conflict("Thành viên này đã dùng mã giảm giá này rồi.");
        }
        if (bills.existsByDiscountCodeIdAndDiscountCustomerIdAndStatus(
                code.getId(), member.getId(), Bill.Status.OPEN)) {
            throw ApiException.conflict(
                    "Mã này đang nằm trên một hóa đơn khác của thành viên này. Hãy gỡ hoặc thanh"
                            + " toán hóa đơn đó trước.");
        }
        return member;
    }
}
