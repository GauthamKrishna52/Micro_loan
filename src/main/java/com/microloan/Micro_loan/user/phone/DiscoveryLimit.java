package com.microloan.Micro_loan.user.phone;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class DiscoveryLimit {
    private final Map<UUID, Integer> usage = new HashMap<>();
    private long window;

    // Per instance. Include phone claims because conflicts can also reveal account membership.
    synchronized void charge(UUID userId, int cost) {
        long hour = Instant.now().getEpochSecond() / 3600;
        if (hour != window) {
            usage.clear();
            window = hour;
        }
        int total = usage.getOrDefault(userId, 0) + cost;
        if (total > 5000) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Phone lookup limit reached");
        }
        usage.put(userId, total);
    }
}
