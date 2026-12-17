package com.microloan.Micro_loan.auth.controller;

import com.microloan.Micro_loan.support.ApiTest;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthApiTests extends ApiTest {
    private final String username = "test_" + UUID.randomUUID().toString().substring(0, 8);
    private final String email = username + "@example.org";
    private final String password = "test-password";

    private Map<String, String> registration(String handle, String address) {
        return Map.of("name", "Test", "username", handle, "email", address, "password", password);
    }

    private Cookie register() throws Exception {
        var response = mvc.perform(body(post("/api/auth/register"), registration(username, email)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        Cookie cookie = response.getCookies()[0];
        assertTrue(cookie.isHttpOnly());
        assertTrue(cookie.getMaxAge() > 0);
        assertTrue(json.readTree(response.getContentAsByteArray()).path("refreshToken").asText("").isEmpty());
        return cookie;
    }

    @Test void mobileLoginRotatesTokensAndRejectsReplay() throws Exception {
        register();
        var login = mvc.perform(body(post("/api/auth/login"), Map.of("email", email, "password", password))
                .header("X-Client-Type", "mobile")).andExpect(status().isOk()).andReturn().getResponse();
        String original = json.readTree(login.getContentAsByteArray()).get("refreshToken").asText();
        assertFalse(original.isBlank());
        var rotated = mvc.perform(body(post("/api/auth/refresh"), Map.of("refreshToken", original))
                .header("X-Client-Type", "mobile")).andExpect(status().isOk()).andReturn().getResponse();
        var tokens = json.readTree(rotated.getContentAsByteArray());
        assertNotEquals(original, tokens.get("refreshToken").asText());
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + tokens.get("token").asText()))
                .andExpect(status().isOk());
        mvc.perform(body(post("/api/auth/refresh"), Map.of("refreshToken", original)))
                .andExpect(status().isUnauthorized());
    }

    @Test void browserRefreshAndLogoutClearTheSessionCookie() throws Exception {
        Cookie initial = register();
        var refreshed = mvc.perform(post("/api/auth/refresh").cookie(initial))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie current = refreshed.getCookie(initial.getName());
        assertNotEquals(initial.getValue(), current.getValue());
        var logout = mvc.perform(post("/api/auth/logout").cookie(current))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals(0, logout.getCookie(initial.getName()).getMaxAge());
        mvc.perform(post("/api/auth/refresh").cookie(current)).andExpect(status().isUnauthorized());
    }

    @Test void missingRefreshTokenIsUnauthorized() throws Exception {
        mvc.perform(post("/api/auth/refresh")).andExpect(status().isUnauthorized());
    }

    @Test void wrongPasswordIsUnauthorized() throws Exception {
        register();
        mvc.perform(body(post("/api/auth/login"), Map.of("email", email, "password", "incorrect")))
                .andExpect(status().isUnauthorized());
    }

    @Test void rejectsDuplicateEmail() throws Exception {
        register();
        mvc.perform(body(post("/api/auth/register"), registration(username + "_2", email)))
                .andExpect(status().isConflict());
    }

    @Test void usernameUniquenessIgnoresCase() throws Exception {
        register();
        mvc.perform(body(post("/api/auth/register"), registration(username.toUpperCase(), "second_" + email)))
                .andExpect(status().isConflict());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ab", "has spaces", "bad!", "abcdefghijklmnopqrstuvwxyz12345"})
    void invalidUsername(String handle) throws Exception {
        mvc.perform(body(post("/api/auth/register"), registration(handle, email)))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/users/me", "/api/transactions", "/api/connections", "/api/balances", "/api/notifications"})
    void protectedResourcesRequireValidBearerToken(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
    }
}
