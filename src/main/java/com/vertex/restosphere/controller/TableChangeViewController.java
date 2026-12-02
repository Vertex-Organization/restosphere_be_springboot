package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.ApprovalDecisionRequest;
import com.vertex.restosphere.dto.response.TableChangeViewResponse;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.TableChangeRequestService;
import com.vertex.restosphere.service.TableChangeViewService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Table change requests - view")
@RestController
@RequestMapping("/api/v1/table-change-requests")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RequiredArgsConstructor
public class TableChangeViewController {

    private final TableChangeViewService views;
    private final TableChangeRequestService changes;

    @GetMapping
    @PreAuthorize("hasAnyRole('WAITER','CASHIER','MANAGER')")
    public List<TableChangeViewResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) ApprovalRequest.Status status) {
        return views.list(CurrentUserService.idOf(jwt), status);
    }

    @PostMapping("/{id}/decision")
    @PreAuthorize("hasAnyRole('CASHIER','MANAGER')")
    public ResponseEntity<Void> decide(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody ApprovalDecisionRequest req) {
        changes.decide(CurrentUserService.idOf(jwt), id, req);
        return ResponseEntity.noContent().build();
    }
}
