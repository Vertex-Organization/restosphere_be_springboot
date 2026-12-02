package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.DiscountMode;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.util.Values;
import com.vertex.restosphere.dto.request.DiscountCodeCreateRequest;
import com.vertex.restosphere.dto.request.DiscountCodeUpdateRequest;
import com.vertex.restosphere.dto.response.DiscountCodeResponse;
import com.vertex.restosphere.entity.AuditLog;
import com.vertex.restosphere.entity.DiscountCode;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AuditLogRepository;
import com.vertex.restosphere.repository.BillRepository;
import com.vertex.restosphere.repository.DiscountCodeRedemptionRepository;
import com.vertex.restosphere.repository.DiscountCodeRepository;
import com.vertex.restosphere.security.CurrentUserService;
import com.vertex.restosphere.service.ManagerDiscountCodeService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ManagerDiscountCodeServiceImpl implements ManagerDiscountCodeService {
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9]{3,30}$");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final CurrentUserService currentUser;
    private final DiscountCodeRepository codes;
    private final DiscountCodeRedemptionRepository redemptions;
    private final BillRepository bills;
    private final AuditLogRepository auditLogs;

    @Transactional(readOnly = true)
    @Override
    public List<DiscountCodeResponse> list(UUID actorId) {
        requireManager(actorId);
        return codes.findAllByOrderByCreatedAtDesc().stream()
                .map(DiscountCodeResponse::from)
                .toList();
    }

    @Transactional
    @Override
    public DiscountCodeResponse create(UUID actorId, DiscountCodeCreateRequest req) {
        Employee actor = requireManager(actorId);
        String text = req.code().trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(text).matches()) {
            throw ApiException.badRequest(
                    "code", "Mã giảm giá gồm 3 đến 30 chữ cái hoặc chữ số, không dấu.");
        }
        if (codes.existsByCode(text)) {
            throw new ApiException(HttpStatus.CONFLICT, "Mã giảm giá này đã tồn tại.", "code");
        }
        DiscountCode code = new DiscountCode();
        code.setCode(text);
        code.setCreatedBy(actor);
        code.setActive(req.active() == null || req.active());
        fill(
                code,
                req.mode(),
                req.value(),
                req.minSubtotal(),
                req.maxDiscount(),
                req.startsAt(),
                req.endsAt(),
                req.usageLimit(),
                req.memberOnly());
        codes.saveAndFlush(code);
        audit(actor, "DISCOUNT_CODE_CREATED", code, "Thêm mã giảm giá " + code.getCode());
        return DiscountCodeResponse.from(code);
    }

    @Transactional
    @Override
    public DiscountCodeResponse update(UUID actorId, UUID id, DiscountCodeUpdateRequest req) {
        Employee actor = requireManager(actorId);
        DiscountCode code = find(id);
        fill(
                code,
                req.mode(),
                req.value(),
                req.minSubtotal(),
                req.maxDiscount(),
                req.startsAt(),
                req.endsAt(),
                req.usageLimit(),
                req.memberOnly());
        codes.saveAndFlush(code);
        audit(actor, "DISCOUNT_CODE_UPDATED", code, "Cập nhật mã giảm giá " + code.getCode());
        return DiscountCodeResponse.from(code);
    }

    @Transactional
    @Override
    public DiscountCodeResponse setActive(UUID actorId, UUID id, boolean active) {
        Employee actor = requireManager(actorId);
        DiscountCode code = find(id);
        code.setActive(active);
        codes.saveAndFlush(code);
        audit(
                actor,
                "DISCOUNT_CODE_STATUS_CHANGED",
                code,
                (active ? "Bật" : "Tắt") + " mã giảm giá " + code.getCode());
        return DiscountCodeResponse.from(code);
    }

    @Transactional
    @Override
    public void delete(UUID actorId, UUID id) {
        Employee actor = requireManager(actorId);
        DiscountCode code = find(id);
        if (code.getUsedCount() > 0
                || redemptions.existsByDiscountCodeId(id)
                || bills.existsByDiscountCodeId(id)) {
            throw ApiException.conflict(
                    "Mã giảm giá đã được sử dụng nên không xóa được, hãy tắt mã thay vì xóa.");
        }
        codes.delete(code);
        codes.flush();
        audit(actor, "DISCOUNT_CODE_DELETED", code, "Xóa mã giảm giá " + code.getCode());
    }

    private Employee requireManager(UUID actorId) {
        return currentUser.require(actorId, Role.ADMIN, Role.MANAGER);
    }

    private DiscountCode find(UUID id) {
        return codes.findById(id)
                .orElseThrow(
                        () ->
                                new ApiException(
                                        HttpStatus.NOT_FOUND, "Không tìm thấy mã giảm giá."));
    }

    private static void fill(
            DiscountCode code,
            DiscountMode mode,
            BigDecimal value,
            BigDecimal minSubtotal,
            BigDecimal maxDiscount,
            Instant startsAt,
            Instant endsAt,
            Integer usageLimit,
            Boolean memberOnly) {
        if (value.signum() <= 0) {
            throw ApiException.badRequest("value", "Giá trị giảm phải lớn hơn 0.");
        }
        if (mode == DiscountMode.PERCENT) {
            if (value.compareTo(HUNDRED) > 0 || value.stripTrailingZeros().scale() > 2) {
                throw ApiException.badRequest(
                        "value", "Phần trăm giảm phải từ 0 đến 100, tối đa 2 chữ số thập phân.");
            }
        } else {
            if (maxDiscount != null) {
                throw ApiException.badRequest(
                        "maxDiscount", "Giảm tối đa chỉ dùng cho mã giảm theo phần trăm.");
            }
            Values.money(value, "value");
        }
        BigDecimal min = minSubtotal == null ? BigDecimal.ZERO : minSubtotal;
        Values.money(min, "minSubtotal");
        if (maxDiscount != null) {
            Values.money(maxDiscount, "maxDiscount");
            if (maxDiscount.signum() <= 0) {
                throw ApiException.badRequest("maxDiscount", "Giảm tối đa phải lớn hơn 0.");
            }
        }
        if (!endsAt.isAfter(startsAt)) {
            throw ApiException.badRequest(
                    "endsAt", "Thời gian kết thúc phải sau thời gian bắt đầu.");
        }
        if (usageLimit != null && usageLimit < Math.max(1, code.getUsedCount())) {
            throw ApiException.badRequest(
                    "usageLimit", "Số lượt tối đa phải từ 1 và không nhỏ hơn số lượt đã dùng.");
        }
        code.setMode(mode);
        code.setValue(value);
        code.setMinSubtotal(min);
        code.setMaxDiscount(maxDiscount);
        code.setStartsAt(startsAt);
        code.setEndsAt(endsAt);
        code.setUsageLimit(usageLimit);
        code.setMemberOnly(Boolean.TRUE.equals(memberOnly));
    }

    private void audit(Employee actor, String action, DiscountCode code, String description) {
        AuditLog log = new AuditLog();
        log.setActor(actor);
        log.setAction(action);
        log.setTargetType("DISCOUNT_CODE");
        log.setTargetId(code.getId());
        log.setDescription(description);
        auditLogs.save(log);
    }
}
