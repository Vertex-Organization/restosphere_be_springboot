package com.vertex.restosphere.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.vertex.restosphere.common.enums.MenuItemStatus;
import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.*;
import com.vertex.restosphere.service.BillingWorkflow;
import com.vertex.restosphere.service.ServiceWorkflow;
import com.vertex.restosphere.service.WorkspaceStore;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Waiter rules from the QA sheet; each test asserts the expected result of one case. */
class WaiterQaReproTests {

    WorkspaceStore db = mock(WorkspaceStore.class);
    OrderRepository orders = mock(OrderRepository.class);
    OrderItemRepository orderItems = mock(OrderItemRepository.class);
    ReservationItemRepository reservationItems = mock(ReservationItemRepository.class);
    ApprovalRequestRepository approvals = mock(ApprovalRequestRepository.class);
    BillingWorkflow billingMock = mock(BillingWorkflow.class);
    ServiceWorkflow events = mock(ServiceWorkflow.class);
    WaiterServiceImpl waiterService =
            new WaiterServiceImpl(
                    db,
                    orders,
                    orderItems,
                    reservationItems,
                    billingMock,
                    events,
                    new PendingTableChanges(approvals));

    Employee waiter = withId(new Employee());
    Reservation reservation = withId(new Reservation());
    MenuItem menu = withId(new MenuItem());

    @BeforeEach
    void setUp() {
        waiter.setRole(Role.WAITER);
        var category = withId(new MenuCategory());
        category.setVisible(true);
        menu.setName("Bò lúc lắc");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal("120000"));
        menu.setStatus(MenuItemStatus.AVAILABLE);
        when(db.get(eq(MenuItem.class), anyString())).thenReturn(menu);
        when(db.lock()).thenReturn(new RestaurantSettings());
        when(orders.save(any(Order.class))).thenAnswer(a -> withId(a.<Order>getArgument(0)));
        when(orderItems.save(any(OrderItem.class)))
                .thenAnswer(a -> withId(a.<OrderItem>getArgument(0)));
    }

    @Test
    @DisplayName("WTR-012: món đặt trước giữ giá lúc đặt")
    void wtr012PreorderKeepsBookedPrice() {
        var session = openSession(waiter);
        var preorder = preorder(new BigDecimal("100000"));
        var line = cartLine(session, preorder);
        when(orderItems.findByOrderIdIn(List.of(line.getOrder().getId())))
                .thenReturn(List.of(line));

        waiterService.submit(session.getId(), waiter);

        assertEquals(OrderItem.Status.SUBMITTED, line.getStatus());
        assertEquals(0, new BigDecimal("100000").compareTo(line.getUnitPrice()));
    }

    @Test
    @DisplayName("WTR-013: đoàn nhiều bàn chỉ chép món đặt trước một lần")
    void wtr013GroupCopiesPreorderOnce() {
        var preorder = preorder(new BigDecimal("100000"));
        when(reservationItems.findByReservation(reservation)).thenReturn(List.of(preorder));
        when(db.query(eq(TableSession.class), anyString(), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(new TableSession()));
        for (int i = 0; i < 2; i++) {
            var session = unacceptedSession();
            session.setReservation(reservation);
            waiterService.accept(session.getId(), waiter);
        }
        var saved = ArgumentCaptor.forClass(OrderItem.class);
        verify(orderItems, times(1)).save(saved.capture());
        assertSame(preorder, saved.getValue().getPreorder());
    }

    @Test
    @DisplayName("Q&A 39 / WTR-014: bỏ món đặt trước phải chọn lý do khách bỏ hoặc hết món")
    void wtr014RemovingPreorderNeedsReason() {
        var session = openSession(waiter);
        var line = cartLine(session, preorder(new BigDecimal("100000")));
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(line);

        assertThrows(
                ApiException.class,
                () -> waiterService.removeDraft(session.getId(), line.getId(), null, waiter));
        assertThrows(
                ApiException.class,
                () -> waiterService.removeDraft(session.getId(), line.getId(), "OTHER", waiter));
        verify(orderItems, never()).delete(any());

        waiterService.removeDraft(session.getId(), line.getId(), "SOLD_OUT", waiter);
        verify(orderItems).delete(line);
        verify(events).audit(eq(waiter), eq("remove-preorder"), any(), any(), contains("Hết món"));
    }

    @Test
    @DisplayName("Món thường trong giỏ bỏ được mà không cần lý do")
    void removingRegularDraftNeedsNoReason() {
        var session = openSession(waiter);
        var line = cartLine(session, null);
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(line);

        waiterService.removeDraft(session.getId(), line.getId(), null, waiter);

        verify(orderItems).delete(line);
    }

    @Test
    @DisplayName("WTR-034: món hết khi gửi bếp phải nêu rõ tên món")
    void wtr034UnavailableErrorNamesDish() {
        var session = openSession(waiter);
        var line = cartLine(session, null);
        menu.setStatus(MenuItemStatus.SOLD_OUT);
        when(orderItems.findByOrderIdIn(List.of(line.getOrder().getId())))
                .thenReturn(List.of(line));

        var error =
                assertThrows(
                        ApiException.class, () -> waiterService.submit(session.getId(), waiter));
        assertTrue(error.getMessage().contains(menu.getName()), error.getMessage());
    }

    @Test
    @DisplayName("Q&A 37 / WTR-041: món chưa chế biến hủy ngay, có lý do, không cần duyệt")
    void wtr041CancelSubmittedItemImmediately() {
        var session = openSession(waiter);
        var item = orderItem(session, OrderItem.Status.SUBMITTED);
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

        waiterService.requestCancel(session.getId(), item.getId(), "Khách đổi ý", waiter);

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        assertEquals("Khách đổi ý", item.getRejectionReason());
        verify(billingMock, never()).request(any(), any(), any(), any(), any(), any());
        verify(events).notify(eq(Role.KITCHEN), eq("ITEM_CANCELLED"), any(), any(), any());
    }

    @Test
    @DisplayName("Món bếp đã làm thì phục vụ không hủy được nữa")
    void startedItemCannotBeCancelledByWaiter() {
        var session = openSession(waiter);
        for (var status : List.of(OrderItem.Status.PREPARING, OrderItem.Status.READY)) {
            var item = orderItem(session, status);
            when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

            assertThrows(
                    ApiException.class,
                    () ->
                            waiterService.requestCancel(
                                    session.getId(), item.getId(), "Khách đổi ý", waiter));
            assertEquals(status, item.getStatus());
        }
        verify(billingMock, never()).request(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Người hỗ trợ gửi món: ghi nhật ký và báo người phụ trách")
    void helperSubmitIsAuditedAndOwnerNotified() {
        var owner = withId(new Employee());
        var session = openSession(owner);
        var line = cartLine(session, null);
        when(orderItems.findByOrderIdIn(List.of(line.getOrder().getId())))
                .thenReturn(List.of(line));

        waiterService.submit(session.getId(), waiter);

        assertEquals(OrderItem.Status.SUBMITTED, line.getStatus());
        assertSame(owner, session.getWaiter());
        verify(events).audit(eq(waiter), eq("assist-submit"), eq(session.getId()), any(), any());
        verify(events).notify(eq(owner), eq("TABLE"), any(), contains("A01"), any());
    }

    @Test
    @DisplayName("Người hỗ trợ không hủy món, bàn chưa ai nhận thì không gọi món được")
    void helperCannotCancelOrTouchUnacceptedTable() {
        var session = openSession(withId(new Employee()));
        var item = orderItem(session, OrderItem.Status.SUBMITTED);
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

        assertThrows(
                ApiException.class,
                () ->
                        waiterService.requestCancel(
                                session.getId(), item.getId(), "Khách đổi ý", waiter));
        assertEquals(OrderItem.Status.SUBMITTED, item.getStatus());

        var unaccepted = unacceptedSession();
        assertThrows(
                ApiException.class,
                () -> waiterService.addDraft(unaccepted.getId(), menu.getId(), waiter));
    }

    @Test
    @DisplayName("Q&A 40 / WTR-039: ưu tiên đơn không cần duyệt, Bếp được báo kèm lý do")
    void priorityNotifiesKitchenWithoutApproval() {
        var session = openSession(waiter);
        var order = orderItem(session, OrderItem.Status.SUBMITTED).getOrder();
        when(db.get(Order.class, order.getId().toString())).thenReturn(order);

        waiterService.requestPriority(session.getId(), order.getId(), "Khách vội", waiter);

        assertNotNull(order.getPriorityAt());
        assertEquals("Khách vội", order.getPriorityReason());
        verify(billingMock, never()).request(any(), any(), any(), any(), any(), any());
        verify(events)
                .notify(
                        eq(Role.KITCHEN),
                        eq("PRIORITY"),
                        eq("Ưu tiên đơn · Bàn A01"),
                        eq("Khách vội"),
                        any());
    }

    @Test
    @DisplayName("Q&A 41: bàn ghép còn món chưa phục vụ thì không yêu cầu thanh toán")
    void mergedBillWithUnservedItemsBlocksPayment() {
        var session = openSession(waiter);
        session.getBill().getSessions().add(session);
        when(orderItems.existsByOrderSessionAndStatusIn(eq(session), any())).thenReturn(true);

        assertThrows(
                ApiException.class, () -> waiterService.requestPayment(session.getId(), waiter));
        assertEquals(TableSession.Status.OPEN, session.getStatus());
    }

    @Test
    @DisplayName("WTR-047: duyệt hủy món gửi kết quả cho người yêu cầu, không giới hạn hạn mức")
    void wtr047ApprovedCancelNotifiesRequester() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, new BigDecimal("20000000"));

        billing.decide(request.getId(), true, "Đồng ý", manager());

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        assertTrue(savedNotifications().stream().anyMatch(n -> waiter.equals(n.getRecipient())));
    }

    @Test
    @DisplayName("WTR-048: từ chối hủy món gửi lý do cho người yêu cầu")
    void wtr048RejectedCancelNotifiesRequester() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, BigDecimal.ONE);

        billing.decide(request.getId(), false, "Món đã gần xong", manager());

        assertTrue(savedNotifications().stream().anyMatch(n -> waiter.equals(n.getRecipient())));
    }

    @Test
    @DisplayName("WTR-050: không duyệt hủy món đã phục vụ")
    void wtr050CannotCancelServedItem() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.SERVED);
        var request = cancelRequest(item, BigDecimal.ONE);

        assertThrows(
                ApiException.class,
                () -> billing.decide(request.getId(), true, "Đồng ý", manager()));
    }

    private BillingWorkflowImpl billingWorkflow() {
        return new BillingWorkflowImpl(
                db,
                mock(PayosLinks.class),
                events,
                new DiscountCodes(
                        mock(
                                com.vertex.restosphere.repository.DiscountCodeRedemptionRepository
                                        .class)));
    }

    private TableSession openSession(Employee owner) {
        var session = unacceptedSession();
        session.setWaiter(owner);
        return session;
    }

    private TableSession unacceptedSession() {
        var table = withId(new RestaurantTable());
        table.setCode("A01");
        table.setStatus(TableStatus.OCCUPIED);
        var bill = withId(new Bill());
        bill.setStatus(Bill.Status.OPEN);
        bill.setTotal(new BigDecimal("100000"));
        var session = withId(new TableSession());
        session.setTable(table);
        session.setBill(bill);
        when(db.get(TableSession.class, session.getId().toString())).thenReturn(session);
        when(billingMock.bill(session)).thenReturn(bill);
        return session;
    }

    private ReservationItem preorder(BigDecimal bookedPrice) {
        var preorder = withId(new ReservationItem());
        preorder.setMenuItem(menu);
        preorder.setQuantity(BigDecimal.ONE);
        preorder.setUnitPrice(bookedPrice);
        return preorder;
    }

    private OrderItem cartLine(TableSession session, ReservationItem preorder) {
        var cart = withId(new Order());
        cart.setSession(session);
        cart.setWaiter(waiter);
        when(orders.findBySessionAndWaiterAndStatus(session, waiter, Order.Status.DRAFT))
                .thenReturn(Optional.of(cart));
        var line = withId(new OrderItem());
        line.setOrder(cart);
        line.setMenuItem(menu);
        line.setQuantity(BigDecimal.ONE);
        line.setStatus(OrderItem.Status.DRAFT);
        line.setPreorder(preorder);
        line.setUnitPrice(preorder == null ? menu.getPrice() : preorder.getUnitPrice());
        return line;
    }

    private OrderItem orderItem(TableSession session, OrderItem.Status status) {
        var order = withId(new Order());
        order.setSession(session);
        var item = withId(new OrderItem());
        item.setOrder(order);
        item.setItemName(menu.getName());
        item.setUnitPrice(menu.getPrice());
        item.setQuantity(BigDecimal.ONE);
        item.setStatus(status);
        return item;
    }

    private ApprovalRequest cancelRequest(OrderItem item, BigDecimal amount) {
        var request = withId(new ApprovalRequest());
        request.setType(ApprovalRequest.Type.CANCEL_ITEM);
        request.setTargetId(item.getId());
        request.setAmount(amount);
        request.setReason("Khách đổi ý");
        request.setRequestedBy(waiter);
        when(db.get(ApprovalRequest.class, request.getId().toString())).thenReturn(request);
        when(db.get(OrderItem.class, item.getId().toString())).thenReturn(item);
        return request;
    }

    private Employee manager() {
        var manager = withId(new Employee());
        manager.setRole(Role.MANAGER);
        return manager;
    }

    private List<Notification> savedNotifications() {
        var saved = ArgumentCaptor.forClass(Object.class);
        verify(db, atLeast(0)).save(saved.capture());
        return saved.getAllValues().stream()
                .filter(Notification.class::isInstance)
                .map(Notification.class::cast)
                .toList();
    }

    private static <T extends ImmutableEntity> T withId(T entity) {
        entity.setId(UUID.randomUUID());
        return entity;
    }
}
