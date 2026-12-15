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
    BillingWorkflow billingMock = mock(BillingWorkflow.class);
    ServiceWorkflow events = mock(ServiceWorkflow.class);
    WaiterServiceImpl waiterService =
            new WaiterServiceImpl(db, orders, orderItems, billingMock, events);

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
    @DisplayName("T5: nhận bàn không còn đưa món đặt trước vào giỏ nháp")
    void acceptingATableCreatesNoDraft() {
        var session = unacceptedSession();
        session.setReservation(reservation);
        session.getBill().getSessions().add(session);

        waiterService.accept(session.getId(), waiter);

        assertSame(waiter, session.getWaiter());
        verify(orderItems, never()).save(any());
        verify(orders, never()).save(any());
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
    @DisplayName("Q&A 37 / WTR-041: món bếp chưa nhận hủy thẳng, không cần lý do, xóa khỏi đơn")
    void wtr041WithdrawSubmittedItemWithoutReason() {
        var session = openSession(waiter);
        var item = orderItem(session, OrderItem.Status.SUBMITTED);
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

        waiterService.requestCancel(session.getId(), item.getId(), null, waiter);

        verify(orderItems).delete(item);
        verify(billingMock).recalculate(any());
        verify(billingMock, never()).request(any(), any(), any(), any(), any(), any());
        verify(events)
                .audit(
                        eq(waiter),
                        eq("withdraw-item"),
                        eq(item.getOrder().getId()),
                        eq("ORDER"),
                        contains(item.getItemName()));
        verify(events).notify(eq(Role.KITCHEN), eq("ITEM_CANCELLED"), any(), any(), any());
    }

    @Test
    @DisplayName("Món bếp chưa nhận nhưng là món đặt trước: giữ quy tắc cũ, cần lý do")
    void submittedPreorderLineKeepsTheReasonRule() {
        var session = openSession(waiter);
        var item = orderItem(session, OrderItem.Status.SUBMITTED);
        item.setPreorder(preorder(new BigDecimal("100000")));
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

        assertThrows(
                ApiException.class,
                () -> waiterService.requestCancel(session.getId(), item.getId(), " ", waiter));
        waiterService.requestCancel(session.getId(), item.getId(), "Khách bỏ", waiter);

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        verify(orderItems, never()).delete(any(OrderItem.class));
    }

    @Test
    @DisplayName("Lỗi nặng: món bếp đang làm hoặc đã xong không hủy ngay, phải gửi yêu cầu duyệt")
    void cookingOrReadyDishCancelNeedsApproval() {
        var session = openSession(waiter);
        for (var status : List.of(OrderItem.Status.PREPARING, OrderItem.Status.READY)) {
            var item = orderItem(session, status);
            when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

            // Bắt buộc lý do.
            assertThrows(
                    ApiException.class,
                    () -> waiterService.requestCancel(session.getId(), item.getId(), "", waiter));

            waiterService.requestCancel(session.getId(), item.getId(), "Khách không cần", waiter);

            // Món giữ nguyên, bếp vẫn thấy, hóa đơn chưa đổi.
            assertEquals(status, item.getStatus());
            assertNull(item.getRejectionReason());
            verify(billingMock)
                    .request(
                            eq(ApprovalRequest.Type.CANCEL_ITEM),
                            eq("ORDER_ITEM"),
                            eq(item.getId()),
                            any(),
                            eq("Khách không cần"),
                            eq(waiter));
        }
        verify(orderItems, never()).delete(any(OrderItem.class));
        verify(billingMock, never()).recalculate(any());
        // Bếp được báo là món đang bị xin hủy, không phải "đã hủy".
        verify(events, times(2))
                .notify(eq(Role.KITCHEN), eq("CANCEL_ITEM_REQUEST"), any(), any(), any());
        verify(events, never()).notify(eq(Role.KITCHEN), eq("ITEM_CANCELLED"), any(), any(), any());
        verify(events, times(2))
                .notify(eq(Role.CASHIER), eq("CANCEL_ITEM_REQUEST"), any(), any(), any());
    }

    @Test
    @DisplayName("Món đã ra: vẫn chờ duyệt, không báo bếp")
    void servedDishCancelGoesToApprovalWithoutTellingTheKitchen() {
        var session = openSession(waiter);
        var served = orderItem(session, OrderItem.Status.SERVED);
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(served);

        waiterService.requestCancel(session.getId(), served.getId(), "Món bị lỗi", waiter);

        assertEquals(OrderItem.Status.SERVED, served.getStatus());
        verify(billingMock)
                .request(
                        eq(ApprovalRequest.Type.CANCEL_ITEM),
                        eq("ORDER_ITEM"),
                        eq(served.getId()),
                        any(),
                        eq("Món bị lỗi"),
                        eq(waiter));
        verify(events).notify(eq(Role.CASHIER), eq("CANCEL_ITEM_REQUEST"), any(), any(), any());
        verify(events, never()).notify(eq(Role.KITCHEN), any(), any(), any(), any());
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
    @DisplayName("WTR-047: duyệt hủy món gửi kết quả cho người yêu cầu, không giới hạn hạn mức")
    void wtr047ApprovedCancelNotifiesRequester() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, new BigDecimal("20000000"));

        billing.decide(request.getId(), true, "Đồng ý", manager());

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        assertTrue(savedNotifications().stream().anyMatch(n -> waiter.equals(n.getRecipient())));
        // Chỉ khi được duyệt, bếp mới nhận lệnh dừng làm.
        assertTrue(
                savedNotifications().stream()
                        .anyMatch(
                                n ->
                                        n.getAudienceRole() == Role.KITCHEN
                                                && "ITEM_CANCELLED".equals(n.getKind())));
    }

    @Test
    @DisplayName("WTR-048: từ chối hủy món gửi lý do cho người yêu cầu")
    void wtr048RejectedCancelNotifiesRequester() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, BigDecimal.ONE);

        billing.decide(request.getId(), false, "Món đã gần xong", manager());

        assertEquals(OrderItem.Status.PREPARING, item.getStatus());
        assertTrue(savedNotifications().stream().anyMatch(n -> waiter.equals(n.getRecipient())));
        // Bếp được báo làm tiếp.
        assertTrue(
                savedNotifications().stream()
                        .anyMatch(
                                n ->
                                        n.getAudienceRole() == Role.KITCHEN
                                                && "CANCEL_ITEM_REJECTED".equals(n.getKind())));
    }

    @Test
    @DisplayName("Điều chỉnh hóa đơn được duyệt khi món còn trong bếp: bếp được báo dừng làm")
    void approvedAdjustmentOfACookingDishTellsTheKitchen() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, BigDecimal.ONE);
        request.setType(ApprovalRequest.Type.BILL_ADJUSTMENT);

        billing.decide(request.getId(), true, "Đồng ý bỏ món", manager());

        assertEquals(OrderItem.Status.VOIDED, item.getStatus());
        assertTrue(
                savedNotifications().stream()
                        .anyMatch(
                                n ->
                                        n.getAudienceRole() == Role.KITCHEN
                                                && "ITEM_CANCELLED".equals(n.getKind())));
    }

    @Test
    @DisplayName("Món đã ra mà có vấn đề: duyệt hủy thì bỏ khỏi hóa đơn")
    void approvedCancelOfServedItemLeavesTheBill() {
        var billing = billingWorkflow();
        var item = orderItem(openSession(waiter), OrderItem.Status.SERVED);
        var request = cancelRequest(item, BigDecimal.ONE);

        billing.decide(request.getId(), true, "Món bị lỗi", manager());

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        assertTrue(OrderItem.NOT_BILLABLE.contains(item.getStatus()));
    }

    private BillingWorkflowImpl billingWorkflow() {
        return new BillingWorkflowImpl(
                db,
                mock(PayosLinks.class),
                events,
                new DiscountCodes(
                        mock(
                                com.vertex.restosphere.repository.DiscountCodeRedemptionRepository
                                        .class)),
                mock(PendingTableChanges.class),
                new CashierShiftPolicy(true, mock(CashierShiftRepository.class)),
                mock(org.springframework.beans.factory.ObjectProvider.class));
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
