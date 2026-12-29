package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.ApprovalRequest;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.entity.Bill;
import com.vertex.restosphere.entity.CashierShift;
import com.vertex.restosphere.entity.ClosedDay;
import com.vertex.restosphere.entity.Customer;
import com.vertex.restosphere.entity.DiscountCode;
import com.vertex.restosphere.entity.DiscountCodeRedemption;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.Incident;
import com.vertex.restosphere.entity.MenuCategory;
import com.vertex.restosphere.entity.MenuItem;
import com.vertex.restosphere.entity.Notification;
import com.vertex.restosphere.entity.Order;
import com.vertex.restosphere.entity.OrderItem;
import com.vertex.restosphere.entity.Payment;
import com.vertex.restosphere.entity.Reservation;
import com.vertex.restosphere.entity.ReservationItem;
import com.vertex.restosphere.entity.ReservationTable;
import com.vertex.restosphere.entity.RestaurantTable;
import com.vertex.restosphere.entity.Shift;
import com.vertex.restosphere.entity.ShiftAssignment;
import com.vertex.restosphere.entity.TableSession;
import com.vertex.restosphere.security.RealtimeChannel;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManagerFactory;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.Hibernate;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostDeleteEvent;
import org.hibernate.event.spi.PostDeleteEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Báo cho màn hình nhân viên khi dữ liệu đã lưu xong. Nghe ở tầng Hibernate nên mọi nơi ghi dữ
 * liệu, kể cả scheduler và webhook payOS, đều được báo mà không phải gọi thêm gì; mỗi giao dịch chỉ
 * gửi tối đa một tin cho mỗi kênh, giao dịch bị hủy thì không gửi.
 *
 * <p>Câu lệnh JPQL cập nhật hoặc xóa hàng loạt không đi qua đây.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RealtimeChangeListener
        implements PostInsertEventListener, PostUpdateEventListener, PostDeleteEventListener {

    /** Tin chỉ nêu loại dữ liệu đã đổi, không chứa dữ liệu của khách hay số tiền. */
    record Change(Set<String> changed) {}

    private static final Set<RealtimeChannel> ALL = EnumSet.allOf(RealtimeChannel.class);
    private static final Set<RealtimeChannel> NOT_KITCHEN =
            EnumSet.complementOf(EnumSet.of(RealtimeChannel.KITCHEN));
    private static final Set<RealtimeChannel> BACK_OFFICE =
            EnumSet.of(RealtimeChannel.CASHIER, RealtimeChannel.MANAGER);
    private static final Set<RealtimeChannel> MANAGER_ONLY = EnumSet.of(RealtimeChannel.MANAGER);

    // RestaurantSettings is left out on purpose: its revision grows with every command, including
    // reading a notification, so it would wake every screen for nothing.
    private static final Map<Class<?>, Set<RealtimeChannel>> AUDIENCE =
            Map.ofEntries(
                    Map.entry(Order.class, ALL),
                    Map.entry(OrderItem.class, ALL),
                    Map.entry(TableSession.class, ALL),
                    Map.entry(Bill.class, ALL),
                    Map.entry(RestaurantTable.class, ALL),
                    Map.entry(Area.class, ALL),
                    Map.entry(MenuCategory.class, ALL),
                    Map.entry(MenuItem.class, ALL),
                    Map.entry(Reservation.class, ALL),
                    Map.entry(ReservationItem.class, ALL),
                    Map.entry(ReservationTable.class, ALL),
                    Map.entry(ApprovalRequest.class, ALL),
                    Map.entry(Employee.class, ALL),
                    Map.entry(Shift.class, ALL),
                    Map.entry(ShiftAssignment.class, ALL),
                    Map.entry(Payment.class, NOT_KITCHEN),
                    Map.entry(ClosedDay.class, NOT_KITCHEN),
                    Map.entry(CashierShift.class, BACK_OFFICE),
                    Map.entry(DiscountCode.class, BACK_OFFICE),
                    Map.entry(DiscountCodeRedemption.class, BACK_OFFICE),
                    Map.entry(Customer.class, MANAGER_ONLY),
                    Map.entry(
                            Incident.class,
                            EnumSet.of(RealtimeChannel.KITCHEN, RealtimeChannel.MANAGER)));

    private final EntityManagerFactory entityManagerFactory;
    private final SimpMessagingTemplate messaging;

    @PostConstruct
    void register() {
        EventListenerRegistry listeners =
                entityManagerFactory
                        .unwrap(SessionFactoryImplementor.class)
                        .getEventEngine()
                        .getListenerRegistry();
        listeners.appendListeners(EventType.POST_INSERT, this);
        listeners.appendListeners(EventType.POST_UPDATE, this);
        listeners.appendListeners(EventType.POST_DELETE, this);
    }

    @Override
    public void onPostInsert(PostInsertEvent event) {
        collect(event.getEntity());
    }

    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        collect(event.getEntity());
    }

    @Override
    public void onPostDelete(PostDeleteEvent event) {
        collect(event.getEntity());
    }

    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    private void collect(Object entity) {
        Set<RealtimeChannel> audience = audienceOf(entity);
        if (audience.isEmpty() || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        Pending pending =
                TransactionSynchronizationManager.getSynchronizations().stream()
                        .filter(Pending.class::isInstance)
                        .map(Pending.class::cast)
                        .findFirst()
                        .orElse(null);
        if (pending == null) {
            pending = new Pending();
            TransactionSynchronizationManager.registerSynchronization(pending);
        }
        pending.add(audience, entity.getClass().getSimpleName());
    }

    private static Set<RealtimeChannel> audienceOf(Object entity) {
        if (entity instanceof Notification n) {
            Employee recipient = n.getRecipient();
            if (recipient != null && !Hibernate.isInitialized(recipient)) {
                return ALL; // Never query in the middle of a flush.
            }
            Role role = recipient != null ? recipient.getRole() : n.getAudienceRole();
            return role == null
                    ? ALL
                    : RealtimeChannel.of(role).<Set<RealtimeChannel>>map(Set::of).orElse(Set.of());
        }
        return AUDIENCE.getOrDefault(entity.getClass(), Set.of());
    }

    private final class Pending implements TransactionSynchronization {
        private final Map<RealtimeChannel, Set<String>> changes =
                new EnumMap<>(RealtimeChannel.class);

        void add(Set<RealtimeChannel> audience, String type) {
            audience.forEach(c -> changes.computeIfAbsent(c, k -> new TreeSet<>()).add(type));
        }

        @Override
        public void afterCommit() {
            changes.forEach(
                    (channel, types) -> {
                        try {
                            messaging.convertAndSend(channel.destination(), new Change(types));
                        } catch (RuntimeException e) {
                            // The data is saved; screens still catch up on their next reload.
                            log.warn("Could not announce a change to {}", channel, e);
                        }
                    });
        }
    }
}
