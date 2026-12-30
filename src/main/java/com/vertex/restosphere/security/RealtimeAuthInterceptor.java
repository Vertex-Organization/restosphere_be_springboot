package com.vertex.restosphere.security;

import com.vertex.restosphere.entity.Employee;
import com.vertex.restosphere.repository.EmployeeRepository;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Kiểm tra access token ở khung CONNECT và chỉ cho nghe đúng kênh của vai trò. Thiết bị không được
 * gửi tin: mọi thao tác ghi đi qua REST API.
 */
@Component
@RequiredArgsConstructor
public class RealtimeAuthInterceptor implements ChannelInterceptor {

    private static final String BEARER = "Bearer ";
    private static final String CHANNEL_ATTRIBUTE = "realtimeChannel";

    private final JwtDecoder jwtDecoder;
    private final EmployeeRepository employees;
    private final RealtimeSessions sessions;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor frame =
                MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (frame == null || frame.getCommand() == null) {
            return message; // Heartbeat.
        }
        StompCommand command = frame.getCommand();
        switch (command) {
            case CONNECT, STOMP -> connect(frame);
            case SUBSCRIBE -> subscribe(frame);
            case UNSUBSCRIBE, DISCONNECT -> {}
            default -> throw denied("Frame not allowed");
        }
        return message;
    }

    private void connect(StompHeaderAccessor frame) {
        String header = frame.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith(BEARER)) {
            throw denied("Missing token");
        }
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(header.substring(BEARER.length()));
        } catch (JwtException e) {
            throw denied("Invalid token");
        }
        Employee user =
                employees
                        .findById(CurrentUserService.idOf(jwt))
                        .filter(Employee::isEnabled)
                        .orElseThrow(() -> denied("Account unavailable"));
        RealtimeChannel allowed =
                RealtimeChannel.of(user.getRole())
                        .orElseThrow(() -> denied("Role has no realtime channel"));
        Instant expiresAt = jwt.getExpiresAt();
        if (expiresAt == null) {
            throw denied("Invalid token");
        }
        attributes(frame).put(CHANNEL_ATTRIBUTE, allowed);
        sessions.expireAt(frame.getSessionId(), expiresAt);
    }

    private void subscribe(StompHeaderAccessor frame) {
        // Exact match: the simple broker also accepts patterns such as /topic/*.
        if (!(attributes(frame).get(CHANNEL_ATTRIBUTE) instanceof RealtimeChannel allowed)
                || !allowed.destination().equals(frame.getDestination())) {
            throw denied("Channel not allowed");
        }
    }

    private static Map<String, Object> attributes(StompHeaderAccessor frame) {
        Map<String, Object> attributes = frame.getSessionAttributes();
        if (attributes == null) {
            throw denied("Session unavailable");
        }
        return attributes;
    }

    private static MessageDeliveryException denied(String reason) {
        return new MessageDeliveryException(reason);
    }
}
