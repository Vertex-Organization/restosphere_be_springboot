package com.vertex.restosphere.entity;

import com.vertex.restosphere.common.enums.DiscountMode;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Check;

@Getter
@Setter
@Entity
@Table(
        name = "bills",
        indexes = {
            @Index(name = "idx_bills_status", columnList = "status"),
            @Index(name = "idx_bills_created_at", columnList = "created_at")
        })
@Check(
        constraints =
                "subtotal >= 0 and discount >= 0 and tax_amount >= 0 and service_charge >= 0 and"
                        + " total >= 0 and total = subtotal - discount + tax_amount + service_charge")
public class Bill extends BaseEntity {
    @Version private long version;
    private Instant requestedAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private DiscountMode discountMode;

    @Column(precision = 14, scale = 2)
    private BigDecimal discountValue;

    @Column(length = 1000)
    private String discountReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "discount_applied_by_id")
    private Employee discountAppliedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approval_request_id")
    private ApprovalRequest approvalRequest;

    private Instant discountAppliedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "discount_code_id")
    private DiscountCode discountCode;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "discount_customer_id")
    private Customer discountCustomer;

    public enum Status {
        OPEN,
        PAID,
        VOIDED
    }

    @Column(nullable = false, unique = true, length = 50)
    private String code;

    // Inverse side only: the owning column is table_sessions.bill_id.
    @OneToMany(mappedBy = "bill")
    private Set<TableSession> sessions = new LinkedHashSet<>();

    @Column(nullable = false, precision = 14, scale = 0)
    private BigDecimal subtotal = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 0)
    private BigDecimal discount = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 0)
    private BigDecimal taxAmount = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 0)
    private BigDecimal serviceCharge = BigDecimal.ZERO;

    @Column(nullable = false, precision = 14, scale = 0)
    private BigDecimal total = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.OPEN;

    private Instant paidAt;

    public enum SurplusMethod {
        REFUND_CASH,
        VOLUNTARY
    }

    /** How a deposit bigger than the bill was settled; null when there was no surplus. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private SurplusMethod depositSurplusMethod;

    @Column(precision = 14, scale = 0)
    private BigDecimal depositSurplusAmount;

    /** The shift whose drawer paid a cash refund, so that shift's expected cash drops. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deposit_surplus_shift_id")
    private CashierShift depositSurplusShift;

    /**
     * The table a merged bill is shown as, and where dishes ordered for the bill go. Null means
     * the earliest session; see {@link #representative()}.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "representative_session_id")
    private TableSession representativeSession;

    /** The representative session if it still belongs to the bill, else the earliest one. */
    public TableSession representative() {
        if (representativeSession != null
                && sessions.stream()
                        .anyMatch(s -> s.getId().equals(representativeSession.getId()))) {
            return representativeSession;
        }
        return primarySession();
    }

    /** Whether {@code session} stands for the bill: true for a bill of one table. */
    public boolean isRepresentedBy(TableSession session) {
        return sessions.size() < 2 || representative().getId().equals(session.getId());
    }

    /** Where dishes ordered at {@code session} go: the representative of a merged bill. */
    public TableSession orderingSession(TableSession session) {
        return isRepresentedBy(session) ? session : representative();
    }

    /** Table code the kitchen and staff see for dishes ordered at {@code session}. */
    public String representativeCode(TableSession session) {
        return orderingSession(session).getTable().getCode();
    }

    /** The earliest session stands for the bill wherever one table or waiter is shown. */
    public TableSession primarySession() {
        return sessions.stream()
                .min(Comparator.comparing(TableSession::getStartedAt))
                .orElseThrow(() -> new IllegalStateException("Bill has no session"));
    }

    public String tableCodes() {
        return sessions.stream()
                .sorted(Comparator.comparing(TableSession::getStartedAt))
                .map(s -> s.getTable().getCode())
                .collect(Collectors.joining(" + "));
    }

    public int guestCount() {
        return sessions.stream().mapToInt(TableSession::getGuestCount).sum();
    }
}
