package com.microloan.Micro_loan.user.controller;

import com.microloan.Micro_loan.support.ApiTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class UserApiTests extends ApiTest {
    @Test void profileNormalizesAndClearsUpi() throws Exception {
        var user = member("alice");
        call(user, body(put("/api/users/me"), Map.of("name", "  Alicia ", "upiId", "Alice_1@Bank")), 200);
        var profile = call(user, get("/api/users/me"), 200);
        assertEquals("Alicia", profile.get("name").asText());
        assertEquals("alice_1@bank", profile.get("upiId").asText());
        assertFalse(profile.has("password"));
        call(user, body(put("/api/users/me"), Map.of("name", "Alicia", "upiId", "")), 200);
        assertTrue(call(user, get("/api/users/me"), 200).path("upiId").asText("").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "name@@bank", "@bank", "name@", "space here@bank"})
    void rejectsMalformedUpi(String upi) throws Exception {
        call(member("alice"), body(put("/api/users/me"), Map.of("name", "Alice", "upiId", upi)), 400);
    }

    @Test void searchHidesPrivateFieldsAndExcludesSelf() throws Exception {
        var alice = member("alice");
        var bob = member("bob");
        bob.setUpiId("bob@bank");
        bob.setName("Unique" + bob.getId());
        for (String query : new String[]{bob.getUsername().toUpperCase(), bob.getEmail(), bob.getName()}) {
            var results = call(alice, get("/api/users/search").param("q", " " + query + " "), 200);
            assertEquals(1, results.size());
            var result = results.get(0);
            assertEquals(bob.getId().toString(), result.get("id").asText());
            assertFalse(result.has("email"));
            assertFalse(result.has("password"));
            assertTrue(result.path("upiId").asText("").isEmpty());
        }
        assertTrue(call(alice, get("/api/users/search").param("q", alice.getEmail()), 200).isEmpty());
    }

    @Test void searchRejectsEmptyAndOversizedQueries() throws Exception {
        var user = member("alice");
        call(user, get("/api/users/search").param("q", "  "), 400);
        call(user, get("/api/users/search").param("q", "x".repeat(81)), 400);
    }
}
