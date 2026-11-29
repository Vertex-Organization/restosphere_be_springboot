package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.CashierRemoveItemRequest;
import com.vertex.restosphere.dto.request.CashierReturnPaymentRequest;
import com.vertex.restosphere.dto.response.CashierBillResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.CashierRequestService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Cashier - Requests")
@RestController
@RequestMapping("/api/v1/cashier")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
@RequiredArgsConstructor
public class CashierRequestController {
    private final CashierRequestService service;

    @PostMapping("/bills/{billId}/items/{itemId}/remove")
    public CashierBillResponse removeItem(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID billId,
            @PathVariable UUID itemId,
            @Valid @RequestBody CashierRemoveItemRequest req) {
        return service.removeItem(CurrentUserService.idOf(jwt), billId, itemId, req);
    }

    @PostMapping("/bills/{id}/return-payment-request")
    public CashierBillResponse returnPaymentRequest(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody CashierReturnPaymentRequest req) {
        return service.returnPaymentRequest(CurrentUserService.idOf(jwt), id, req);
    }
}
