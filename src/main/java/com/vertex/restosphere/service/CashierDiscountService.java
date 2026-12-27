package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.response.CashierBillResponse;
import java.util.UUID;

public interface CashierDiscountService {

    CashierBillResponse remove(UUID actorId, UUID billId, long billVersion);
}
