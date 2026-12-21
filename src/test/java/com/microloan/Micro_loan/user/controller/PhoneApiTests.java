package com.microloan.Micro_loan.user.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.microloan.Micro_loan.support.ApiTest;
import com.microloan.Micro_loan.user.entity.User;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "PHONE_LOOKUP_SECRET=test-only-phone-lookup-secret-32-characters")
class PhoneApiTests extends ApiTest {
    private static final String PHONE = "/api/users/phone";
    private static final String MATCH = "/api/users/contacts/match";
    private static final String VISIBILITY = "/api/users/discoverability";
    private static final String NUMBER = "9876543210";

    private JsonNode save(User user, String number) throws Exception {
        return call(user, body(put(PHONE), Map.of("phoneNumber", number, "discoverable", true)), 200);
    }

    private JsonNode match(User user, String... numbers) throws Exception {
        return call(user, body(post(MATCH), Map.of("phoneNumbers", List.of(numbers))), 200);
    }

    @Test void requiresAuthentication() throws Exception {
        mvc.perform(get(PHONE)).andExpect(status().isUnauthorized());
        mvc.perform(body(post(MATCH), Map.of("phoneNumbers", List.of(NUMBER))))
                .andExpect(status().isUnauthorized());
    }

    @Test void optInIsIndependentOfHavingContactsOrAPhone() throws Exception {
        var alice = member("alice");
        var bob = member("bob");
        call(bob, body(patch(VISIBILITY), Map.of("discoverable", true)), 409);
        var settings = call(bob, body(put(PHONE), Map.of("phoneNumber", NUMBER)), 200);
        assertFalse(settings.get("discoverable").asBoolean());
        assertEquals("3210", settings.get("lastFour").asText());
        assertFalse(settings.get("verified").asBoolean());
        assertTrue(match(alice, NUMBER).isEmpty());
        call(bob, body(patch(VISIBILITY), Map.of("discoverable", true)), 200);
        assertEquals(1, match(alice, NUMBER).size());
        call(bob, body(patch(VISIBILITY), Map.of("discoverable", false)), 200);
        assertTrue(match(alice, NUMBER).isEmpty());
    }

    @Test void matchesOnlyEligibleAccountsInInputOrderWithoutPrivateFields() throws Exception {
        var alice = member("alice");
        var bob = member("bob");
        var carol = member("carol");
        var disabled = member("disabled");
        save(alice, "8765432109");
        save(bob, "+91 98765-43210");
        save(carol, "+44 7700 900123");
        save(disabled, "7654321098");
        disabled.setEnabled(false);
        var results = match(alice, "bad", "8765432109", "00447700900123", "09876543210",
                NUMBER, "7654321098", "9000000000");
        assertEquals(2, results.size());
        assertEquals(carol.getId().toString(), results.get(0).get("id").asText());
        assertEquals(2, results.get(0).get("index").asInt());
        assertEquals(json.valueToTree(Map.of("id", bob.getId().toString(), "username", bob.getUsername(),
                "name", bob.getName(), "index", 3, "verified", false)), results.get(1));
        assertTrue(call(alice, get("/api/connections"), 200).isEmpty());
        var search = call(alice, get("/api/users/search").param("q", bob.getUsername()), 200);
        assertFalse(search.get(0).has("lastFour"));
        assertFalse(search.get(0).has("lookupHash"));
    }

    @Test void duplicateClaimCannotReplaceAnotherUsersNumber() throws Exception {
        var alice = member("alice");
        var bob = member("bob");
        save(alice, NUMBER);
        save(bob, "8765432109");
        call(bob, body(put(PHONE), Map.of("phoneNumber", "919876543210")), 409);
        assertEquals("2109", call(bob, get(PHONE), 200).get("lastFour").asText());
        assertEquals(1, match(bob, NUMBER).size());
    }

    @Test void replacementResetsConsentAndRemovalReleasesNumber() throws Exception {
        var alice = member("alice");
        var bob = member("bob");
        save(bob, NUMBER);
        call(bob, body(put(PHONE), Map.of("phoneNumber", "8765432109")), 200);
        assertTrue(match(alice, NUMBER, "8765432109").isEmpty());
        save(bob, "8765432109");
        call(bob, delete(PHONE), 204);
        assertTrue(match(alice, "8765432109").isEmpty());
        assertTrue(call(bob, get(PHONE), 200).path("lastFour").asText("").isEmpty());
        save(alice, "8765432109");
    }

    @Test void rejectsBadRequestsAndBoundsLookupVolume() throws Exception {
        var alice = member("alice");
        for (String invalid : List.of("123", "+91 1234567890", "9abc876543210", "1".repeat(41))) {
            call(alice, body(put(PHONE), Map.of("phoneNumber", invalid)), 400);
        }
        call(alice, body(post(MATCH), Map.of("phoneNumbers", Collections.nCopies(501, NUMBER))), 400);
        var batch = Map.of("phoneNumbers", Collections.nCopies(500, "bad"));
        for (int i = 0; i < 10; i++) call(alice, body(post(MATCH), batch), 200);
        call(alice, body(post(MATCH), batch), 429);
    }
}
