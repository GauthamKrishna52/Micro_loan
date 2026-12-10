package com.microloan.Micro_loan.notification.dto;

import java.time.Instant;
import java.util.UUID;
import com.microloan.Micro_loan.notification.entity.Notice;

public record NotificationResponse(UUID id, UUID referenceId, String destination, String message, Instant createdAt, Instant readAt) {
    public static NotificationResponse from(Notice n) {
        return new NotificationResponse(n.id, n.referenceId, n.destination, n.message, n.createdAt, n.readAt);
    }
}
