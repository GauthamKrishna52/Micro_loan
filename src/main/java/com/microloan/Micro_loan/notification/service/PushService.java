package com.microloan.Micro_loan.notification.service;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.*;
import com.google.firebase.messaging.*;
import com.microloan.Micro_loan.notification.repository.PushDeviceRepository;
import java.io.FileInputStream;
import java.io.IOException;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PushService {
    private final PushDeviceRepository devices;
    private final TransactionTemplate transactions;
    private final String credentials;
    private FirebaseMessaging messaging;

    public PushService(PushDeviceRepository devices, TransactionTemplate transactions,
                       @Value("${FCM_CREDENTIALS_PATH:}") String credentials) {
        this.devices = devices;
        this.transactions = transactions;
        this.credentials = credentials;
    }

    private synchronized FirebaseMessaging client() throws IOException {
        if (messaging == null) {
            try (var input = new FileInputStream(credentials)) {
                var options = FirebaseOptions.builder().setCredentials(GoogleCredentials.fromStream(input)).build();
                messaging = FirebaseMessaging.getInstance(FirebaseApp.initializeApp(options, "owe"));
            }
        }
        return messaging;
    }

    @TransactionalEventListener
    public void afterCommit(NotificationService.Push push) {
        if (credentials.isBlank()) {
            LoggerFactory.getLogger(PushService.class).warn("Push disabled: FCM_CREDENTIALS_PATH is missing");
            return;
        }
        Thread.startVirtualThread(() -> {
            var registeredDevices = devices.findByOwnerId(push.owner());
            if (registeredDevices.isEmpty()) {
                LoggerFactory.getLogger(PushService.class).warn("Push skipped: recipient has no registered devices");
            }
            for (var device : registeredDevices) {
                try {
                    String body = push.destination().equals("Connections")
                            ? "You have a connection update." : "You have a payment update.";
                    client().send(Message.builder().setToken(device.token)
                            .setNotification(Notification.builder().setTitle("Owe").setBody(body).build())
                            .setAndroidConfig(AndroidConfig.builder().setPriority(AndroidConfig.Priority.HIGH).setNotification(AndroidNotification.builder()
                                    .setChannelId("owe").setColor("#087448").build()).build())
                            .putData("noticeId", push.id().toString()).build());
                    LoggerFactory.getLogger(PushService.class).info("Push accepted by Firebase");
                } catch (FirebaseMessagingException e) {
                    if (e.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED) {
                        transactions.executeWithoutResult(status -> devices.deleteByTokenAndOwnerId(device.token, push.owner()));
                    } else {
                        LoggerFactory.getLogger(PushService.class).warn("Push failed: {}", e.getMessagingErrorCode());
                    }
                } catch (Exception e) {
                    LoggerFactory.getLogger(PushService.class).warn("Push unavailable: {}", e.getClass().getSimpleName());
                }
            }
        });
    }
}
