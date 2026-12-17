package com.microloan.Micro_loan.auth.service;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.userdetails.User;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTests {
    private final User alice = new User("alice@example.org", "encoded", List.of());
    private final String key = UUID.randomUUID().toString();
    private final JwtService jwt = new JwtService(key, 60000);

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "short"})
    void rejectsMissingAndWeakKeys(String secret) {
        assertThrows(IllegalArgumentException.class, () -> new JwtService(secret, 60000));
    }

    @Test void tokenBelongsOnlyToItsSubject() {
        String token = jwt.generateToken(alice);
        assertTrue(jwt.validateToken(token, alice));
        assertFalse(jwt.validateToken(token, new User("bob@example.org", "encoded", List.of())));
    }

    @Test void rejectsDifferentSigningKey() {
        String token = new JwtService(UUID.randomUUID().toString(), 60000).generateToken(alice);
        assertThrows(JwtException.class, () -> jwt.validateToken(token, alice));
    }

    @Test void rejectsExpiredToken() {
        String token = new JwtService(key, -60000).generateToken(alice);
        assertThrows(ExpiredJwtException.class, () -> jwt.validateToken(token, alice));
    }
}
