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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NotificationServiceTests {
    @ParameterizedTest
    @CsvSource({
        "REQUESTED, payer, requested money",
        "ACCEPTED, recipient, accepted",
        "DECLINED, recipient, declined",
        "REPORTED_PAID, recipient, reported",
        "CONFIRMED, payer, confirmed",
        "DISPUTED, payer, disputed"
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
        transaction.setStatus(status);
        UUID noticeId = UUID.randomUUID();
        User owner = audience.equals("payer") ? payer : recipient;
        User actor = owner == payer ? recipient : payer;
        when(notices.save(any())).thenAnswer(call -> {
            Notice notice = call.getArgument(0);
            notice.id = noticeId;
            assertEquals(owner.getId(), notice.ownerId);
            assertEquals(transaction.getId(), notice.referenceId);
            assertTrue(notice.message.startsWith(actor.getName() + " " + action));
            assertTrue(notice.message.endsWith("INR 12.50"));
            return notice;
        });

        new NotificationService(notices, events).payment(transaction);
        verify(events).publishEvent(new NotificationService.Push(owner.getId(), noticeId, "Activity"));
    }

    @Test void disabledPushSkipsDeviceLookup() {
        var devices = mock(PushDeviceRepository.class);
        var service = new PushService(devices, mock(TransactionTemplate.class), "");
        service.afterCommit(new NotificationService.Push(UUID.randomUUID(), UUID.randomUUID(), "Activity"));
        verifyNoInteractions(devices);
    }

    private User user(String name) {
        var user = new User();
        user.setName(name);
        user.setId(UUID.randomUUID());
        return user;
    }
}
