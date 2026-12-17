package com.microloan.Micro_loan.connection.controller;

import com.microloan.Micro_loan.support.ApiTest;
import com.microloan.Micro_loan.user.entity.User;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class ConnectionApiTests extends ApiTest {
    private static final String ROOT = "/api/connections";
    private static final String REQUESTS = ROOT + "/requests";
    private User alice, bob;

    @BeforeEach
    void members() {
        alice = member("alice");
        bob = member("bob");
    }

    private String invite() throws Exception {
        var result = call(alice, body(post(REQUESTS), Map.of("userId", bob.getId())), 201);
        assertEquals("PENDING", result.get("status").asText());
        return result.get("id").asText();
    }

    @Test void acceptanceMakesBothUsersVisibleAndRemovalSplitsThem() throws Exception {
        String id = invite();
        assertEquals(id, call(bob, get(REQUESTS + "/incoming"), 200).get(0).get("id").asText());
        assertEquals(id, call(alice, get(REQUESTS + "/outgoing"), 200).get(0).get("id").asText());
        call(bob, post(REQUESTS + "/{id}/accept", id), 200);
        assertEquals(bob.getId().toString(), call(alice, get(ROOT), 200).get(0).get("userId").asText());
        assertEquals(alice.getId().toString(), call(bob, get(ROOT), 200).get(0).get("userId").asText());
        call(alice, delete(ROOT + "/{id}", bob.getId()), 204);
        assertTrue(call(bob, get(ROOT), 200).isEmpty());
    }

    @Test void declineAllowsANewInvitation() throws Exception {
        var result = call(bob, post(REQUESTS + "/{id}/decline", invite()), 200);
        assertEquals("DECLINED", result.get("status").asText());
        assertTrue(call(alice, get(ROOT), 200).isEmpty());
        invite();
    }

    @ParameterizedTest
    @ValueSource(strings = {"accept", "decline"})
    void onlyRecipientCanRespond(String action) throws Exception {
        call(alice, post(REQUESTS + "/{id}/{action}", invite(), action), 403);
    }

    @Test void rejectsSelf() throws Exception {
        call(alice, body(post(REQUESTS), Map.of("userId", alice.getId())), 400);
    }

    @Test void rejectsUnknownUser() throws Exception {
        call(alice, body(post(REQUESTS), Map.of("userId", UUID.randomUUID())), 404);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectsReverseInviteWhilePendingOrConnected(boolean accepted) throws Exception {
        String id = invite();
        if (accepted) call(bob, post(REQUESTS + "/{id}/accept", id), 200);
        call(bob, body(post(REQUESTS), Map.of("userId", alice.getId())), 409);
    }

    @Test void cannotRespondTwice() throws Exception {
        String id = invite();
        call(bob, post(REQUESTS + "/{id}/accept", id), 200);
        call(bob, post(REQUESTS + "/{id}/decline", id), 409);
    }

    @Test void outstandingSharedLoanBlocksRemoval() throws Exception {
        connect(alice, bob);
        lend(alice, bob, "0.01", false);
        call(bob, delete(ROOT + "/{id}", alice.getId()), 409);
    }
}
