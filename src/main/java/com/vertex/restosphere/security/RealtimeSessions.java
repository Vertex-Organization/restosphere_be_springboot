package com.vertex.restosphere.security;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

/** Đóng kết nối khi access token hết hạn; thiết bị tự nối lại bằng token mới. */
@Slf4j
@Component
public class RealtimeSessions implements WebSocketHandlerDecoratorFactory {

    private static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4001, "Token expired");

    private final Map<String, WebSocketSession> open = new ConcurrentHashMap<>();
    private final Map<String, Instant> expiries = new ConcurrentHashMap<>();

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                open.put(session.getId(), session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status)
                    throws Exception {
                open.remove(session.getId());
                expiries.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    void expireAt(String sessionId, Instant expiresAt) {
        expiries.put(sessionId, expiresAt);
        // The socket may have closed while the CONNECT frame was being checked.
        if (!open.containsKey(sessionId)) {
            expiries.remove(sessionId);
        }
    }

    @Scheduled(fixedDelay = 5000)
    void closeExpired() {
        closeExpired(Instant.now());
    }

    public void closeExpired(Instant now) {
        expiries.forEach(
                (id, expiresAt) -> {
                    WebSocketSession session = open.get(id);
                    if (session == null || expiresAt.isAfter(now)) {
                        return;
                    }
                    try {
                        session.close(TOKEN_EXPIRED);
                    } catch (IOException e) {
                        log.debug("Could not close expired realtime session", e);
                    }
                });
    }
}
