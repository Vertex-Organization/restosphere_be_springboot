package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.entity.CashierShift;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.CashierShiftRepository;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether cashiers work in shifts (open the drawer, take money, reconcile and close).
 *
 * <p>Turned off for now with {@code app.cashier.shifts-enabled=false}: the cashier takes money,
 * closes bills, refunds a deposit surplus and asks to void a payment without opening a shift, and
 * those payments carry no shift. Set it back to true to bring the shift flow back unchanged.
 */
@Component
public class CashierShiftPolicy {
    private final boolean enabled;
    private final CashierShiftRepository shifts;

    public CashierShiftPolicy(
            @Value("${app.cashier.shifts-enabled:false}") boolean enabled,
            CashierShiftRepository shifts) {
        this.enabled = enabled;
        this.shifts = shifts;
    }

    public boolean enabled() {
        return enabled;
    }

    /** The open shift that takes this cashier's money, or null while shifts are off. */
    public CashierShift forPayment(UUID cashierId) {
        if (!enabled) return null;
        return shifts.findFirstByCashierIdAndClosedAtIsNull(cashierId)
                .orElseThrow(() -> ApiException.conflict("Open a cashier shift first"));
    }

    /** With shifts on, a payment can only be voided while its shift is still open. */
    public boolean voidable(Payment payment) {
        if (!enabled) return true;
        return payment.getCashierShift() != null && payment.getCashierShift().getClosedAt() == null;
    }

    public void requireEnabled() {
        if (!enabled) throw ApiException.conflict("Chức năng ca thu ngân đang tạm tắt.");
    }
}
