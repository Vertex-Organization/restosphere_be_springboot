package com.vertex.restosphere.service.impl;

import static com.vertex.restosphere.common.util.Values.*;

import com.vertex.restosphere.common.enums.*;
import com.vertex.restosphere.dto.response.AreaPlan;
import com.vertex.restosphere.dto.response.TablePlan;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.mapper.ReservationMapper;
import com.vertex.restosphere.service.ClosedDayService;
import com.vertex.restosphere.service.PayosPayments;
import com.vertex.restosphere.service.ReservationWorkflow;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ReservationWorkflowImpl implements ReservationWorkflow {
    private final WorkspaceStore db;
    private final ServiceWorkflow service;
    private final ReservationMailer mailer;
    private final ReservationMapper mapper;
    private final PayosLinks links;
    private final ClosedDayService closedDays;
    private final TableOpener opener;
    private final com.vertex.restosphere.service.BillingWorkflow billing;
    private final com.vertex.restosphere.repository.ApprovalRequestRepository approvals;
    // Lazy: PayosPayments confirms reservations through this class, so a direct reference loops.
    private final org.springframework.beans.factory.ObjectProvider<PayosPayments> payosPayments;
    static final Map<String, String> HISTORY_LABELS =
            Map.ofEntries(
                    Map.entry("edit", "Cập nhật lịch đặt"),
                    Map.entry("guest-change", "Khách đổi thông tin"),
                    Map.entry("assign", "Gán / đổi bàn"),
                    Map.entry("reservation.move", "Quản lý đổi bàn"),
                    Map.entry("confirm", "Xác nhận"),
                    Map.entry("reject", "Từ chối"),
                    Map.entry("cancel", "Hủy lịch"),
                    Map.entry("cancel-request", "Xin hủy lịch"),
                    Map.entry("no-show", "Không đến"),
                    Map.entry("check-in", "Khách đã đến"),
                    Map.entry("deposit-link", "Tạo link thu cọc payOS"),
                    Map.entry("deposit-cash", "Chuyển thu ngân thu cọc tiền mặt"),
                    Map.entry("deposit-request", "Duyệt đơn, gửi link cọc cho khách"),
                    Map.entry("deposit-mail", "Gửi lại link cọc qua email"));
    static final int SITTING_MINUTES = 120;
    static final int DEPOSIT_WINDOW_MINUTES = 15;
    // A confirmed booking may add preorder dishes until this long before arrival.
    static final int PREORDER_ADD_CUTOFF_MINUTES = 120;
    static final int PHONE_DEPOSIT_MAX_HOURS = 24;
    static final int PHONE_DEPOSIT_BEFORE_ARRIVAL_HOURS = 2;
    static final int CASH_HANDOVER_MINUTES = 30;
    static final int LARGE_GROUP_GUESTS = 20;
    static final int LARGE_GROUP_NOTICE_HOURS = 24;
    static final int NO_TABLE_WARNING_MINUTES = 30;
    static final String NO_TABLE_WARNING = "no-table-warning";
    static final String DUPLICATE_FIELD = "duplicate";
    static final int GUEST_CHANGE_LIMIT = 3;
    static final int GUEST_CHANGE_CUTOFF_HOURS = 2;
    static final String GUEST_CHANGE = "guest-change";
    static final java.util.regex.Pattern HOURS =
            java.util.regex.Pattern.compile(
                    "(\\d{1,2})[:h](\\d{2})\\s*[-–]\\s*(\\d{1,2})[:h](\\d{2})");

    // Parses "10:00 - 22:00" from the admin opening-hours text; null = no limit. Overnight close
    // gets +1440.
    public static int[] openingMinutes(String text) {
        var m = HOURS.matcher(text == null ? "" : text);
        if (!m.find()) return null;
        int open = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2)),
                close = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
        if (open >= 1440 || close > 1440) return null;
        return new int[] {open, close <= open ? close + 1440 : close};
    }

    @Override
    public Map<String, Object> settings() {
        var s = db.lock();
        var week = OpeningHours.week(s);
        var openDays =
                week == null
                        ? List.<OpeningHours.Day>of()
                        : week.stream().filter(OpeningHours.Day::open).toList();
        return map(
                // Widest window of the week, for clients that do not read weeklyHours yet.
                "openMinutes",
                openDays.isEmpty()
                        ? null
                        : openDays.stream()
                                .mapToInt(OpeningHours.Day::openMinutes)
                                .min()
                                .getAsInt(),
                "closeMinutes",
                openDays.isEmpty()
                        ? null
                        : openDays.stream()
                                .mapToInt(OpeningHours.Day::closeMinutes)
                                .max()
                                .getAsInt(),
                // Monday first, ISO dayOfWeek; null = no limit. A shift belongs to the day it
                // opens.
                "weeklyHours",
                week == null
                        ? null
                        : week.stream()
                                .map(
                                        d ->
                                                map(
                                                        "dayOfWeek",
                                                        d.day().getValue(),
                                                        "open",
                                                        d.open(),
                                                        "openMinutes",
                                                        d.open() ? d.openMinutes() : null,
                                                        "closeMinutes",
                                                        d.open() ? d.closeMinutes() : null))
                                .toList(),
                "earlyCheckInMinutes",
                s.getEarlyCheckInMinutes(),
                "largeGroupGuests",
                LARGE_GROUP_GUESTS,
                "largeGroupNoticeHours",
                LARGE_GROUP_NOTICE_HOURS,
                "onlineReservations",
                s.isOnlineReservations(),
                "bufferMinutes",
                s.getBufferMinutes(),
                "noShowMinutes",
                s.getNoShowMinutes(),
                "tableHoldMinutes",
                s.getHoldMinutes(),
                "bookingWindowDays",
                s.getBookingWindowDays(),
                // Share of the pre-ordered dishes taken as deposit; the booking page quotes it.
                "depositRatePercent",
                s.getDepositRatePercent(),
                "lastBookableDate",
                lastBookableDate(s, Instant.now()).toString(),
                "closedDays",
                closedDays.upcoming(LocalDate.now(ZoneId.of(s.getTimezone()))).stream()
                        .map(
                                d ->
                                        map(
                                                "startDate",
                                                d.startDate().toString(),
                                                "endDate",
                                                d.endDate().toString(),
                                                "reason",
                                                d.reason()))
                        .toList(),
                "timezone",
                s.getTimezone(),
                "areas",
                db
                        .query(
                                Area.class,
                                "from Area a where a.active = true order by a.sortOrder, a.name")
                        .stream()
                        // capacity = tổng ghế các bàn đang dùng được của khu; form web khóa khu
                        // không đủ chỗ cho số khách ngay khi khách chọn số người.
                        .map(
                                a ->
                                        map(
                                                "id",
                                                id(a),
                                                "name",
                                                a.getName(),
                                                "capacity",
                                                areaCapacity(a),
                                                "tables",
                                                areaTables(a).size(),
                                                // The zone and its tables as the manager's floor
                                                // plan places them (saved placement in percent of
                                                // the floor image, or the legacy zone and slot), so
                                                // the 3D view lays them out the same way.
                                                "floorZone",
                                                a.getFloorZone(),
                                                "sortOrder",
                                                a.getSortOrder(),
                                                "plan",
                                                AreaPlan.of(a),
                                                "layout",
                                                db
                                                        .query(
                                                                RestaurantTable.class,
                                                                "from RestaurantTable t where"
                                                                        + " t.area=?1 order by"
                                                                        + " t.code",
                                                                a)
                                                        .stream()
                                                        .map(
                                                                t ->
                                                                        map(
                                                                                "code",
                                                                                t.getCode(),
                                                                                "seats",
                                                                                t.getCapacity(),
                                                                                "floorSlot",
                                                                                t.getFloorSlot(),
                                                                                "plan",
                                                                                TablePlan.of(t),
                                                                                "outOfService",
                                                                                t.getStatus()
                                                                                        == TableStatus
                                                                                                .OUT_OF_SERVICE))
                                                        .toList()))
                        .toList());
    }

    @Override
    public Map<String, Object> createPublic(Map<String, Object> input) {
        var s = db.lock();
        if (!s.isOnlineReservations())
            throw ApiException.conflict("Nhà hàng tạm ngưng nhận đặt bàn trực tuyến.");
        // A preorder deposit is asked for only after reception approves (confirm command).
        var r = create(input, null, true);
        s.setRevision(s.getRevision() + 1);
        service.notify(
                Role.RECEPTIONIST,
                "NEW_WEB_RESERVATION",
                "Đặt bàn mới từ web",
                r.getCode() + " · " + r.getCustomerName(),
                id(r));
        db.flush();
        return publicView(r);
    }

    @Override
    public Reservation create(Map<String, Object> input, Employee actor, boolean web) {
        var r = new Reservation();
        // A counter booking (guest at the desk, visit on another day) is source WALK_IN; input.counter
        // marks it. Guests seated right now are opened by a waiter instead.
        boolean counter = !web && Boolean.TRUE.equals(input.get("counter"));
        r.setSource(
                web
                        ? Reservation.Source.WEB
                        : counter ? Reservation.Source.WALK_IN : Reservation.Source.PHONE);
        fill(r, input, web);
        if (web) {
            var duplicates = overlappingSamePhone(r);
            if (!duplicates.isEmpty()) throw duplicateConflict(duplicates.getFirst());
        }
        r.setCode(newCode(Instant.now()));
        db.save(r);
        history(r, actor, "CREATED", web ? "Khách đặt bàn qua web" : "Tạo lịch đặt");
        var tableIds = tableIds(input);
        if (!web && !tableIds.isEmpty()) assign(r, tableIds);
        replaceItems(r, input, web);
        requireDepositForPreorder(r);
        // Phone bookings get the link right away to be sent to the guest; counter ones on demand.
        if (!web && !counter) tryOpenDepositLink(r, actor);
        if (!web) confirmStaffBooking(r, actor);
        return r;
    }

    // Reception made the booking with the guest, so there is nothing left to approve: it is
    // CONFIRMED at once. One that still owes a deposit stays PENDING and is confirmed when the
    // deposit is paid (confirmAfterDeposit); one with no free table stays PENDING for reception.
    private void confirmStaffBooking(Reservation r, Employee actor) {
        if (r.getStatus() != Reservation.Status.PENDING || r.awaitingDeposit()) return;
        if (assignment(r) == null) {
            try {
                autoAssign(r);
            } catch (ApiException e) {
                return;
            }
        }
        command("confirm", map("id", id(r)), actor);
    }

    // A block: one phone holds at most one active web booking per time slot, so a double submit
    // or a second booking for the same slot is refused. The other booking's code is never revealed
    // to an anonymous caller.
    private List<Reservation> overlappingSamePhone(Reservation r) {
        return db.query(
                Reservation.class,
                "from Reservation o where o.phone in ?1 and o.status in ?2 and o.startsAt<?3 and"
                        + " o.endsAt>?4 order by o.startsAt",
                phoneVariants(r.getPhone()),
                ACTIVE,
                r.getEndsAt(),
                r.getStartsAt());
    }

    private ApiException duplicateConflict(Reservation other) {
        var at =
                other.getStartsAt()
                        .atZone(ZoneId.of(db.lock().getTimezone()))
                        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy"));
        return new ApiException(
                org.springframework.http.HttpStatus.CONFLICT,
                "Số điện thoại này đã có lịch đặt lúc "
                        + at
                        + " trùng khung giờ. Mỗi số điện thoại chỉ được đặt một lịch trong cùng"
                        + " khung giờ.",
                DUPLICATE_FIELD);
    }

    // Online deposits go through payOS only: if it is down the booking is refused, not left unpaid.
    private void openOnlineDepositLink(Reservation r, RestaurantSettings settings) {
        if (r.getDepositAmount() == null) return;
        try {
            links.ensureDepositLink(r, null);
        } catch (ApiException e) {
            String hotline = settings.getPhone() == null ? "nhà hàng" : settings.getPhone();
            throw new ApiException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Hiện chưa thanh toán cọc online được. Vui lòng gọi "
                            + hotline
                            + " để đặt bàn.");
        }
    }

    // A staff-made booking is kept even if payOS is down: cash at the cashier is still possible.
    private void tryOpenDepositLink(Reservation r, Employee actor) {
        if (r.getDepositAmount() == null) return;
        try {
            links.ensureDepositLink(r, actor);
        } catch (ApiException e) {
            history(r, actor, "deposit-link-failed", "Chưa tạo được link thu cọc payOS.");
        }
    }

    // A web booking gets its amount now but no due time: the time starts when reception approves.
    void requireDepositForPreorder(Reservation r) {
        var deposit = depositFor(r);
        if (deposit.signum() <= 0) return;
        r.setDepositAmount(deposit);
        if (r.getSource() != Reservation.Source.WEB)
            r.setDepositDueAt(depositDueAt(r, Instant.now()));
    }

    // A web booking whose deposit reception has not asked for yet (no due time, nothing paid).
    static boolean depositNotRequested(Reservation r) {
        return r.getSource() == Reservation.Source.WEB
                && r.getDepositDueAt() == null
                && r.awaitingDeposit();
    }

    // Zero when the booking needs no deposit.
    private BigDecimal depositFor(Reservation r) {
        var subtotal =
                db
                        .query(
                                ReservationItem.class,
                                "from ReservationItem i where i.reservation=?1",
                                r)
                        .stream()
                        .map(i -> i.getUnitPrice().multiply(i.getQuantity()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        var s = db.lock();
        var deposit =
                whole(
                        subtotal.multiply(BigDecimal.valueOf(s.getDepositRatePercent()))
                                .movePointLeft(2));
        if (r.getGuestCount() >= s.getGroupGuestThreshold())
            deposit = deposit.max(BigDecimal.valueOf(s.getGroupDepositAmount()));
        return deposit;
    }

    // An unpaid PENDING booking follows its preorder: new amount, new due time, and the old payOS
    // link is dropped when the amount changed (reception makes a new one). A paid deposit stays.
    private void recalculateDeposit(Reservation r, Instant oldStart) {
        if (r.getStatus() != Reservation.Status.PENDING || paidDeposit(r)) return;
        boolean requested = !depositNotRequested(r);
        var old = r.getDepositAmount();
        var wanted = depositFor(r);
        var next = wanted.signum() > 0 ? wanted : null;
        boolean same = old == null ? next == null : next != null && old.compareTo(next) == 0;
        if (!same) links.cancelDepositLink(r, "Đổi số tiền cọc");
        r.setDepositAmount(next);
        if (next == null) {
            r.setDepositDueAt(null);
            return;
        }
        if (r.getSource() == Reservation.Source.WEB && (!requested || old == null)) return;
        var fresh = depositDueAt(r, Instant.now());
        if (!same || old == null) r.setDepositDueAt(fresh);
        else if (!oldStart.equals(r.getStartsAt()) && fresh.isAfter(r.getDepositDueAt()))
            r.setDepositDueAt(fresh);
    }

    // After CONFIRMED the kitchen plans around the preorder: dishes may only be added, and only
    // until the cut-off before arrival (2h, or the kitchen lead time + 30 min if longer). Kept
    // lines keep their kitchen state and price; an added quantity is a new line at today's price.
    // Added dishes are cooked before arrival like the first ones, so they carry the same deposit:
    // the booking stays CONFIRMED and owes the top-up (raiseDepositForAddedDishes).
    private void addToConfirmedPreorder(Reservation r, Map<String, Object> input, Employee actor) {
        var wanted = new LinkedHashMap<String, BigDecimal>();
        for (var line : lines(input, "preorder")) {
            var quantity = number(line, "quantity");
            validateQuantity(quantity);
            wanted.merge(required(line, "menuItemId", 100), quantity, BigDecimal::add);
        }
        var current = new HashMap<String, BigDecimal>();
        for (var i :
                db.query(ReservationItem.class, "from ReservationItem i where i.reservation=?1", r))
            current.merge(id(i.getMenuItem()), i.getQuantity(), BigDecimal::add);
        for (var e : current.entrySet()) {
            var next = wanted.get(e.getKey());
            if (next == null || next.compareTo(e.getValue()) < 0)
                throw ApiException.conflict(
                        "Đơn đã xác nhận chỉ thêm được món, không bớt hay bỏ món đã đặt vì bếp đã"
                                + " chuẩn bị.");
        }
        var added = new LinkedHashMap<String, BigDecimal>();
        wanted.forEach(
                (menuId, quantity) -> {
                    var extra = quantity.subtract(current.getOrDefault(menuId, BigDecimal.ZERO));
                    if (extra.signum() > 0) added.put(menuId, extra);
                });
        if (added.isEmpty()) return;
        var s = db.lock();
        var cutoff =
                r.getStartsAt()
                        .minus(
                                Duration.ofMinutes(
                                        preorderAddCutoffMinutes(s.getPreorderLeadMinutes())));
        if (Instant.now().isAfter(cutoff))
            throw ApiException.conflict(
                    "Chỉ thêm món đặt trước được đến "
                            + cutoff.atZone(ZoneId.of(s.getTimezone()))
                                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                            + ". Khách muốn gọi thêm món thì gọi tại bàn.");
        for (var e : added.entrySet()) {
            var menu = db.get(MenuItem.class, e.getKey());
            if (menu.getStatus() != MenuItemStatus.AVAILABLE || !menu.getCategory().isVisible())
                throw ApiException.conflict("Có món đặt trước đã hết hoặc ngừng bán.");
            var item = new ReservationItem();
            item.setReservation(r);
            item.setMenuItem(menu);
            item.setQuantity(e.getValue());
            item.setUnitPrice(menu.getPrice());
            item.setNote("");
            db.save(item);
        }
        raiseDepositForAddedDishes(r, actor);
    }

    // The required deposit follows the whole preorder; what was already paid stays paid. A new
    // amount drops the old payOS link and the old cash hand-over: reception asks for the top-up
    // again (deposit-link or deposit-cash), due by the same rule as a phone booking's deposit.
    private void raiseDepositForAddedDishes(Reservation r, Employee actor) {
        db.flush();
        var wanted = depositFor(r);
        var old = r.getDepositAmount() == null ? BigDecimal.ZERO : r.getDepositAmount();
        if (wanted.compareTo(old) <= 0) return;
        links.cancelDepositLink(r, "Đổi số tiền cọc");
        r.setDepositAmount(wanted);
        r.setDepositCashRequestedAt(null);
        r.setDepositDueAt(depositDueAt(r, Instant.now()));
        history(
                r,
                actor,
                DEPOSIT_TOP_UP,
                "Thêm món đặt trước: cọc yêu cầu "
                        + ReservationMailer.money(wanted)
                        + ", đã nhận "
                        + ReservationMailer.money(r.depositReceived())
                        + ", còn thiếu "
                        + ReservationMailer.money(r.depositShortfall())
                        + ".");
    }

    static final String DEPOSIT_TOP_UP = "deposit-top-up";
    static final String DEPOSIT_TOP_UP_OVERDUE = "deposit-top-up-overdue";

    // Single place that decides what an unpaid top-up means once its due time passes. Current
    // rule: the added dishes are still cooked and simply go on the bill (the guest pays them
    // there); reception is told once. To drop the added dishes instead, change only this method.
    private void topUpOverdue(Reservation r) {
        history(
                r,
                null,
                DEPOSIT_TOP_UP_OVERDUE,
                "Quá hạn cọc bổ sung, còn thiếu "
                        + ReservationMailer.money(r.depositShortfall())
                        + ". Món thêm vẫn làm và tính vào hóa đơn.");
        service.notify(
                Role.RECEPTIONIST,
                "DEPOSIT_TOP_UP_OVERDUE",
                "Khách chưa trả cọc bổ sung",
                r.getCode()
                        + " · "
                        + r.getCustomerName()
                        + " · còn thiếu "
                        + ReservationMailer.money(r.depositShortfall())
                        + ", món thêm tính vào hóa đơn",
                id(r));
    }

    int topUpsOverdue(Instant now) {
        var overdue =
                notYetNoticed(
                        DEPOSIT_TOP_UP_OVERDUE,
                        "r.depositAmount is not null and r.depositDueAt<=?2 and (select"
                                + " coalesce(sum(p.amount), 0) from Payment p where"
                                + " p.reservation=r and p.status=?3) < r.depositAmount",
                        Reservation.Status.CONFIRMED,
                        now,
                        Payment.Status.COMPLETED);
        overdue.forEach(this::topUpOverdue);
        return overdue.size();
    }

    public static int preorderAddCutoffMinutes(int kitchenLeadMinutes) {
        return Math.max(PREORDER_ADD_CUTOFF_MINUTES, kitchenLeadMinutes + 30);
    }

    private void requireItemsWaiting(Reservation r) {
        boolean started =
                db
                        .query(
                                ReservationItem.class,
                                "from ReservationItem i where i.reservation=?1",
                                r)
                        .stream()
                        .anyMatch(i -> i.getStatus() != ReservationItem.Status.WAITING);
        if (started)
            throw ApiException.conflict(
                    "Không đổi được giờ hẹn vì bếp đã bắt đầu hoặc đã xử lý món đặt trước.");
    }

    // Counted from when the deposit is asked for (phone booking created, web booking approved):
    // the earlier of +24h and arrival-2h, but never less than the 15 min floor.
    static Instant depositDueAt(Reservation r, Instant now) {
        var floor = now.plus(Duration.ofMinutes(DEPOSIT_WINDOW_MINUTES));
        var later = now.plus(Duration.ofHours(PHONE_DEPOSIT_MAX_HOURS));
        var beforeArrival =
                r.getStartsAt().minus(Duration.ofHours(PHONE_DEPOSIT_BEFORE_ARRIVAL_HOURS));
        var due = later.isBefore(beforeArrival) ? later : beforeArrival;
        return due.isAfter(floor) ? due : floor;
    }

    // Counted in calendar days of the restaurant: with 7 days, today 26/11 allows any time on
    // 03/12.
    public static LocalDate lastBookableDate(RestaurantSettings s, Instant now) {
        return now.atZone(ZoneId.of(s.getTimezone()))
                .toLocalDate()
                .plusDays(s.getBookingWindowDays());
    }

    private void requireWithinBookingWindow(Instant start, String field) {
        var s = db.lock();
        var last = lastBookableDate(s, Instant.now());
        if (start.atZone(ZoneId.of(s.getTimezone())).toLocalDate().isAfter(last))
            throw invalid(
                    field,
                    "Chỉ nhận đặt bàn đến hết ngày "
                            + last.format(
                                    java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                            + " (tối đa "
                            + s.getBookingWindowDays()
                            + " ngày tới).");
    }

    // Checks the shift the arrival falls in: last night's when it runs past midnight, else today's.
    private void requireOpeningHours(Instant start, int duration, boolean moved, String field) {
        var s = db.lock();
        var local = start.atZone(ZoneId.of(s.getTimezone()));
        int m = local.getHour() * 60 + local.getMinute();
        var yesterday = OpeningHours.on(s, local.getDayOfWeek().minus(1));
        var today = OpeningHours.on(s, local.getDayOfWeek());
        if (today == null) return;
        var shift = today;
        if (yesterday.open() && m + 1440 < yesterday.closeMinutes()) {
            shift = yesterday;
            m += 1440;
        }
        if (!shift.open()) {
            // A booking already on a day that became a weekly day off can still be edited.
            if (!moved) return;
            throw invalid(
                    field,
                    "Nhà hàng nghỉ vào "
                            + OpeningHours.name(shift.day())
                            + " hằng tuần, vui lòng chọn ngày khác.");
        }
        if (m < shift.openMinutes() || m + duration > shift.closeMinutes())
            throw invalid(
                    field,
                    "Giờ đến và thời lượng phải nằm trong giờ mở cửa "
                            + OpeningHours.name(shift.day())
                            + " ("
                            + OpeningHours.label(shift)
                            + ").");
        // Web and reception share one last arrival: a full sitting before closing.
        int last = shift.closeMinutes() - SITTING_MINUTES;
        if (m > last)
            throw invalid(
                    field,
                    "Giờ đến muộn nhất là "
                            + String.format("%02d:%02d", (last / 60) % 24, last % 60)
                            + ".");
    }

    private void requireOpenDay(Instant start, String field) {
        var day = start.atZone(ZoneId.of(db.lock().getTimezone())).toLocalDate();
        closedDays
                .covering(day)
                .ifPresent(
                        closed -> {
                            throw invalid(
                                    field,
                                    "Nhà hàng nghỉ ngày "
                                            + day.format(
                                                    java.time.format.DateTimeFormatter.ofPattern(
                                                            "dd/MM/yyyy"))
                                            + (closed.reason().isEmpty()
                                                    ? ""
                                                    : " (" + closed.reason() + ")")
                                            + ", vui lòng chọn ngày khác.");
                        });
    }

    // RS-ddMMyy-NNN: booking creation date (restaurant timezone) + sequence; never changes, even if
    // the booking is moved.
    String newCode(Instant createdAt) {
        String prefix =
                "RS-"
                        + createdAt
                                .atZone(ZoneId.of(db.lock().getTimezone()))
                                .format(java.time.format.DateTimeFormatter.ofPattern("ddMMyy"))
                        + "-";
        int next =
                db
                                .query(
                                        String.class,
                                        "select r.code from Reservation r where r.code like ?1",
                                        prefix + "%")
                                .stream()
                                .mapToInt(
                                        c -> {
                                            try {
                                                return Integer.parseInt(
                                                        c.substring(prefix.length()));
                                            } catch (NumberFormatException e) {
                                                return 0;
                                            }
                                        })
                                .max()
                                .orElse(0)
                        + 1;
        return prefix + String.format("%03d", next);
    }

    void fill(Reservation r, Map<String, Object> input, boolean web) {
        var customer = web ? input : object(input, "customer");
        String name = text(customer, "name");
        if (name.isEmpty() || name.length() > 150)
            throw invalid("name", "Vui lòng nhập tên khách (tối đa 150 ký tự).");
        r.setCustomerName(name);
        String phone = phone(customer);
        if (!phone.matches("\\+?[0-9]{8,15}"))
            throw invalid("phone", "Số điện thoại không hợp lệ.");
        r.setPhone(phone);
        String email = text(input, "email");
        if (!email.isEmpty()
                && (!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+") || email.length() > 254))
            throw invalid("email", "Email không hợp lệ.");
        r.setEmail(email);
        r.setGuestCount(integer(input, "guests", 1, 200));
        r.setArea(requestedArea(input, r.getArea()));
        Instant start;
        String startField = text(input, "startsAt").isEmpty() ? "date" : "startsAt";
        try {
            if (startField.equals("date")) {
                String date = required(input, "date", 10);
                String time = required(input, "time", 5);
                LocalDate.parse(date);
                startField = "time";
                start =
                        LocalDateTime.parse(date + "T" + time)
                                .atZone(ZoneId.of(db.lock().getTimezone()))
                                .toInstant();
            } else {
                start = Instant.parse(text(input, "startsAt"));
            }
        } catch (DateTimeException e) {
            throw invalid(startField, "Ngày giờ đặt bàn không hợp lệ.");
        }
        boolean moved = r.getStartsAt() == null || !start.equals(r.getStartsAt());
        String dateField = text(input, "startsAt").isEmpty() ? "date" : "startsAt";
        if (moved && start.isBefore(Instant.now().minusSeconds(60)))
            throw invalid(dateField, "Không đặt bàn vào thời điểm đã qua.");
        if (moved && r.getStatus() == Reservation.Status.CONFIRMED) requireItemsWaiting(r);
        if (moved) requireWithinBookingWindow(start, dateField);
        if (moved) requireOpenDay(start, dateField);
        if (web
                && moved
                && r.getGuestCount() >= LARGE_GROUP_GUESTS
                && start.isBefore(Instant.now().plus(Duration.ofHours(LARGE_GROUP_NOTICE_HOURS))))
            throw invalid(
                    startField,
                    "Đoàn từ "
                            + LARGE_GROUP_GUESTS
                            + " khách vui lòng đặt trước ít nhất "
                            + LARGE_GROUP_NOTICE_HOURS
                            + " giờ.");
        int duration =
                input.containsKey(web ? "durationMinutes" : "duration")
                        ? integer(input, web ? "durationMinutes" : "duration", 15, 720)
                        : SITTING_MINUTES;
        requireOpeningHours(start, duration, moved, startField);
        r.setStartsAt(start);
        r.setEndsAt(start.plusSeconds(duration * 60L));
        String note = text(input, web ? "note" : "notes");
        if (note.length() > 1000)
            throw invalid(web ? "note" : "notes", "Ghi chú tối đa 1000 ký tự.");
        r.setNote(note);
        String occasion = text(input, "occasion"), special = text(input, "specialRequests");
        if (occasion.length() > 150 || special.length() > 255)
            throw invalid(
                    occasion.length() > 150 ? "occasion" : "specialRequests",
                    "Dịp đặc biệt tối đa 150 ký tự, yêu cầu đặc biệt tối đa 255 ký tự.");
        r.setOccasion(occasion);
        r.setSpecialRequests(special);
        // Sums guests; does not check how they fit into individual tables. A booking with an area
        // must fit its area and the whole restaurant: a booking without an area that has no table
        // yet counts in no area, so only the total sees it.
        // A party larger than every seat of the zone can never sit there, even when it is empty.
        if (r.getArea() != null) {
            int max = areaCapacity(r.getArea());
            if (max < r.getGuestCount())
                throw invalid(
                        "areaId",
                        r.getArea().getName()
                                + " chỉ chứa tối đa "
                                + max
                                + " khách. Hãy chọn khu khác hoặc để lễ tân xếp chỗ.");
        }
        var overlapping = overlapping(r.getStartsAt(), r.getEndsAt(), r);
        if (r.getArea() != null && freeSeats(overlapping, r.getArea()) < r.getGuestCount())
            throw ApiException.conflict(
                    "Khu vực đã kín chỗ trong khung giờ này. Hãy chọn giờ hoặc khu khác.");
        if (freeSeats(overlapping, null) < r.getGuestCount())
            throw ApiException.conflict(
                    "Nhà hàng đã kín chỗ trong khung giờ này. Hãy chọn giờ khác.");
    }

    // Active bookings whose stay, widened by the buffer, overlaps [start, end); `self` is left out.
    private List<Reservation> overlapping(Instant start, Instant end, Reservation self) {
        long buffer = db.lock().getBufferMinutes() * 60L;
        return db
                .query(
                        Reservation.class,
                        "from Reservation o where o.status in ?1 and o.startsAt<?2 and"
                                + " o.endsAt>?3",
                        ACTIVE,
                        end.plusSeconds(buffer),
                        start.minusSeconds(buffer))
                .stream()
                .filter(o -> !o.equals(self))
                .toList();
    }

    // Free seats in an area (null = whole restaurant) next to the given overlapping bookings.
    private int freeSeats(List<Reservation> overlapping, Area area) {
        int booked =
                overlapping.stream()
                        .filter(o -> area == null || bookedIn(o, area))
                        .mapToInt(Reservation::getGuestCount)
                        .sum();
        return areaCapacity(area) - booked;
    }

    // Read-only preview of fill()'s capacity check for the web form: which areas cannot take
    // `guests` more at this time. Never reserves seats, so create still checks again on submit.
    // Counts carry no seat numbers, only full/not full.
    @Override
    public Map<String, Object> availability(Map<String, Object> input) {
        var s = db.lock();
        int guests = integer(input, "guests", 1, 200);
        int duration =
                input.containsKey("durationMinutes")
                        ? integer(input, "durationMinutes", 15, 720)
                        : SITTING_MINUTES;
        Instant start;
        try {
            start =
                    LocalDateTime.parse(
                                    LocalDate.parse(required(input, "date", 10))
                                            + "T"
                                            + required(input, "time", 5))
                            .atZone(ZoneId.of(s.getTimezone()))
                            .toInstant();
        } catch (DateTimeException e) {
            throw invalid("time", "Ngày giờ đặt bàn không hợp lệ.");
        }
        // A guest changing their own booking (code + phone) does not compete with it.
        Reservation self = null;
        if (!text(input, "code").isEmpty()) {
            try {
                self = find(input);
            } catch (ApiException e) {
                // Unknown code: check as a new booking.
            }
        }
        var overlapping = overlapping(start, start.plusSeconds(duration * 60L), self);
        boolean restaurantFull = freeSeats(overlapping, null) < guests;
        var areas =
                db
                        .query(
                                Area.class,
                                "from Area a where a.active = true order by a.sortOrder, a.name")
                        .stream()
                        .map(
                                a ->
                                        map(
                                                "id",
                                                id(a),
                                                "full",
                                                restaurantFull
                                                        || freeSeats(overlapping, a) < guests,
                                                "tooSmall",
                                                areaCapacity(a) < guests))
                        .toList();
        return map("restaurantFull", restaurantFull, "areas", areas);
    }

    // Empty areaId means "no preference". An inactive area is only accepted when unchanged.
    private Area requestedArea(Map<String, Object> input, Area current) {
        String areaId = text(input, "areaId");
        if (areaId.isEmpty()) return null;
        var area = db.get(Area.class, areaId);
        if (!area.isActive() && (current == null || !current.getId().equals(area.getId())))
            throw invalid("areaId", "Khu vực này tạm đóng, vui lòng chọn khu khác.");
        return area;
    }

    private int areaCapacity(Area area) {
        return areaTables(area).stream().mapToInt(RestaurantTable::getCapacity).sum();
    }

    // Tables that can take guests in an area (null = every active area): all but out of service.
    private List<RestaurantTable> areaTables(Area area) {
        return area == null
                        ? db.query(
                                RestaurantTable.class,
                                "from RestaurantTable t where t.area.active = true and"
                                        + " t.status<>?1",
                                TableStatus.OUT_OF_SERVICE)
                        : db.query(
                                RestaurantTable.class,
                                "from RestaurantTable t where t.area=?1 and t.status<>?2",
                                area,
                                TableStatus.OUT_OF_SERVICE);
    }

    // A booking without a preferred area counts against the area of its assigned table.
    private boolean bookedIn(Reservation other, Area area) {
        if (other.getArea() != null) return other.getArea().getId().equals(area.getId());
        var assigned = assignment(other);
        return assigned != null && assigned.getTable().getArea().getId().equals(area.getId());
    }

    void replaceItems(Reservation r, Map<String, Object> input, boolean web) {
        var kept = new HashSet<String>();
        if (r.getId() != null)
            for (var old :
                    db.query(
                            ReservationItem.class,
                            "from ReservationItem i where i.reservation=?1",
                            r)) {
                kept.add(id(old.getMenuItem()));
                db.remove(old);
            }
        String field = web ? "items" : "preorder";
        try {
            for (var line : lines(input, field)) {
                var menu =
                        db.get(MenuItem.class, required(line, web ? "dishId" : "menuItemId", 100));
                if (!kept.contains(id(menu))
                        && (menu.getStatus() != MenuItemStatus.AVAILABLE
                                || !menu.getCategory().isVisible()))
                    throw ApiException.conflict("Có món đặt trước đã hết hoặc ngừng bán.");
                var quantity = number(line, "quantity");
                validateQuantity(quantity);
                var item = new ReservationItem();
                item.setReservation(r);
                item.setMenuItem(menu);
                item.setQuantity(quantity);
                item.setUnitPrice(menu.getPrice());
                if (text(line, "note").length() > 1000) throw invalid("Ghi chú tối đa 1000 ký tự.");
                item.setNote(text(line, "note"));
                db.save(item);
            }
        } catch (ApiException e) {
            if (e.getStatus() == org.springframework.http.HttpStatus.BAD_REQUEST) {
                throw invalid(field, e.getMessage());
            }
            throw e;
        }
    }

    @Override
    public Map<String, Object> lookup(Map<String, Object> input) {
        return publicView(find(input));
    }

    @Override
    public Map<String, Object> cancelPublic(Map<String, Object> input) {
        return cancelByGuest(find(input), required(input, "reason", 1000));
    }

    @Override
    public Map<String, Object> cancelByGuest(Reservation r, String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 1000)
            throw invalid("reason", "Vui lòng nhập lý do hủy (tối đa 1000 ký tự).");
        command("cancel", map("id", id(r), "reason", reason.trim()), null);
        var s = db.lock();
        s.setRevision(s.getRevision() + 1);
        db.flush();
        return publicView(r);
    }

    static final java.util.regex.Pattern BOOKING_CODE =
            java.util.regex.Pattern.compile("(?i)RS-\\d{6}-\\d{3,}");
    static final int SEARCH_LIMIT = 20;

    // Anyone may search, so a result never carries the phone, email, note or full name, and a
    // phone search hides the booking codes: the codes, with the phone, are what the old cancel
    // endpoint trusts. Changing or cancelling from here always goes through the emailed code.
    @Override
    public Map<String, Object> search(Map<String, Object> input) {
        var s = db.lock();
        String query = required(input, "query", 40).trim();
        boolean byCode = BOOKING_CODE.matcher(query).matches();
        List<Reservation> found;
        if (byCode) {
            found =
                    db.query(
                            Reservation.class,
                            "from Reservation r where upper(r.code)=?1",
                            query.toUpperCase());
        } else {
            String phone = normalizePhone(query);
            if (!phone.matches("\\+?[0-9]{8,15}"))
                throw invalid("query", "Nhập mã đặt bàn (ví dụ RS-131226-001) hoặc số điện thoại.");
            found =
                    db.query(
                            Reservation.class,
                            "from Reservation r where r.phone in ?1",
                            phoneVariants(phone));
        }
        var now = Instant.now();
        var zone = ZoneId.of(s.getTimezone());
        // Upcoming bookings first, nearest first; then past ones, most recent first.
        var sorted =
                found.stream()
                        .sorted(
                                Comparator.comparing(
                                                (Reservation r) -> r.getStartsAt().isBefore(now))
                                        .thenComparing(
                                                (a, b) ->
                                                        a.getStartsAt().isBefore(now)
                                                                ? b.getStartsAt()
                                                                        .compareTo(a.getStartsAt())
                                                                : a.getStartsAt()
                                                                        .compareTo(
                                                                                b.getStartsAt())))
                        .limit(SEARCH_LIMIT)
                        .map(r -> searchView(r, byCode, now, zone))
                        .toList();
        return map("byCode", byCode, "results", sorted);
    }

    private Map<String, Object> searchView(
            Reservation r, boolean showCode, Instant now, ZoneId zone) {
        var local = r.getStartsAt().atZone(zone);
        String blocked = null;
        try {
            requireGuestChangeAllowed(r);
            if (r.getEmail() == null || r.getEmail().isBlank())
                blocked = "Lịch không có email, vui lòng gọi nhà hàng để đổi.";
        } catch (ApiException e) {
            blocked = e.getMessage();
        }
        boolean upcoming = r.getStartsAt().isAfter(now);
        boolean open =
                r.getStatus() == Reservation.Status.PENDING
                        || r.getStatus() == Reservation.Status.CONFIRMED;
        var items =
                db
                        .query(
                                ReservationItem.class,
                                "from ReservationItem i join fetch i.menuItem where"
                                        + " i.reservation=?1",
                                r)
                        .stream()
                        .map(
                                i ->
                                        map(
                                                "name",
                                                i.getMenuItem().getName(),
                                                "quantity",
                                                i.getQuantity()))
                        .toList();
        return map(
                "ref",
                id(r),
                "code",
                showCode ? r.getCode() : maskedCode(r.getCode()),
                "status",
                r.getStatus(),
                "date",
                local.toLocalDate(),
                "time",
                local.toLocalTime().toString(),
                "guests",
                r.getGuestCount(),
                "areaName",
                r.areaName(),
                "name",
                maskedName(r.getCustomerName()),
                "items",
                items,
                "depositAmount",
                r.getDepositAmount(),
                "depositPaid",
                paidDeposit(r),
                "depositReceived",
                r.depositReceived(),
                // Still owed: the whole deposit before paying, or a top-up for dishes added later.
                "depositShortfall",
                r.depositShortfall(),
                // Set once reception approved and asked for the deposit; null once nothing is owed.
                "depositDueAt",
                r.depositShortfall().signum() > 0 ? r.getDepositDueAt() : null,
                "depositUrl",
                r.livePayosPayment() == null ? null : r.livePayosPayment().getCheckoutUrl(),
                "upcoming",
                upcoming,
                "changeable",
                upcoming && blocked == null,
                "changeBlockedReason",
                upcoming ? blocked : "Lịch đã qua, không đổi được.",
                "cancellable",
                upcoming && open);
    }

    static String maskedCode(String code) {
        int cut = code.lastIndexOf('-');
        return cut < 0 ? "***" : code.substring(0, cut + 1) + "***";
    }

    /**
     * "Lê Minh Khoa" shown as "L. M. Khoa": enough for the guest to recognise, little to others.
     */
    static String maskedName(String name) {
        var words = name.trim().split("\\s+");
        var out = new ArrayList<String>();
        for (int i = 0; i < words.length; i++)
            out.add(i == words.length - 1 ? words[i] : words[i].charAt(0) + ".");
        return String.join(" ", out);
    }

    @Override
    public Reservation findForChange(Map<String, Object> input) {
        if (!text(input, "ref").isEmpty()) {
            try {
                return db.get(Reservation.class, text(input, "ref"));
            } catch (RuntimeException e) {
                throw new ApiException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Không tìm thấy lịch đặt.");
            }
        }
        if (!text(input, "code").isEmpty()) return find(input);
        var s = db.lock();
        String phone = phone(input);
        Instant start;
        try {
            start =
                    LocalDateTime.parse(
                                    required(input, "date", 10) + "T" + required(input, "time", 5))
                            .atZone(ZoneId.of(s.getTimezone()))
                            .toInstant();
        } catch (DateTimeException e) {
            throw invalid("time", "Ngày giờ đặt bàn không hợp lệ.");
        }
        int duration =
                input.containsKey("durationMinutes")
                        ? integer(input, "durationMinutes", 15, 720)
                        : SITTING_MINUTES;
        return db
                .query(
                        Reservation.class,
                        "from Reservation o where o.phone in ?1 and o.status in ?2 and o.startsAt<?3"
                                + " and o.endsAt>?4 order by o.startsAt",
                        phoneVariants(phone),
                        ACTIVE,
                        start.plusSeconds(duration * 60L),
                        start)
                .stream()
                .findFirst()
                .orElseThrow(
                        () ->
                                new ApiException(
                                        org.springframework.http.HttpStatus.NOT_FOUND,
                                        "Không tìm thấy lịch đặt trùng giờ của số điện thoại"
                                                + " này."));
    }

    @Override
    public void requireGuestChangeAllowed(Reservation r) {
        if (r.getStatus() != Reservation.Status.PENDING
                && r.getStatus() != Reservation.Status.CONFIRMED)
            throw ApiException.conflict(
                    "Lịch này không còn đổi được (đã đón khách, đã hủy hoặc đã qua giờ).");
        if (r.getStartsAt()
                .isBefore(Instant.now().plus(Duration.ofHours(GUEST_CHANGE_CUTOFF_HOURS))))
            throw ApiException.conflict(
                    "Chỉ đổi thông tin online trước giờ hẹn ít nhất "
                            + GUEST_CHANGE_CUTOFF_HOURS
                            + " giờ. Vui lòng gọi nhà hàng.");
        if (guestChanges(r) >= GUEST_CHANGE_LIMIT)
            throw ApiException.conflict(
                    "Lịch này đã đổi "
                            + GUEST_CHANGE_LIMIT
                            + " lần, không đổi online thêm được. Vui lòng gọi nhà hàng.");
    }

    private int guestChanges(Reservation r) {
        return db.query(
                        AuditLog.class,
                        "from AuditLog h where h.targetId=?1 and h.action=?2",
                        r.getId(),
                        GUEST_CHANGE)
                .size();
    }

    // What a guest may change on their own: everything but the phone while the booking is pending
    // and unpaid; after a deposit only the time on the same day, guests, note, name and email; once
    // confirmed the preorder is fixed (the kitchen plans around it). A moved confirmed booking is
    // seated again, or goes back to reception when no table fits.
    @Override
    public Map<String, Object> changePublic(Reservation r, Map<String, Object> input) {
        var s = db.lock();
        requireGuestChangeAllowed(r);
        var zone = ZoneId.of(s.getTimezone());
        boolean paid = paidDeposit(r);
        boolean pending = r.getStatus() == Reservation.Status.PENDING;
        var oldStart = r.getStartsAt();
        int oldGuests = r.getGuestCount();
        var oldArea = r.getArea();
        String oldAreaName = r.areaName(),
                oldNote = r.getNote(),
                oldName = r.getCustomerName(),
                oldEmail = r.getEmail(),
                oldItems = itemsSummary(r);
        var in = new HashMap<>(input);
        in.put("phone", r.getPhone());
        in.remove("startsAt");
        // Checked before anything on the booking changes.
        if (paid && !text(in, "date").equals(oldStart.atZone(zone).toLocalDate().toString()))
            throw invalid("date", "Lịch đã trả cọc chỉ đổi được giờ trong cùng ngày.");
        if (paid && !text(in, "areaId").equals(Objects.toString(id(oldArea), "")))
            throw invalid("areaId", "Lịch đã trả cọc không đổi được khu.");
        if (!pending || paid) requireSameWebItems(r, in);
        fill(r, in, true);
        var others = overlappingSamePhone(r).stream().filter(o -> !o.equals(r)).toList();
        if (!others.isEmpty()) throw duplicateConflict(others.getFirst());
        if (pending && !paid) {
            replaceItems(r, in, true);
            db.flush();
            recalculateDeposit(r, oldStart);
        }

        var changes = new ArrayList<String>();
        var stamp = java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");
        if (!oldStart.equals(r.getStartsAt()))
            changes.add(
                    oldStart.atZone(zone).format(stamp)
                            + " → "
                            + r.getStartsAt().atZone(zone).format(stamp));
        if (oldGuests != r.getGuestCount())
            changes.add(oldGuests + " → " + r.getGuestCount() + " khách");
        if (!Objects.equals(id(oldArea), id(r.getArea())))
            changes.add("khu " + oldAreaName + " → " + r.areaName());
        String items = itemsSummary(r);
        if (!items.equals(oldItems))
            changes.add("món: " + (items.isEmpty() ? "bỏ hết món đặt trước" : items));
        if (!Objects.equals(oldNote, r.getNote())) changes.add("ghi chú mới");
        if (!Objects.equals(oldName, r.getCustomerName()))
            changes.add("tên " + oldName + " → " + r.getCustomerName());
        if (!Objects.equals(oldEmail, r.getEmail())) changes.add("email mới");
        if (changes.isEmpty()) throw ApiException.conflict("Bạn chưa thay đổi thông tin nào.");

        boolean moved =
                !oldStart.equals(r.getStartsAt())
                        || oldGuests != r.getGuestCount()
                        || !Objects.equals(id(oldArea), id(r.getArea()));
        boolean reseat = moved && !assignments(r).isEmpty();
        if (reseat) {
            assignments(r).forEach(db::remove);
            db.flush();
        }
        if (reseat && r.getStatus() == Reservation.Status.CONFIRMED) {
            try {
                autoAssign(r);
            } catch (ApiException e) {
                r.setStatus(Reservation.Status.PENDING);
                changes.add("chờ lễ tân xếp lại bàn");
            }
        }
        if (r.getDepositAmount() != null && r.awaitingDeposit() && !depositNotRequested(r))
            openOnlineDepositLink(r, s);

        String summary = String.join(" · ", changes);
        history(r, null, GUEST_CHANGE, "Khách đổi: " + summary);
        service.notify(
                Role.RECEPTIONIST,
                "RESERVATION_CHANGED",
                "Khách đổi thông tin lịch đặt",
                r.getCode() + " · " + r.getCustomerName() + " · " + summary,
                id(r));
        mailer.send(
                r,
                "Lịch đặt bàn đã được thay đổi",
                "Lịch đặt bàn của bạn vừa được thay đổi ("
                        + summary
                        + "). Nếu không phải bạn thực hiện, vui lòng liên hệ nhà hàng ngay.");
        s.setRevision(s.getRevision() + 1);
        db.flush();
        return publicView(r);
    }

    private String itemsSummary(Reservation r) {
        if (r.getId() == null) return "";
        return String.join(
                ", ",
                db
                        .query(
                                ReservationItem.class,
                                "from ReservationItem i join fetch i.menuItem where"
                                        + " i.reservation=?1 order by i.menuItem.name",
                                r)
                        .stream()
                        .map(
                                i ->
                                        i.getMenuItem().getName()
                                                + " x"
                                                + i.getQuantity()
                                                        .stripTrailingZeros()
                                                        .toPlainString())
                        .toList());
    }

    private void requireSameWebItems(Reservation r, Map<String, Object> input) {
        var wanted = new HashMap<String, BigDecimal>();
        for (var line : lines(input, "items")) {
            var quantity = number(line, "quantity");
            validateQuantity(quantity);
            wanted.merge(required(line, "dishId", 100), quantity, BigDecimal::add);
        }
        var current = new HashMap<String, BigDecimal>();
        for (var i :
                db.query(ReservationItem.class, "from ReservationItem i where i.reservation=?1", r))
            current.merge(id(i.getMenuItem()), i.getQuantity(), BigDecimal::add);
        boolean same =
                wanted.keySet().equals(current.keySet())
                        && wanted.entrySet().stream()
                                .allMatch(
                                        e -> e.getValue().compareTo(current.get(e.getKey())) == 0);
        if (!same)
            throw invalid(
                    "items",
                    "Lịch đã xác nhận hoặc đã cọc không đổi được món đặt trước online. Muốn đổi món"
                            + " vui lòng gọi nhà hàng.");
    }

    Reservation find(Map<String, Object> input) {
        db.lock();
        String code = required(input, "code", 30), phone = phone(input);
        var phones = phoneVariants(phone);
        return db
                .query(
                        Reservation.class,
                        "from Reservation r where upper(r.code)=?1 and r.phone in ?2",
                        code.toUpperCase(),
                        phones)
                .stream()
                .findFirst()
                .orElseThrow(
                        () ->
                                new ApiException(
                                        org.springframework.http.HttpStatus.NOT_FOUND,
                                        "Không tìm thấy lịch đặt. Kiểm tra lại mã và số điện"
                                                + " thoại."));
    }

    @Override
    public int expireNoShows() {
        var s = db.lock();
        var now = Instant.now();
        var late =
                db.query(
                        Reservation.class,
                        "from Reservation r where r.status=?1 and r.startsAt<=?2",
                        Reservation.Status.CONFIRMED,
                        now.minusSeconds(s.getNoShowMinutes() * 60L));
        for (var r : late) {
            command("no-show", map("id", id(r)), null);
            service.notify(
                    Role.RECEPTIONIST,
                    "AUTO_NO_SHOW",
                    "Tự động đánh dấu không đến",
                    r.getCode() + " · " + r.getCustomerName(),
                    id(r));
        }
        // A PENDING booking nobody confirmed would otherwise hold its table forever. Ones with a
        // deposit follow the deposit flow (unpaid) or are left to reception (paid, no table yet).
        var stale =
                db.query(
                        Reservation.class,
                        "from Reservation r where r.status=?1 and r.depositAmount is null and"
                                + " r.startsAt<=?2",
                        Reservation.Status.PENDING,
                        now.minusSeconds(s.getNoShowMinutes() * 60L));
        for (var r : stale)
            command("cancel", map("id", id(r), "reason", "Quá giờ chưa xác nhận"), null);
        // Hold window: once a confirmed guest is later than tableHoldMinutes, the table is released
        // for others; the booking keeps waiting until no-show.
        int released = 0;
        if (s.getHoldMinutes() < s.getNoShowMinutes()) {
            for (var a :
                    db.query(
                            ReservationTable.class,
                            "from ReservationTable a where a.reservation.status=?1 and"
                                    + " a.reservation.startsAt<=?2",
                            Reservation.Status.CONFIRMED,
                            now.minusSeconds(s.getHoldMinutes() * 60L))) {
                var r = a.getReservation();
                db.remove(a);
                released++;
                history(
                        r,
                        null,
                        "hold-expired",
                        "Khách trễ quá "
                                + s.getHoldMinutes()
                                + " phút, đã trả bàn "
                                + a.getTable().getCode()
                                + ". Gán lại bàn khi khách đến.");
                service.notify(
                        Role.RECEPTIONIST,
                        "HOLD_EXPIRED",
                        "Đã trả bàn " + a.getTable().getCode(),
                        r.getCode()
                                + " · "
                                + r.getCustomerName()
                                + " trễ quá "
                                + s.getHoldMinutes()
                                + " phút",
                        id(r));
            }
        }
        int unpaid = cancelUnpaidDeposits(now);
        int seated = assignTablesBeforeArrival(now);
        int preorders = preorderNotices(now, s);
        int topUps = topUpsOverdue(now);
        if (!late.isEmpty()
                || !stale.isEmpty()
                || released > 0
                || unpaid > 0
                || seated > 0
                || preorders > 0
                || topUps > 0) s.setRevision(s.getRevision() + 1);
        return late.size() + stale.size() + released + unpaid + seated + preorders + topUps;
    }

    static final String PREORDER_FIRE = "preorder-fire";
    static final String PREORDER_WAITING = "preorder-waiting";

    // Each notice goes out once per booking; the audit row is the "already sent" mark.
    private List<Reservation> notYetNoticed(String action, String extra, Object... params) {
        var all = new Object[params.length + 1];
        System.arraycopy(params, 0, all, 0, params.length);
        all[params.length] = action;
        return db.query(
                Reservation.class,
                "from Reservation r where r.status=?1 and "
                        + extra
                        + " and not exists (select 1 from AuditLog h where h.targetType='RESERVATION'"
                        + " and h.targetId=r.id and h.action=?"
                        + (params.length + 1)
                        + ") order by r.startsAt",
                all);
    }

    // Kitchen is told when to start cooking a preorder; a dish that is ready for a guest who is
    // late is flagged to kitchen and reception.
    int preorderNotices(Instant now, RestaurantSettings s) {
        int sent = 0;
        var fire =
                notYetNoticed(
                        PREORDER_FIRE,
                        "r.startsAt<=?3 and exists (select 1 from ReservationItem i where"
                                + " i.reservation=r and i.status=?2)",
                        Reservation.Status.CONFIRMED,
                        ReservationItem.Status.WAITING,
                        now.plusSeconds(s.getPreorderLeadMinutes() * 60L));
        for (var r : fire) {
            var codes = assignments(r).stream().map(a -> a.getTable().getCode()).toList();
            var local = r.getStartsAt().atZone(ZoneId.of(s.getTimezone()));
            history(r, null, PREORDER_FIRE, "Đến giờ làm món đặt trước.");
            service.notify(
                    Role.KITCHEN,
                    "PREORDER_FIRE",
                    "Đến giờ làm món đặt trước",
                    r.getCode()
                            + (codes.isEmpty() ? "" : " · bàn " + String.join(", ", codes))
                            + " · "
                            + local.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")),
                    id(r));
            sent++;
        }
        var waiting =
                notYetNoticed(
                        PREORDER_WAITING,
                        "r.startsAt<=?3 and exists (select 1 from ReservationItem i where"
                                + " i.reservation=r and i.status=?2)",
                        Reservation.Status.CONFIRMED,
                        ReservationItem.Status.READY,
                        now.minusSeconds(s.getHoldMinutes() * 60L));
        for (var r : waiting) {
            history(r, null, PREORDER_WAITING, "Món đặt trước đang chờ khách trễ.");
            for (var role : List.of(Role.KITCHEN, Role.RECEPTIONIST))
                service.notify(
                        role,
                        "PREORDER_WAITING",
                        "Món đặt trước đang chờ khách trễ",
                        r.getCode() + " · " + r.getCustomerName(),
                        id(r));
            sent++;
        }
        return sent;
    }

    // Runs every minute: a booking still without a table gets the first table that frees up, and
    // reception is warned once when the window opens.
    int assignTablesBeforeArrival(Instant now) {
        var upcoming =
                db.query(
                        Reservation.class,
                        "from Reservation r where r.status in ?1 and r.startsAt>?2 and"
                                + " r.startsAt<=?3 and not exists (select 1 from ReservationTable"
                                + " a where a.reservation=r) order by r.startsAt, r.createdAt",
                        List.of(Reservation.Status.PENDING, Reservation.Status.CONFIRMED),
                        now,
                        now.plusSeconds(NO_TABLE_WARNING_MINUTES * 60L));
        int assigned = 0;
        for (var r : upcoming) {
            if (r.getStatus() == Reservation.Status.PENDING && r.awaitingDeposit()) continue;
            try {
                autoAssign(r);
            } catch (ApiException e) {
                warnNoTable(r);
                continue;
            }
            assigned++;
            var codes = assignments(r).stream().map(a -> a.getTable().getCode()).toList();
            history(r, null, "auto-assign", "Tự xếp bàn trống " + String.join(", ", codes));
            service.notify(
                    Role.RECEPTIONIST,
                    "TABLE_AUTO_ASSIGNED",
                    "Đã xếp bàn " + String.join(", ", codes),
                    r.getCode() + " · " + r.getCustomerName(),
                    id(r));
        }
        return assigned;
    }

    private void warnNoTable(Reservation r) {
        boolean warned =
                !db.query(
                                AuditLog.class,
                                "from AuditLog h where h.targetType='RESERVATION' and"
                                        + " h.targetId=?1 and h.action=?2",
                                r.getId(),
                                NO_TABLE_WARNING)
                        .isEmpty();
        if (warned) return;
        history(r, null, NO_TABLE_WARNING, "Sắp đến giờ hẹn nhưng chưa có bàn trống.");
        service.notify(
                Role.RECEPTIONIST,
                "NO_TABLE_SOON",
                "Sắp đến giờ hẹn nhưng chưa có bàn",
                r.getCode() + " · " + r.getCustomerName() + " · hệ thống sẽ xếp bàn trống đầu tiên",
                id(r));
    }

    @Override
    public boolean confirmAfterDeposit(Reservation r) {
        if (r.getStatus() == Reservation.Status.CONFIRMED
                && r.getDepositAmount() != null
                && r.depositShortfall().signum() == 0) {
            history(r, null, "deposit-top-up-paid", "Đã nhận đủ cọc bổ sung.");
            service.notify(
                    Role.RECEPTIONIST,
                    "DEPOSIT_TOP_UP_PAID",
                    "Đã nhận đủ cọc bổ sung",
                    r.getCode() + " · " + r.getCustomerName(),
                    id(r));
            return false;
        }
        if (r.getStatus() != Reservation.Status.PENDING || r.awaitingDeposit()) return false;
        if (assignment(r) == null) {
            try {
                autoAssign(r);
            } catch (ApiException e) {
                service.notify(
                        Role.RECEPTIONIST,
                        "DEPOSIT_PAID_NO_TABLE",
                        "Đã nhận cọc nhưng chưa xếp được bàn",
                        r.getCode() + " · " + r.getCustomerName(),
                        id(r));
                return false;
            }
        }
        command("confirm", map("id", id(r)), null);
        return true;
    }

    // Policy: a paid deposit is never refunded, whether the booking is cancelled or a no-show.
    static String depositNote(Reservation r) {
        if (!paidDeposit(r)) return "";
        return " Theo chính sách đặt cọc, tiền cọc "
                + ReservationMailer.money(r.depositReceived())
                + " không được hoàn lại.";
    }

    // The deposit rides on the first table's bill; later tables of the same booking stay clear.
    void attachDepositToBill(Reservation r, Bill bill) {
        for (var p : r.getPayments()) {
            if (p.getBill() == null && p.getStatus() == Payment.Status.COMPLETED) p.setBill(bill);
        }
    }

    // Any deposit money received; a confirmed booking may still owe a top-up on top of it.
    static boolean paidDeposit(Reservation r) {
        return r.depositReceived().signum() > 0;
    }

    int cancelUnpaidDeposits(Instant now) {
        var expired =
                db.query(
                        Reservation.class,
                        "from Reservation r where r.status=?1 and r.depositAmount is not null"
                                + " and r.depositDueAt<=?2 and not exists (select 1 from Payment p"
                                + " where p.reservation=r and p.status=?3)",
                        Reservation.Status.PENDING,
                        now,
                        Payment.Status.COMPLETED);
        int cancelled = 0;
        for (var r : expired) {
            if (paidAccordingToPayos(r)) continue;
            // Cancel the link first so the guest cannot pay a booking that is already gone.
            links.cancelDepositLink(r, "Quá hạn thu cọc");
            command("cancel", map("id", id(r), "reason", "Quá hạn chuyển tiền cọc"), null);
            service.notify(
                    Role.RECEPTIONIST,
                    "DEPOSIT_EXPIRED",
                    "Hủy lịch do chưa nhận cọc",
                    r.getCode() + " · " + r.getCustomerName(),
                    id(r));
            cancelled++;
        }
        return cancelled;
    }

    // The webhook may have been lost: ask payOS before cancelling, and if it was paid, confirm.
    // If payOS cannot be reached the booking is kept for the next run rather than cancelled blind.
    private boolean paidAccordingToPayos(Reservation r) {
        for (var p : List.copyOf(r.getPayments())) {
            if (p.getMethod() != Payment.Method.PAYOS || p.getStatus() != Payment.Status.PENDING)
                continue;
            try {
                var outcome = payosPayments.getObject().refresh(p);
                if (outcome == PayosPayments.Outcome.COMPLETED
                        || outcome == PayosPayments.Outcome.ALREADY_COMPLETED) return true;
            } catch (ApiException e) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void assign(Reservation r, String tableId) {
        assign(r, List.of(tableId));
    }

    @Override
    public void assign(Reservation r, List<String> tableIds) {
        var tables =
                tableIds.stream()
                        .distinct()
                        .map(tableId -> db.get(RestaurantTable.class, tableId))
                        .toList();
        int guests = r.getActualGuests() == null ? r.getGuestCount() : r.getActualGuests();
        for (var table : tables) {
            if ((r.getArea() != null && !id(table.getArea()).equals(id(r.getArea())))
                    || !table.getArea().isActive()
                    || table.getStatus() == TableStatus.OUT_OF_SERVICE)
                throw ApiException.conflict(
                        "Bàn không phù hợp: khác khu vực, không đủ chỗ hoặc đang tạm ngưng.");
        }
        if (!fits(tables, guests))
            throw ApiException.conflict(
                    "Bàn không phù hợp: khác khu vực, không đủ chỗ hoặc đang tạm ngưng.");
        for (var table : tables) ensureFree(r, table, r.getStartsAt(), r.getEndsAt());
        if (r.getId() != null)
            db.query(ReservationTable.class, "from ReservationTable a where a.reservation=?1", r)
                    .forEach(db::remove);
        db.flush();
        for (var table : tables) {
            var a = new ReservationTable();
            a.setReservation(r);
            a.setTable(table);
            db.save(a);
        }
    }

    // One table must seat everyone; several tables must together seat everyone, one guest each at
    // least.
    static boolean fits(List<RestaurantTable> tables, int guests) {
        int capacity = tables.stream().mapToInt(RestaurantTable::getCapacity).sum();
        return tables.size() == 1
                ? capacity >= guests
                : !tables.isEmpty() && capacity >= guests && guests >= tables.size();
    }

    void ensureFree(Reservation r, RestaurantTable table, Instant start, Instant end) {
        if (clashes(r, table, start, end))
            throw ApiException.conflict("Bàn đã có lịch khác trùng khung giờ này.");
    }

    // A table is also busy while guests sit at it (open session) or it is still being cleaned,
    // until one sitting plus the buffer from now; later bookings are not affected.
    private boolean occupied(RestaurantTable table, Instant start) {
        long buffer = db.lock().getBufferMinutes() * 60L;
        var freeAt = Instant.now().plusSeconds(SITTING_MINUTES * 60L + buffer);
        if (!start.isBefore(freeAt)) return false;
        return table.getStatus() == TableStatus.CLEANING || hasOpenSession(table);
    }

    private boolean clashes(Reservation r, RestaurantTable table, Instant start, Instant end) {
        long buffer = db.lock().getBufferMinutes() * 60L;
        return db
                .query(
                        ReservationTable.class,
                        "from ReservationTable a where a.table=?1 and a.reservation.status"
                                + " in ?2 and a.reservation.startsAt<?3 and"
                                + " a.reservation.endsAt>?4",
                        table,
                        ACTIVE,
                        end.plusSeconds(buffer),
                        start.minusSeconds(buffer))
                .stream()
                .anyMatch(a -> !a.getReservation().equals(r));
    }

    private boolean unavailable(Reservation r, RestaurantTable table, Instant start, Instant end) {
        return clashes(r, table, start, end) || occupied(table, start);
    }

    // The smallest single table that seats everyone; otherwise the fewest free tables of one area.
    void autoAssign(Reservation r) {
        int guests = r.getGuestCount();
        var candidates =
                r.getArea() == null
                        ? db.query(
                                RestaurantTable.class,
                                "from RestaurantTable t where t.area.active = true and"
                                        + " t.status<>?1 order by t.capacity, t.code",
                                TableStatus.OUT_OF_SERVICE)
                        : db.query(
                                RestaurantTable.class,
                                "from RestaurantTable t where t.area=?1 and t.area.active = true"
                                        + " and t.status<>?2 order by t.capacity, t.code",
                                r.getArea(),
                                TableStatus.OUT_OF_SERVICE);
        var free =
                candidates.stream()
                        .filter(t -> !unavailable(r, t, r.getStartsAt(), r.getEndsAt()))
                        .toList();
        var single = free.stream().filter(t -> t.getCapacity() >= guests).findFirst();
        if (single.isPresent()) {
            assign(r, id(single.get()));
            return;
        }
        var combined = combineTables(free, guests);
        if (combined.isEmpty())
            throw ApiException.conflict("Không còn bàn trống đủ chỗ trong khung giờ này.");
        assign(r, combined.stream().map(t -> id(t)).toList());
        String codes = String.join(", ", combined.stream().map(RestaurantTable::getCode).toList());
        history(r, null, "assign", "Tự ghép bàn " + codes + ", cần kiểm tra vị trí bàn.");
        service.notify(
                Role.RECEPTIONIST,
                "TABLES_COMBINED",
                "Đã tự ghép bàn cho đoàn",
                r.getCode() + " · " + guests + " khách · " + codes,
                id(r));
    }

    // Largest tables first per area; picks the area needing fewest tables, then fewest spare seats.
    static List<RestaurantTable> combineTables(List<RestaurantTable> free, int guests) {
        List<RestaurantTable> best = List.of();
        int bestSpare = Integer.MAX_VALUE;
        var byArea = new LinkedHashMap<UUID, List<RestaurantTable>>();
        for (var t : free)
            byArea.computeIfAbsent(t.getArea().getId(), k -> new ArrayList<>()).add(t);
        for (var tables : byArea.values()) {
            var picked = new ArrayList<RestaurantTable>();
            int seats = 0;
            for (var t : tables.reversed()) {
                if (seats >= guests) break;
                picked.add(t);
                seats += t.getCapacity();
            }
            if (seats < guests) continue;
            int spare = seats - guests;
            boolean better =
                    best.isEmpty()
                            || picked.size() < best.size()
                            || (picked.size() == best.size() && spare < bestSpare);
            if (better) {
                best = picked;
                bestSpare = spare;
            }
        }
        return best;
    }

    static final List<Reservation.Status> ACTIVE =
            List.of(
                    Reservation.Status.PENDING,
                    Reservation.Status.CONFIRMED,
                    Reservation.Status.ARRIVED,
                    Reservation.Status.SEATED);

    @Override
    public boolean active(Reservation r) {
        return ACTIVE.contains(r.getStatus());
    }

    @Override
    public void command(String type, Map<String, Object> c, Employee actor) {
        var r = db.get(Reservation.class, required(c, "id", 100));
        // A booking reception made is already CONFIRMED (confirmStaffBooking): confirming it again
        // from a screen that has not refreshed yet changes nothing.
        if ("confirm".equals(type) && r.getStatus() == Reservation.Status.CONFIRMED) return;
        switch (type) {
            case "edit" -> {
                require(r, Reservation.Status.PENDING, Reservation.Status.CONFIRMED);
                var input = object(c, "input");
                boolean confirmed = r.getStatus() == Reservation.Status.CONFIRMED;
                var oldStart = r.getStartsAt();
                fill(r, input, false);
                if (confirmed) addToConfirmedPreorder(r, input, actor);
                else {
                    replaceItems(r, input, false);
                    recalculateDeposit(r, oldStart);
                }
                var tableIds = tableIds(input);
                if (!tableIds.isEmpty()) assign(r, tableIds);
                else if (r.getStatus() == Reservation.Status.CONFIRMED)
                    throw ApiException.conflict("Lịch đã xác nhận phải giữ một bàn. Hãy chọn bàn.");
                else
                    db.query(
                                    ReservationTable.class,
                                    "from ReservationTable a where a.reservation=?1",
                                    r)
                            .forEach(db::remove);
            }
            case "assign", "reservation.move" -> {
                // Tables are assigned before the guest arrives; check-in opens sessions on them.
                require(r, Reservation.Status.PENDING, Reservation.Status.CONFIRMED);
                var tableIds = tableIds(c);
                if (tableIds.isEmpty()) throw invalid("tableId", "Chọn bàn cho lịch đặt.");
                assign(r, tableIds);
            }
            case "confirm" -> {
                require(r, Reservation.Status.PENDING);
                if (depositNotRequested(r)) {
                    // Approving a web preorder: hold a table, then ask for the deposit by mail.
                    // The booking stays PENDING; the paid deposit confirms it
                    // (confirmAfterDeposit).
                    if (assignment(r) == null) autoAssign(r);
                    requestDeposit(r, actor);
                    type = "deposit-request";
                } else {
                    if (r.awaitingDeposit())
                        throw ApiException.conflict(
                                "Khách chưa chuyển tiền cọc, chưa thể xác nhận.");
                    if (assignment(r) == null) autoAssign(r);
                    r.setStatus(Reservation.Status.CONFIRMED);
                    mailer.send(r, "Đặt bàn đã được xác nhận", confirmedText(r));
                }
            }
            case "reject" -> {
                require(r, Reservation.Status.PENDING);
                // The guest kept their side; refusing after taking the money needs a manager.
                if (paidDeposit(r))
                    throw ApiException.conflict(
                            "Đơn đã nhận cọc, không thể từ chối. Hãy xếp bàn hoặc nhờ quản lý"
                                    + " duyệt.");
                required(c, "reason", 1000);
                dropPreorder(r);
                r.setStatus(Reservation.Status.REJECTED);
                mailer.send(
                        r,
                        "Đặt bàn không thành công",
                        "Rất tiếc, nhà hàng không thể nhận lịch đặt bàn này. Lý do: "
                                + text(c, "reason")
                                + depositNote(r));
            }
            case "cancel" -> {
                require(r, Reservation.Status.PENDING, Reservation.Status.CONFIRMED);
                required(c, "reason", 1000);
                // Staff never cancel alone: the guest may already have paid a deposit that is not
                // refunded. A manager decides; the guest and the system cancel directly.
                if (actor != null && actor.getRole() == Role.RECEPTIONIST) {
                    requestCancel(r, text(c, "reason"), actor);
                    return;
                }
                dropPreorder(r);
                r.setStatus(Reservation.Status.CANCELLED);
                if (actor == null)
                    service.notify(
                            Role.RECEPTIONIST,
                            "RESERVATION_CANCELLED",
                            "Khách hủy đặt bàn",
                            r.getCode() + " · " + text(c, "reason"),
                            id(r));
                mailer.send(
                        r,
                        "Đặt bàn đã bị hủy",
                        "Lịch đặt bàn của bạn đã được hủy. Lý do: "
                                + text(c, "reason")
                                + depositNote(r));
                if (paidDeposit(r)) history(r, actor, "deposit", "Không hoàn cọc");
            }
            case "no-show" -> {
                require(r, Reservation.Status.CONFIRMED);
                if (Instant.now()
                        .isBefore(r.getStartsAt().plusSeconds(db.lock().getNoShowMinutes() * 60L)))
                    throw ApiException.conflict(
                            "Chưa hết thời gian chờ khách, chưa thể đánh dấu không đến.");
                dropPreorder(r);
                r.setStatus(Reservation.Status.NO_SHOW);
            }
            case "check-in" -> {
                require(r, Reservation.Status.CONFIRMED);
                int early = db.lock().getEarlyCheckInMinutes();
                if (Instant.now().isBefore(r.getStartsAt().minusSeconds(early * 60L)))
                    throw ApiException.conflict(
                            "Chỉ nhận khách sớm tối đa " + early + " phút trước giờ hẹn.");
                int guests = integer(c, "actualGuests", 1, 200);
                openSessionsOnAssignedTables(r, guests, actor);
                r.setActualGuests(guests);
                r.setArrivedAt(Instant.now());
                r.setStatus(Reservation.Status.SEATED);
            }
            case "deposit-link" -> {
                requireDepositDue(r);
                var link = links.ensureDepositLink(r, actor);
                // mail: true sends the guest the link (with its QR) again by email.
                if (Boolean.TRUE.equals(c.get("mail"))) {
                    if (r.getEmail() == null || r.getEmail().isBlank())
                        throw invalid("email", "Lịch này chưa có email của khách.");
                    mailDepositLink(r, link);
                    type = "deposit-mail";
                }
            }
            case "deposit-cash" -> {
                requireDepositDue(r);
                // Cash must reach the cashier, never the front desk; the link is dropped so the
                // guest cannot also pay by transfer and pay twice.
                links.cancelDepositLink(r, "Chuyển thu ngân thu tiền mặt");
                var handedAt = Instant.now();
                r.setDepositCashRequestedAt(handedAt);
                var minDue = handedAt.plus(Duration.ofMinutes(CASH_HANDOVER_MINUTES));
                if (r.getDepositDueAt() == null || r.getDepositDueAt().isBefore(minDue))
                    r.setDepositDueAt(minDue);
            }
            default -> throw invalid("Thao tác không được hỗ trợ.");
        }
        String label = HISTORY_LABELS.getOrDefault(type, type);
        history(
                r,
                actor,
                type,
                text(c, "reason").isEmpty() ? label : label + ": " + text(c, "reason"));
    }

    private void requestCancel(Reservation r, String reason, Employee actor) {
        if (approvals.existsByTypeAndTargetIdAndStatus(
                ApprovalRequest.Type.RESERVATION, r.getId(), ApprovalRequest.Status.PENDING))
            throw ApiException.conflict("Đã có yêu cầu hủy đang chờ quản lý duyệt.");
        var request =
                billing.request(
                        ApprovalRequest.Type.RESERVATION,
                        "RESERVATION",
                        r.getId(),
                        paidDeposit(r) ? r.depositReceived() : null,
                        reason,
                        actor);
        service.notify(
                Role.MANAGER,
                "RESERVATION_CANCEL_REQUEST",
                "Lễ tân xin hủy đặt bàn",
                r.getCode() + " · " + reason + (paidDeposit(r) ? " · khách đã cọc" : ""),
                id(request));
        history(r, actor, "cancel-request", "Xin hủy, chờ quản lý duyệt: " + reason);
    }

    @Override
    public void cancelApproved(Reservation r, String reason, Employee manager) {
        if (r.getStatus() != Reservation.Status.PENDING
                && r.getStatus() != Reservation.Status.CONFIRMED)
            throw ApiException.conflict("Đặt bàn không còn ở trạng thái hủy được.");
        // Same path as a guest cancelling, so dishes, email and the deposit note stay in one place.
        command("cancel", map("id", id(r), "reason", reason), null);
        history(r, manager, "cancel-approved", "Quản lý duyệt hủy: " + reason);
    }

    // Check-in: one session per assigned table, all sharing ONE bill; the deposit rides on that
    // bill. Guests are split by capacity, at least one per table. Sessions have no waiter until
    // the area waiter accepts them.
    private void openSessionsOnAssignedTables(Reservation r, int guests, Employee actor) {
        var tables = assignments(r).stream().map(ReservationTable::getTable).toList();
        if (tables.isEmpty())
            throw ApiException.conflict("Lịch đặt chưa có bàn. Hãy gán bàn trước khi đón khách.");
        if (!fits(tables, guests))
            throw ApiException.conflict(
                    "Bàn đã gán không đủ chỗ cho số khách thực tế. Hãy đổi bàn trước.");
        var now = Instant.now();
        for (var table : tables) {
            if (table.getStatus() != TableStatus.AVAILABLE)
                throw ApiException.conflict("Bàn đang có khách hoặc chưa sẵn sàng.");
            if (hasOpenSession(table))
                throw ApiException.conflict("Bàn đang có khách khác sử dụng.");
            ensureFree(r, table, now, now.plus(Duration.between(r.getStartsAt(), r.getEndsAt())));
        }
        var bill = opener.open(tables, guests, r, null, null);
        var firstSession = bill.getSessions().iterator().next();
        int ready = sendPreorder(r, firstSession, actor);
        for (var session : bill.getSessions())
            notifyAreaWaiters(
                    session.getTable(),
                    r,
                    session.getGuestCount(),
                    session,
                    session == firstSession ? ready : 0);
        attachDepositToBill(r, bill);
        billing.recalculate(bill);
    }

    // The preorder becomes round 1 on the first table, each dish keeping the kitchen's state, so
    // dishes are already cooking or ready when the guest sits. A multi-table booking carries it
    // on the first table only. Returns how many dishes are ready to carry.
    // shortcut: orders.waiter is NOT NULL, so the receptionist stands in until a waiter accepts
    // the table (WaiterServiceImpl.accept); drop that once the column may be null.
    private int sendPreorder(Reservation r, TableSession session, Employee actor) {
        var items =
                db.query(
                        ReservationItem.class,
                        "from ReservationItem i where i.reservation=?1 and i.status in ?2 order by"
                                + " i.createdAt, i.id",
                        r,
                        List.of(
                                ReservationItem.Status.WAITING,
                                ReservationItem.Status.PREPARING,
                                ReservationItem.Status.READY));
        if (items.isEmpty()) return 0;
        var now = Instant.now();
        var order = new Order();
        order.setSession(session);
        order.setWaiter(actor);
        order.setStatus(Order.Status.SUBMITTED);
        order.setRoundNumber(1);
        order.setSubmittedAt(now);
        db.save(order);
        int ready = 0;
        for (var p : items) {
            var line = new OrderItem();
            line.setOrder(order);
            line.setMenuItem(p.getMenuItem());
            line.setItemName(p.getMenuItem().getName());
            line.setUnit(p.getMenuItem().getPriceUnit().getValue());
            line.setQuantity(p.getQuantity());
            line.setUnitPrice(p.getUnitPrice());
            line.setNote(p.getNote() == null ? "" : p.getNote());
            line.setPreorder(p);
            line.setChef(p.getChef());
            line.setStartedAt(p.getStartedAt());
            line.setReadyAt(p.getReadyAt());
            line.setStatus(
                    switch (p.getStatus()) {
                        case READY -> OrderItem.Status.READY;
                        case PREPARING -> OrderItem.Status.PREPARING;
                        default -> OrderItem.Status.SUBMITTED;
                    });
            if (line.getStatus() == OrderItem.Status.READY) ready++;
            db.save(line);
        }
        return ready;
    }

    // A booking that is cancelled, rejected or no-show drops the dishes the kitchen has not
    // started; cooked ones stay (policy: the deposit is not refunded). The kitchen is told only if
    // the booking was already on its board (confirmed, due within the kitchen window).
    private void dropPreorder(Reservation r) {
        int dropped = 0;
        boolean cooking = false;
        for (var i :
                db.query(
                        ReservationItem.class,
                        "from ReservationItem i where i.reservation=?1",
                        r)) {
            if (i.getStatus() == ReservationItem.Status.WAITING) {
                i.setStatus(ReservationItem.Status.CANCELLED);
                dropped++;
            } else if (i.getStatus() == ReservationItem.Status.PREPARING
                    || i.getStatus() == ReservationItem.Status.READY) cooking = true;
        }
        boolean onBoard =
                r.getStatus() == Reservation.Status.CONFIRMED
                        && !r.getStartsAt()
                                .isAfter(
                                        Instant.now()
                                                .plusSeconds(
                                                        KitchenServiceImpl.PREORDER_WINDOW_HOURS
                                                                * 3600L));
        if (!onBoard || (dropped == 0 && !cooking)) return;
        service.notify(
                Role.KITCHEN,
                "PREORDER_CANCELLED",
                "Đơn đặt trước không còn",
                r.getCode()
                        + " · "
                        + r.getCustomerName()
                        + (dropped > 0 ? " · hủy " + dropped + " món chưa làm" : "")
                        + (cooking ? " · món đang làm hoặc đã xong giữ nguyên" : ""),
                id(r));
    }

    // Waiters of the table's area, plus floating waiters (no area) who may accept any table.
    private void notifyAreaWaiters(
            RestaurantTable table,
            Reservation r,
            int guests,
            TableSession session,
            int readyDishes) {
        var waiters =
                db.query(
                        Employee.class,
                        "from Employee e where e.role=?1 and e.enabled=true and"
                                + " (e.assignedArea is null or e.assignedArea=?2)",
                        Role.WAITER,
                        table.getArea());
        for (var waiter : waiters)
            service.notify(
                    waiter,
                    "RESERVATION_ARRIVED",
                    "Khách đặt đã đến, chờ nhận bàn " + table.getCode(),
                    r.getCode()
                            + " · "
                            + guests
                            + " khách"
                            + (readyDishes > 0
                                    ? " · " + readyDishes + " món đặt trước sẵn sàng, bưng ngay"
                                    : ""),
                    id(session));
    }

    private static List<String> tableIds(Map<String, Object> input) {
        var ids = new ArrayList<String>();
        if (input.get("tableIds") instanceof List<?> list) list.forEach(x -> ids.add(x.toString()));
        String one = text(input, "tableId");
        if (!one.isEmpty()) ids.add(one);
        return ids.stream().distinct().toList();
    }

    private void requireDepositDue(Reservation r) {
        // A confirmed booking that added dishes owes a top-up, taken the same two ways.
        if (r.getStatus() == Reservation.Status.CONFIRMED) {
            if (r.depositShortfall().signum() <= 0)
                throw ApiException.conflict("Đặt bàn này không cần thu cọc.");
            return;
        }
        require(r, Reservation.Status.PENDING);
        if (!r.awaitingDeposit()) throw ApiException.conflict("Đặt bàn này không cần thu cọc.");
        if (depositNotRequested(r))
            throw ApiException.conflict(
                    "Đơn đặt bàn qua web chưa được duyệt. Hãy duyệt đơn để gửi link cọc cho khách.");
    }

    // The due time starts now; the payOS link goes to the guest by mail. Without a link the
    // approval is rolled back so reception can retry or call the guest.
    private void requestDeposit(Reservation r, Employee actor) {
        r.setDepositDueAt(depositDueAt(r, Instant.now()));
        Payment link;
        try {
            link = links.ensureDepositLink(r, actor);
        } catch (ApiException e) {
            r.setDepositDueAt(null);
            throw new ApiException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Chưa tạo được link cọc payOS. Thử lại sau hoặc gọi khách để thu cọc.");
        }
        mailDepositLink(r, link);
    }

    private void mailDepositLink(Reservation r, Payment link) {
        var zone = ZoneId.of(db.lock().getTimezone());
        var due = r.getDepositDueAt().atZone(zone);
        if (r.getStatus() == Reservation.Status.CONFIRMED) {
            mailer.send(
                    r,
                    "Vui lòng chuyển cọc bổ sung cho món đặt thêm",
                    "Quý khách vừa đặt thêm món trước. Vui lòng chuyển cọc bổ sung "
                            + ReservationMailer.money(r.depositShortfall())
                            + " trước "
                            + due.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                            + " ngày "
                            + due.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                            + ". Lịch đặt bàn vẫn giữ nguyên; nếu chưa chuyển, món thêm sẽ được"
                            + " tính vào hóa đơn khi quý khách dùng bữa.",
                    "Thanh toán cọc bổ sung",
                    link.getCheckoutUrl(),
                    link.getQrCode());
            return;
        }
        mailer.send(
                r,
                "Đặt bàn đã được duyệt, vui lòng chuyển cọc",
                "Nhà hàng đã duyệt yêu cầu đặt bàn của quý khách. Vui lòng chuyển tiền cọc "
                        + ReservationMailer.money(r.getDepositAmount())
                        + " trước "
                        + due.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                        + " ngày "
                        + due.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                        + " để giữ bàn. Quá hạn này lịch đặt sẽ tự hủy."
                        + " Tiền cọc không được hoàn lại khi quý khách hủy hoặc không đến.",
                "Thanh toán cọc",
                link.getCheckoutUrl(),
                link.getQrCode());
    }

    private String confirmedText(Reservation r) {
        var s = db.lock();
        var start = r.getStartsAt().atZone(ZoneId.of(s.getTimezone()));
        String paid =
                paidDeposit(r)
                        ? "Nhà hàng đã ghi nhận tiền cọc "
                                + ReservationMailer.money(r.depositReceived())
                                + " và xác nhận lịch đặt bàn của quý khách. "
                        : "Nhà hàng đã xác nhận lịch đặt bàn của quý khách. ";
        return paid
                + "Hẹn gặp quý khách tại "
                + s.getName()
                + " ngày "
                + start.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                + " lúc "
                + start.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                + ".";
    }

    void require(Reservation r, Reservation.Status... statuses) {
        if (!Arrays.asList(statuses).contains(r.getStatus()))
            throw ApiException.conflict(
                    "Không thể thực hiện thao tác này với lịch đang ở trạng thái hiện tại.");
    }

    @Override
    public ReservationTable assignment(Reservation r) {
        return assignments(r).stream().findFirst().orElse(null);
    }

    @Override
    public List<ReservationTable> assignments(Reservation r) {
        return r.getId() == null
                ? List.of()
                : db.query(
                        ReservationTable.class,
                        "from ReservationTable a where a.reservation=?1 order by a.createdAt,"
                                + " a.id",
                        r);
    }

    @Override
    public void history(Reservation r, Employee actor, String action, String description) {
        var h = new AuditLog();
        h.setTargetType("RESERVATION");
        h.setTargetId(r.getId());
        h.setActor(actor);
        h.setAction(action);
        h.setDescription(description);
        db.save(h);
    }

    @Override
    public Map<String, Object> publicView(Reservation r) {
        var items =
                db.query(ReservationItem.class, "from ReservationItem i where i.reservation=?1", r);
        var s = db.lock();
        return mapper.toPublicMap(r, items, ZoneId.of(s.getTimezone()));
    }

    /** Bàn đang có phiên phục vụ chưa đóng. */
    private boolean hasOpenSession(RestaurantTable table) {
        return !db.query(
                        TableSession.class,
                        "from TableSession s where s.table=?1 and s.status<>?2",
                        table,
                        TableSession.Status.CLOSED)
                .isEmpty();
    }
}
