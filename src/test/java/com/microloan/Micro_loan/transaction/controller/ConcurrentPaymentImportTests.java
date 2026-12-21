package com.microloan.Micro_loan.transaction.controller;

import com.microloan.Micro_loan.support.ApiTest;
import com.microloan.Micro_loan.transaction.dto.PaymentImportRequest;
import com.microloan.Micro_loan.transaction.dto.PaymentImportRequest.Direction;
import com.microloan.Micro_loan.transaction.dto.PaymentImportRequest.PaymentStatus;
import com.microloan.Micro_loan.transaction.service.PaymentImportService;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("h2")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:importRace;MODE=PostgreSQL;LOCK_TIMEOUT=10000",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@DirtiesContext
class ConcurrentPaymentImportTests extends ApiTest {
    @Autowired PaymentImportService imports;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void bothFriendsImportSameTransferAtOnce() throws Exception {
        var payer = member("payer");
        var recipient = member("recipient");
        connect(payer, recipient);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var sent = pool.submit(() -> race(payer, recipient.getId(), Direction.SENT, barrier));
            var received = pool.submit(() -> race(recipient, payer.getId(), Direction.RECEIVED, barrier));
            var results = List.of(sent.get(20, TimeUnit.SECONDS), received.get(20, TimeUnit.SECONDS));
            assertEquals(List.of(200, 409), results.stream().sorted().toList());
            assertEquals(1, transactions.history(payer.getEmail()).size());
        }
    }

    private int race(User reporter, UUID other, Direction direction, CyclicBarrier barrier) throws Exception {
        var draft = request(other, direction, null);
        var preview = imports.preview(reporter.getEmail(), draft);
        assertTrue(preview.canSubmit());
        barrier.await(10, TimeUnit.SECONDS);
        try {
            imports.submit(reporter.getEmail(), request(other, direction, preview.previewId()));
            return 200;
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        }
    }

    private PaymentImportRequest request(UUID other, Direction direction, String previewId) {
        return new PaymentImportRequest(other, BigDecimal.TEN, "INR", direction, PaymentStatus.SUCCESS,
                "012345678901", null, null, false, null, null, previewId, false);
    }
}
