package com.vertex.restosphere.controller;

import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.TableMergeRequest;
import com.vertex.restosphere.dto.request.TableSplitRequest;
import com.vertex.restosphere.dto.response.TableChangeRequestResponse;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.TableChangeRequestService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Table change requests")
@RestController
@RequestMapping("/api/v1/table-sessions/{sessionId}")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@PreAuthorize("hasAnyRole('ADMIN','WAITER')")
@RequiredArgsConstructor
public class TableChangeRequestController {

    private final TableChangeRequestService service;

    @PostMapping("/merge-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public TableChangeRequestResponse requestMerge(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID sessionId,
            @Valid @RequestBody TableMergeRequest req) {
        return service.requestMerge(CurrentUserService.idOf(jwt), sessionId, req);
    }

    @PostMapping("/split-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public TableChangeRequestResponse requestSplit(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID sessionId,
            @Valid @RequestBody TableSplitRequest req) {
        return service.requestSplit(CurrentUserService.idOf(jwt), sessionId, req);
    }

    @PostMapping("/change-requests/{requestId}/withdraw")
    public TableChangeRequestResponse withdraw(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID sessionId,
            @PathVariable UUID requestId) {
        return service.withdraw(CurrentUserService.idOf(jwt), sessionId, requestId);
    }
}
