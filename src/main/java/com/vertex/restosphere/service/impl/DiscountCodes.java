package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.DiscountCode;
import com.vertex.restosphere.entity.DiscountCodeRedemption;
import com.vertex.restosphere.repository.DiscountCodeRedemptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DiscountCodes {
    private final DiscountCodeRedemptionRepository redemptions;

    public void redeem(Bill bill) {
        DiscountCode code = bill.getDiscountCode();
        if (code == null || redemptions.existsByBillId(bill.getId())) {
            return;
        }
        code.setUsedCount(code.getUsedCount() + 1);
        DiscountCodeRedemption redemption = new DiscountCodeRedemption();
        redemption.setDiscountCode(code);
        redemption.setBill(bill);
        redemption.setCustomer(bill.getDiscountCustomer());
        redemptions.save(redemption);
    }
}
