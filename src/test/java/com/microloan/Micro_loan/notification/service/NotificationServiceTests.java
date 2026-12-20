package com.microloan.Micro_loan.notification.service;

import com.microloan.Micro_loan.notification.entity.Notice;
import com.microloan.Micro_loan.notification.repository.NoticeRepository;
import com.microloan.Micro_loan.notification.repository.PushDeviceRepository;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationServiceTests {
    @ParameterizedTest
    @CsvSource({
        "REQUESTED, payer, requested money from you",
        "ACCEPTED, recipient, accepted your request",
        "DECLINED, recipient, declined your request",
        "REPORTED_PAID, recipient, reported a payment for you to confirm",
        "CONFIRMED, payer, confirmed your payment",
        "DISPUTED, payer, disputed your payment"
    })
    void savesNoticeAndPublishesPushForTheOtherParticipant(MoneyTransaction.Status status,
                                                           String audience, String action) {
        var notices = mock(NoticeRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var transaction = new MoneyTransaction();
        ReflectionTestUtils.setField(transaction, "id", UUID.randomUUID());
        var payer = user("Payer");
        var recipient = user("Recipient");
        transaction.setPayer(payer);
        transaction.setRecipient(recipient);
        transaction.setCurrency("INR");
        transaction.setAmount(new BigDecimal("12.50"));
        transaction.setNote("Private payment note");
        transaction.setStatus(status);
        UUID noticeId = UUID.randomUUID();
        User owner = audience.equals("payer") ? payer : recipient;
        User actor = owner == payer ? recipient : payer;
        String summary = actor.getName() + " " + action;
        when(notices.save(any())).thenAnswer(call -> {
            Notice notice = call.getArgument(0);
            notice.id = noticeId;
            assertEquals(owner.getId(), notice.ownerId);
            assertEquals(transaction.getId(), notice.referenceId);
            assertEquals("Activity", notice.destination);
            assertEquals(summary + " · INR 12.50", notice.message);
            return notice;
        });

        new NotificationService(notices, events).payment(transaction);
        verify(events).publishEvent(new NotificationService.Push(owner.getId(), noticeId, summary));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Alice sent you a connection request", "Alice accepted your connection request",
            "Alice declined your connection request"})
    void usesConnectionMessageAsPushBody(String message) {
        var notices = mock(NoticeRepository.class);
        var events = mock(ApplicationEventPublisher.class);
        var owner = user("Bob");
        UUID reference = UUID.randomUUID();
        UUID noticeId = UUID.randomUUID();
        when(notices.save(any())).thenAnswer(call -> {
            Notice notice = call.getArgument(0);
            notice.id = noticeId;
            assertEquals("Connections", notice.destination);
            assertEquals(reference, notice.referenceId);
            assertEquals(message, notice.message);
            return notice;
        });

        new NotificationService(notices, events).notifyUser(owner, reference, "Connections", message);

        verify(events).publishEvent(new NotificationService.Push(owner.getId(), noticeId, message));
    }

    @Test void disabledPushSkipsDeviceLookup() {
        var devices = mock(PushDeviceRepository.class);
        var service = new PushService(devices, mock(TransactionTemplate.class), "");
        service.afterCommit(new NotificationService.Push(UUID.randomUUID(), UUID.randomUUID(), "Alice requested money from you"));
        verifyNoInteractions(devices);
    }

    private User user(String name) {
        var user = new User();
        user.setName(name);
        user.setId(UUID.randomUUID());
        return user;
    }
}
