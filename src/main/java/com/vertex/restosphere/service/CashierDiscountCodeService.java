package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.CashierDiscountCodeRequest;
import com.vertex.restosphere.dto.response.CashierBillResponse;
import java.util.UUID;

public interface CashierDiscountCodeService {

    CashierBillResponse apply(UUID actorId, UUID billId, CashierDiscountCodeRequest req);
}
