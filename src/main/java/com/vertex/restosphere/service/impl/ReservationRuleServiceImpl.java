package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.AdminAuditAction;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.dto.request.ReservationRulesRequest;
import com.vertex.restosphere.dto.response.ReservationRulesResponse;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.RestaurantSettings;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ReservationRuleService;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ReservationRuleServiceImpl implements ReservationRuleService {
    private final WorkspaceStore store;
    private final CurrentUserService currentUser;
    private final ServiceWorkflow events;

    @Override
    public ReservationRulesResponse get(UUID actorId) {
        currentUser.require(actorId, Role.ADMIN);
        return ReservationRulesResponse.from(store.lock());
    }

    @Override
    public ReservationRulesResponse update(UUID actorId, ReservationRulesRequest request) {
        RestaurantSettings settings = store.lock();
        Employee actor = currentUser.require(actorId, Role.ADMIN);
        settings.setBookingWindowDays(request.bookingWindowDays());
        settings.setDepositRatePercent(request.depositRatePercent());
        settings.setGroupGuestThreshold(request.groupGuestThreshold());
        settings.setGroupDepositAmount(request.groupDepositAmount());
        settings.setRevision(settings.getRevision() + 1);
        events.audit(
                actor,
                AdminAuditAction.RESERVATION_RULES_UPDATED.name(),
                settings.getId(),
                "SETTINGS",
                "Cập nhật quy tắc đặt bàn");
        return ReservationRulesResponse.from(settings);
    }
}
