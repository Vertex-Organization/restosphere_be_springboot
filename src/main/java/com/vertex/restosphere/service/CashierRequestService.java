package com.vertex.restosphere.service;

import com.vertex.restosphere.dto.request.CashierRemoveItemRequest;
import com.vertex.restosphere.dto.request.CashierReturnPaymentRequest;
import com.vertex.restosphere.dto.response.CashierBillResponse;
import java.util.UUID;

public interface CashierRequestService {

    CashierBillResponse removeItem(
            UUID actorId, UUID billId, UUID itemId, CashierRemoveItemRequest req);

    CashierBillResponse returnPaymentRequest(
            UUID actorId, UUID billId, CashierReturnPaymentRequest req);
}
