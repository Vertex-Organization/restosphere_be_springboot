package com.vertex.restosphere.controller;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.config.OpenApiConfig;
import com.vertex.restosphere.dto.request.OpenTableRequest;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.mapper.TableMapper;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.WaiterTableService;
import com.vertex.restosphere.service.WorkspaceService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Phục vụ xem bàn kèm thông tin đặt trước và mở bàn cho khách vãng lai. */
@Tag(name = "Waiter tables")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/v1/waiter/tables")
@PreAuthorize("hasRole('WAITER')")
@RequiredArgsConstructor
public class WaiterTableController {

    private final WaiterTableService tables;
    private final WorkspaceService workspace;
    private final CurrentUserService currentUser;
    private final TableMapper mapper;

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
        return tables.list(currentUser.require(CurrentUserService.idOf(jwt), Role.WAITER));
    }

    @PostMapping("/open")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> open(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OpenTableRequest req) {
        var bill = new AtomicReference<Bill>();
        var state =
                workspace.waiter(
                        jwt.getSubject(),
                        "open-table",
                        u ->
                                bill.set(
                                        tables.open(
                                                u, req.tableIds(), req.guests(), req.guestName())));
        state.put("opened", mapper.toOpenedMap(bill.get()));
        return state;
    }
}
