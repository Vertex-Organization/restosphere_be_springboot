package com.vertex.restosphere.controller;

import com.vertex.restosphere.dto.request.TableChangeDecisionRequest;
import com.vertex.restosphere.dto.request.TableChangeRequest;
import com.vertex.restosphere.dto.response.TableChangeResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.TableChangeRequestService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/table-change-requests")
@RequiredArgsConstructor
public class TableChangeRequestController {
    private final TableChangeRequestService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('WAITER')")
    public TableChangeResponse create(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TableChangeRequest request) {
        return service.create(CurrentUserService.idOf(jwt), request);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('WAITER','CASHIER','MANAGER')")
    public List<TableChangeResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) ApprovalRequest.Status status) {
        return service.list(CurrentUserService.idOf(jwt), status);
    }

    @PostMapping("/{id}/decision")
    @PreAuthorize("hasAnyRole('CASHIER','MANAGER')")
    public TableChangeResponse decide(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody TableChangeDecisionRequest request) {
        return service.decide(CurrentUserService.idOf(jwt), id, request);
    }

    @PostMapping("/{id}/withdraw")
    @PreAuthorize("hasRole('WAITER')")
    public TableChangeResponse withdraw(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return service.withdraw(CurrentUserService.idOf(jwt), id);
    }
}
