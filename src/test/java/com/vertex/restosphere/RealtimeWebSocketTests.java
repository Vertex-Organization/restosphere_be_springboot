package com.vertex.restosphere;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.vertex.restosphere.common.enums.Role;
import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.entity.MenuCategory;
import com.vertex.restosphere.security.RealtimeSessions;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RealtimeWebSocketTests extends KitchenApiTestBase {

    @Value("${local.server.port}")
    int port;

    @Autowired RealtimeSessions sessions;

    private final List<StompSession> opened = new ArrayList<>();
    private final CountDownLatch dropped = new CountDownLatch(1);

    @Override
    String prefix() {
        return "realtime";
    }

    @AfterEach
    void disconnect() {
        opened.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
    }

    /** The phone app reaches the server through a tunnel, with an Origin CORS does not list. */
    @Test
    void anyOriginMayConnectBecauseTheTokenIsNotACookie() throws Exception {
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.setOrigin("https://some-tunnel.example");
        assertThat(connect(kitchenToken, handshake).isConnected()).isTrue();
    }

    @Test
    void aSavedChangeIsAnnouncedOnceWithoutAnyData() throws Exception {
        BlockingQueue<String> inbox = listen(connect(kitchenToken), "/topic/kitchen");

        String secret = "Danh muc " + UUID.randomUUID();
        tx.executeWithoutResult(
                s -> {
                    saveCategory(secret);
                    saveCategory(secret + " 2");
                });

        assertThat(inbox.poll(2, TimeUnit.SECONDS)).isEqualTo("{\"changed\":[\"MenuCategory\"]}");
        assertThat(inbox.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void aRolledBackChangeIsNotAnnounced() throws Exception {
        BlockingQueue<String> inbox = listen(connect(kitchenToken), "/topic/kitchen");

        tx.executeWithoutResult(
                s -> {
                    em.persist(category("Rolled back " + UUID.randomUUID()));
                    em.flush();
                    s.setRollbackOnly();
                });

        assertThat(inbox.poll(1, TimeUnit.SECONDS)).isNull();
    }

    /** Reading takes the restaurant lock too; announcing it would make screens reload forever. */
    @Test
    void readingDoesNotAnnounceAnything() throws Exception {
        BlockingQueue<String> inbox = listen(connect(kitchenToken), "/topic/kitchen");

        ok(call(HttpMethod.GET, "/orders", kitchenToken, null));
        ok(
                mockMvc.perform(
                        request(HttpMethod.GET, "/api/v1/workspaces/kitchen")
                                .header(HttpHeaders.AUTHORIZATION, kitchenToken)));

        assertThat(inbox.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void aConnectionNeedsAValidTokenOfAnEnabledEmployee() {
        assertThatThrownBy(() -> connect(null)).isNotNull();
        assertThatThrownBy(() -> connect("Bearer not-a-token")).isNotNull();

        kitchen.setEnabled(false);
        users.saveAndFlush(kitchen);
        assertThatThrownBy(() -> connect(kitchenToken)).isNotNull();
    }

    @Test
    void anAdministratorHasNoChannelYet() throws Exception {
        Employee admin = saveUser(prefix() + "-admin@restosphere.test", Role.ADMIN);
        String token = bearer(admin.getEmail());
        assertThatThrownBy(() -> connect(token)).isNotNull();
    }

    @Test
    void anotherRolesChannelIsRefused() throws Exception {
        for (String destination : List.of("/topic/cashier", "/topic/*", "/topic/**")) {
            StompSession session = connect(kitchenToken);
            BlockingQueue<String> inbox = listen(session, destination);
            tx.executeWithoutResult(s -> saveCategory("Other " + UUID.randomUUID()));
            assertThat(inbox.poll(1, TimeUnit.SECONDS)).as(destination).isNull();
            assertThat(session.isConnected()).as(destination).isFalse();
        }
    }

    @Test
    void aDeviceCannotPublish() throws Exception {
        BlockingQueue<String> inbox = listen(connect(kitchenToken), "/topic/kitchen");
        StompSession sender = connect(kitchenToken);

        sender.send("/topic/kitchen", "fake".getBytes(StandardCharsets.UTF_8));

        assertThat(inbox.poll(1, TimeUnit.SECONDS)).isNull();
        assertThat(sender.isConnected()).isFalse();
    }

    @Test
    void theConnectionClosesWhenItsTokenExpires() throws Exception {
        StompSession session = connect(kitchenToken);

        sessions.closeExpired(Instant.now());
        assertThat(session.isConnected()).isTrue();

        sessions.closeExpired(Instant.now().plus(Duration.ofDays(1)));
        assertThat(dropped.await(5, TimeUnit.SECONDS)).isTrue();
    }

    private void saveCategory(String name) {
        MenuCategory value = category(name);
        em.persist(value);
        created.add(value);
    }

    private static MenuCategory category(String name) {
        MenuCategory value = new MenuCategory();
        value.setName(name);
        return value;
    }

    private StompSession connect(String token) throws Exception {
        return connect(token, new WebSocketHttpHeaders());
    }

    private StompSession connect(String token, WebSocketHttpHeaders handshake) throws Exception {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new SimpleMessageConverter());
        StompHeaders headers = new StompHeaders();
        if (token != null) headers.add("Authorization", token);
        StompSession session =
                client.connectAsync(
                                "ws://localhost:" + port + "/api/v1/ws",
                                handshake,
                                headers,
                                new StompSessionHandlerAdapter() {
                                    @Override
                                    public void handleTransportError(StompSession s, Throwable e) {
                                        dropped.countDown();
                                    }

                                    @Override
                                    public void handleException(
                                            StompSession s,
                                            StompCommand c,
                                            StompHeaders h,
                                            byte[] payload,
                                            Throwable e) {}
                                })
                        .get(5, TimeUnit.SECONDS);
        opened.add(session);
        return session;
    }

    private BlockingQueue<String> listen(StompSession session, String destination)
            throws InterruptedException {
        BlockingQueue<String> inbox = new LinkedBlockingQueue<>();
        session.subscribe(
                destination,
                new StompFrameHandler() {
                    @Override
                    public Type getPayloadType(StompHeaders headers) {
                        return byte[].class;
                    }

                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        inbox.add(new String((byte[]) payload, StandardCharsets.UTF_8));
                    }
                });
        // The simple broker sends no receipt, so give the SUBSCRIBE frame time to arrive.
        Thread.sleep(300);
        return inbox;
    }
}
