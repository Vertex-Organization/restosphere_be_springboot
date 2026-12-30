package com.vertex.restosphere.security;

import com.vertex.restosphere.common.enums.Role;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/** Kênh báo "có thay đổi" của từng nhóm màn hình nhân viên. */
public enum RealtimeChannel {
    KITCHEN("/topic/kitchen", Set.of(Role.KITCHEN)),
    CASHIER("/topic/cashier", Set.of(Role.CASHIER)),
    MANAGER("/topic/manager", Set.of(Role.MANAGER)),
    STAFF("/topic/staff", Set.of(Role.RECEPTIONIST, Role.WAITER));

    private final String destination;
    private final Set<Role> roles;

    RealtimeChannel(String destination, Set<Role> roles) {
        this.destination = destination;
        this.roles = roles;
    }

    public String destination() {
        return destination;
    }

    public static Optional<RealtimeChannel> of(Role role) {
        return Arrays.stream(values()).filter(c -> c.roles.contains(role)).findFirst();
    }
}
