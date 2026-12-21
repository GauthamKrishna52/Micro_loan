package com.microloan.Micro_loan.notification.service;

import com.microloan.Micro_loan.notification.entity.Notice;
import com.microloan.Micro_loan.notification.repository.NoticeRepository;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.user.entity.User;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Service
public class NotificationService {
    private final NoticeRepository notices;
    private final ApplicationEventPublisher events;

    public NotificationService(NoticeRepository notices, ApplicationEventPublisher events) {
        this.notices = notices;
        this.events = events;
    }

    public void payment(MoneyTransaction tx) {
        boolean byRecipient = switch (tx.getStatus()) {
            case REQUESTED, CONFIRMED, DISPUTED -> true;
            default -> false;
        };
        String action = switch (tx.getStatus()) {
            case REQUESTED -> "requested money from you";
            case ACCEPTED -> "accepted your request";
            case DECLINED -> "declined your request";
            case REPORTED_PAID -> "reported a payment for you to confirm";
            case CONFIRMED -> "confirmed your payment";
            case DISPUTED -> "disputed your payment";
        };
        if (tx.isRecipientReporter()) {
            byRecipient = tx.getStatus() == MoneyTransaction.Status.REPORTED_PAID;
            action = switch (tx.getStatus()) {
                case REPORTED_PAID -> "reported receiving money from you. Confirm or dispute";
                case CONFIRMED -> "confirmed sending your payment";
                case DISPUTED -> "disputed your receipt report";
                default -> action;
            };
        }
        User actor = byRecipient ? tx.getRecipient() : tx.getPayer();
        User owner = byRecipient ? tx.getPayer() : tx.getRecipient();
        String summary = actor.getName() + " " + action;
        notifyUser(owner, tx.getId(), "Activity",
                summary + " · " + tx.getCurrency() + " " + tx.getAmount().toPlainString(), summary);
    }

    public void notifyUser(User owner, UUID reference, String destination, String message) {
        notifyUser(owner, reference, destination, message, message);
    }

    private void notifyUser(User owner, UUID reference, String destination, String message, String pushBody) {
        Notice n = new Notice();
        n.ownerId = owner.getId();
        n.referenceId = reference;
        n.destination = destination;
        n.message = message;
        notices.save(n);
        events.publishEvent(new Push(n.ownerId, n.id, pushBody));
    }

    public record Push(UUID owner, UUID id, String body) {}
}
