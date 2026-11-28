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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Reproduces failing cases from the QA sheet "Phục vụ"; each test asserts the QA Expected. */
class WaiterQaReproTests {

    WorkspaceStore db = mock(WorkspaceStore.class);
    OrderDraftRepository drafts = mock(OrderDraftRepository.class);
    OrderRepository orders = mock(OrderRepository.class);
    OrderItemRepository orderItems = mock(OrderItemRepository.class);
    ReservationItemRepository reservationItems = mock(ReservationItemRepository.class);
    ApprovalRequestRepository approvals = mock(ApprovalRequestRepository.class);
    BillingWorkflow billingMock = mock(BillingWorkflow.class);
    ServiceWorkflow events = mock(ServiceWorkflow.class);
    WaiterServiceImpl waiterService =
            new WaiterServiceImpl(
                    db,
                    drafts,
                    orders,
                    orderItems,
                    reservationItems,
                    approvals,
                    billingMock,
                    events);

    User waiter = withId(new User());
    Reservation reservation = withId(new Reservation());
    MenuItem menu = withId(new MenuItem());

    @BeforeEach
    void setUp() {
        waiter.setRole(Role.WAITER);
        var category = withId(new MenuCategory());
        menu.setName("Bò lúc lắc");
        menu.setCategory(category);
        menu.setPrice(new BigDecimal("120000"));
        when(db.get(eq(MenuItem.class), anyString())).thenReturn(menu);
        when(db.lock()).thenReturn(new RestaurantSettings());
    }

    @Test
    @DisplayName("WTR-012: món đặt trước giữ giá lúc đặt")
    void wtr012PreorderKeepsBookedPrice() {
        var session = openSession(waiter);
        session.setReservation(reservation);
        var preorder = withId(new ReservationItem());
        preorder.setMenuItem(menu);
        preorder.setQuantity(BigDecimal.ONE);
        preorder.setUnitPrice(new BigDecimal("100000"));
        when(reservationItems.findByReservation(reservation)).thenReturn(List.of(preorder));
        var draft = withId(new OrderDraft());
        draft.setMenuItem(menu);
        draft.setQuantity(BigDecimal.ONE);
        draft.setPreorder(preorder);
        when(drafts.findBySessionAndWaiterOrderByCreatedAt(session, waiter))
                .thenReturn(List.of(draft));
        when(orders.save(any(Order.class))).thenAnswer(a -> withId(a.<Order>getArgument(0)));

        waiterService.submit(session.getId(), waiter);

        var saved = ArgumentCaptor.forClass(OrderItem.class);
        verify(orderItems).save(saved.capture());
        assertEquals(0, new BigDecimal("100000").compareTo(saved.getValue().getUnitPrice()));
    }

    @Test
    @DisplayName("WTR-013: đoàn ghép bàn chỉ chép món đặt trước một lần")
    void wtr013GroupCopiesPreorderOnce() {
        var preorder = withId(new ReservationItem());
        preorder.setMenuItem(menu);
        preorder.setQuantity(BigDecimal.ONE);
        when(reservationItems.findByReservation(reservation)).thenReturn(List.of(preorder));
        when(db.query(eq(TableSession.class), anyString(), any()))
                .thenReturn(List.of())
                .thenReturn(List.of(new TableSession()));
        for (int i = 0; i < 2; i++) {
            var session = unacceptedSession();
            session.setReservation(reservation);
            waiterService.accept(session.getId(), waiter);
        }
        verify(drafts, times(1)).save(any(OrderDraft.class));
    }

    @Test
    @DisplayName("WTR-014: bỏ món đặt trước phải có lý do")
    void wtr014RemovingPreorderNeedsReason() {
        var session = openSession(waiter);
        session.setReservation(reservation);
        var draft = withId(new OrderDraft());
        draft.setSession(session);
        draft.setWaiter(waiter);
        draft.setMenuItem(menu);
        draft.setPreorder(withId(new ReservationItem()));
        when(db.get(eq(OrderDraft.class), anyString())).thenReturn(draft);
        assertThrows(
                ApiException.class,
                () -> waiterService.removeDraft(session.getId(), draft.getId(), null, waiter));
        verify(drafts, never()).delete(any());

        waiterService.removeDraft(session.getId(), draft.getId(), "CUSTOMER_DROPPED", waiter);
        verify(drafts).delete(draft);
        verify(events).audit(eq(waiter), eq("remove-preorder"), any(), any(), contains("Khách bỏ"));
    }

    @Test
    @DisplayName("WTR-034: món hết khi gửi bếp phải nêu rõ tên món")
    void wtr034UnavailableErrorNamesDish() {
        var session = openSession(waiter);
        menu.setStatus(MenuItemStatus.SOLD_OUT);
        var draft = withId(new OrderDraft());
        draft.setMenuItem(menu);
        draft.setQuantity(BigDecimal.ONE);
        when(drafts.findBySessionAndWaiterOrderByCreatedAt(session, waiter))
                .thenReturn(List.of(draft));
        var error =
                assertThrows(
                        ApiException.class, () -> waiterService.submit(session.getId(), waiter));
        assertTrue(error.getMessage().contains(menu.getName()), error.getMessage());
    }

    @Test
    @DisplayName("WTR-041: hủy món chưa chế biến thì hủy ngay, không cần duyệt")
    void wtr041CancelSubmittedItemImmediately() {
        var session = openSession(waiter);
        var item = orderItem(session, OrderItem.Status.SUBMITTED);
        when(db.get(eq(OrderItem.class), anyString())).thenReturn(item);

        waiterService.requestCancel(session.getId(), item.getId(), "Khách đổi ý", waiter);

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        verify(billingMock, never()).request(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("WTR-047: duyệt hủy món gửi kết quả cho người yêu cầu, không giới hạn hạn mức")
    void wtr047ApprovedCancelNotifiesRequester() {
        var billing = new BillingWorkflowImpl(db);
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, new BigDecimal("20000000"));
        stubBill(item);

        billing.decide(request.getId(), true, "Đồng ý", manager());

        assertEquals(OrderItem.Status.CANCELLED, item.getStatus());
        assertTrue(savedNotifications().stream().anyMatch(n -> waiter.equals(n.getRecipient())));
    }

    @Test
    @DisplayName("WTR-048: từ chối hủy món gửi lý do cho người yêu cầu")
    void wtr048RejectedCancelNotifiesRequester() {
        var billing = new BillingWorkflowImpl(db);
        var item = orderItem(openSession(waiter), OrderItem.Status.PREPARING);
        var request = cancelRequest(item, BigDecimal.ONE);

        billing.decide(request.getId(), false, "Món đã gần xong", manager());

        assertTrue(savedNotifications().stream().anyMatch(n -> waiter.equals(n.getRecipient())));
    }

    @Test
    @DisplayName("WTR-050: không duyệt hủy món đã phục vụ")
    void wtr050CannotCancelServedItem() {
        var billing = new BillingWorkflowImpl(db);
        var item = orderItem(openSession(waiter), OrderItem.Status.SERVED);
        var request = cancelRequest(item, BigDecimal.ONE);
        stubBill(item);

        assertThrows(
                ApiException.class,
                () -> billing.decide(request.getId(), true, "Đồng ý", manager()));
    }

    private TableSession openSession(User owner) {
        var session = unacceptedSession();
        session.setWaiter(owner);
        return session;
    }

    private TableSession unacceptedSession() {
        var table = withId(new RestaurantTable());
        table.setCode("A01");
        table.setStatus(TableStatus.OCCUPIED);
        var session = withId(new TableSession());
        session.setTable(table);
        when(db.get(TableSession.class, session.getId().toString())).thenReturn(session);
        return session;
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

    private void stubBill(OrderItem item) {
        var bill = withId(new Bill());
        bill.setSession(item.getOrder().getSession());
        when(db.query(eq(Bill.class), anyString(), any())).thenReturn(List.of(bill));
    }

    private User manager() {
        var manager = withId(new User());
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
