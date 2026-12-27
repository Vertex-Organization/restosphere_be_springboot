package com.vertex.restosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vertex.restosphere.common.enums.TableStatus;
import com.vertex.restosphere.entity.*;
import com.vertex.restosphere.service.PayosGateway;
import com.vertex.restosphere.service.PayosPayments;
import com.vertex.restosphere.service.RestaurantLock;
import com.vertex.restosphere.service.WorkspaceStore;
import com.vertex.restosphere.service.impl.FakePayosGateway;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** T11: the payOS poll asks the gateway outside the restaurant lock, so a slow gateway blocks nobody. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class PayosReconcileLockTests {
    @Autowired WorkspaceStore db;
    @Autowired PayosPayments payosPayments;
    @Autowired RestaurantLock lock;
    @Autowired TransactionTemplate tx;
    @MockitoSpyBean PayosGateway gateway;

    final java.util.List<Object> created = new java.util.ArrayList<>();

    @AfterEach
    void cleanUp() {
        Mockito.reset(gateway);
        tx.executeWithoutResult(
                s -> {
                    for (var p : db.query(Payment.class, "from Payment p where p.payosOrderCode is not null"))
                        db.remove(p);
                    db.flush();
                    for (int i = created.size() - 1; i >= 0; i--) {
                        var e = created.get(i);
                        var id = ((com.vertex.restosphere.entity.ImmutableEntity) e).getId();
                        var managed = db.get(e.getClass(), id.toString());
                        db.remove(managed);
                        db.flush();
                    }
                });
        created.clear();
    }

    long pendingLink() {
        return tx.execute(
                s -> {
                    var area = new Area();
                    area.setName("Lock " + UUID.randomUUID());
                    db.save(area);
                    var table = new RestaurantTable();
                    table.setArea(area);
                    table.setCode("L-" + UUID.randomUUID().toString().substring(0, 8));
                    table.setCapacity(2);
                    table.setStatus(TableStatus.OCCUPIED);
                    db.save(table);
                    var bill = new Bill();
                    bill.setCode("LK-" + UUID.randomUUID().toString().substring(0, 8));
                    bill.setSubtotal(new BigDecimal("100000"));
                    bill.setTotal(new BigDecimal("100000"));
                    db.save(bill);
                    var session = new TableSession();
                    session.setBill(bill);
                    session.setTable(table);
                    session.setGuestCount(2);
                    session.setStartedAt(Instant.now());
                    db.save(session);
                    var link = new Payment();
                    link.setBill(bill);
                    link.setAmount(new BigDecimal("100000"));
                    link.setMethod(Payment.Method.PAYOS);
                    link.setStatus(Payment.Status.PENDING);
                    long code = 9_000_000_000L + (long) (Math.random() * 1_000_000);
                    link.setPayosOrderCode(code);
                    db.save(link);
                    created.add(area);
                    created.add(table);
                    created.add(bill);
                    created.add(session);
                    ((FakePayosGateway) realGateway()).createLink(
                            new PayosGateway.LinkRequest(code, 100000, "t", Instant.now().plusSeconds(600)));
                    return code;
                });
    }

    PayosGateway realGateway() {
        return org.springframework.test.util.AopTestUtils.getUltimateTargetObject(gateway);
    }

    @Test
    void aSlowGatewayDoesNotHoldTheRestaurantLockWhileItIsBeingAsked() throws Exception {
        pendingLink();
        var asking = new java.util.concurrent.CountDownLatch(1);
        Mockito.doAnswer(
                        inv -> {
                            asking.countDown();
                            Thread.sleep(2000);
                            return inv.callRealMethod();
                        })
                .when(gateway)
                .status(Mockito.anyLong());

        var poll = CompletableFuture.supplyAsync(() -> payosPayments.reconcilePending());
        assertTrue(asking.await(10, TimeUnit.SECONDS), "the poll never reached the gateway");

        long start = System.nanoTime();
        var other =
                CompletableFuture.supplyAsync(
                        () -> {
                            tx.executeWithoutResult(s -> lock.acquire());
                            return Duration.ofNanos(System.nanoTime() - start);
                        });
        Duration waited = other.get(10, TimeUnit.SECONDS);
        poll.get(15, TimeUnit.SECONDS);

        assertTrue(
                waited.toMillis() < 1000,
                "another operation waited " + waited.toMillis() + " ms for the lock while payOS was slow");
    }

    @Test
    void aPaidLinkIsStillSettledAfterTheGatewayAnswers() {
        long code = pendingLink();
        ((FakePayosGateway) realGateway()).markPaid(code);

        int settled = payosPayments.reconcilePending();

        assertEquals(1, settled);
        var p = tx.execute(s -> db.query(Payment.class, "from Payment p where p.payosOrderCode=?1", code).getFirst().getStatus());
        assertEquals(Payment.Status.COMPLETED, p);
    }

    @Test
    void anUnreachableGatewayLeavesTheLinkWaitingForTheNextRound() {
        long code = pendingLink();
        var calls = new AtomicInteger();
        Mockito.doAnswer(
                        inv -> {
                            calls.incrementAndGet();
                            throw new com.vertex.restosphere.exception.ApiException(
                                    org.springframework.http.HttpStatus.BAD_GATEWAY, "down");
                        })
                .when(gateway)
                .status(Mockito.anyLong());

        int settled = payosPayments.reconcilePending();

        assertEquals(0, settled);
        assertTrue(calls.get() >= 1);
        var p = tx.execute(s -> db.query(Payment.class, "from Payment p where p.payosOrderCode=?1", code).getFirst().getStatus());
        assertEquals(Payment.Status.PENDING, p);
        assertFalse(code == 0);
    }
}
