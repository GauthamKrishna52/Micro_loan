package com.microloan.Micro_loan.notification.controller;

import com.microloan.Micro_loan.notification.repository.PushDeviceRepository;
import com.microloan.Micro_loan.support.ApiTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class NotificationApiTests extends ApiTest {
    private static final String ROOT = "/api/notifications";
    @Autowired PushDeviceRepository devices;

    @Test void readsAreIdempotentAndScopedToOwner() throws Exception {
        var alice = member("alice");
        var bob = member("bob");
        connect(alice, bob);
        lend(alice, bob, "10", false);
        var inbox = call(bob, get(ROOT), 200);
        assertEquals(2, inbox.get("unread").asInt());
        String id = inbox.at("/items/0/id").asText();
        call(bob, post(ROOT + "/{id}/read", id), 200);
        var once = call(bob, get(ROOT), 200);
        assertEquals(1, once.get("unread").asInt());
        call(bob, post(ROOT + "/{id}/read", id), 200);
        assertEquals(once, call(bob, get(ROOT), 200));
        call(bob, post(ROOT + "/read-all"), 200);
        assertEquals(0, call(bob, get(ROOT), 200).get("unread").asInt());
        assertEquals(2, call(alice, get(ROOT), 200).get("unread").asInt());
        call(alice, post(ROOT + "/{id}/read", id), 404);
    }

    @Test void onlyOwnerCanRemoveRegisteredDevice() throws Exception {
        var owner = member("owner");
        var token = UUID.randomUUID().toString();
        var device = Map.of("token", token);
        call(owner, body(put(ROOT + "/device"), device), 200);
        call(member("other"), body(delete(ROOT + "/device"), device), 200);
        assertEquals(owner.getId(), devices.findById(token).orElseThrow().ownerId);
        call(owner, body(delete(ROOT + "/device"), device), 200);
        assertTrue(devices.findByOwnerId(owner.getId()).isEmpty());
    }

    @Test void invalidDeviceTokensAreRejected() throws Exception {
        var owner = member("owner");
        for (String token : new String[]{" ", "a".repeat(513)}) {
            call(owner, body(put(ROOT + "/device"), Map.of("token", token)), 400);
        }
    }
}
