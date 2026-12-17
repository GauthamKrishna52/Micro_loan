package com.microloan.Micro_loan.auth.service;

import com.microloan.Micro_loan.auth.entity.RefreshToken;
import com.microloan.Micro_loan.auth.repository.RefreshTokenRepository;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RefreshTokenServiceTests {
    private final RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
    private final RefreshTokenService service = new RefreshTokenService(tokens, mock(UserRepository.class));

    @Test void storesOnlyHashedTokenAndGeneratesDistinctValues() {
        ReflectionTestUtils.setField(service, "refreshExpirationMs", 60000L);
        User user = new User();
        String raw = service.createRefreshToken(user);
        assertNotEquals(raw, service.createRefreshToken(user));
        verify(tokens).save(argThat(token -> token.getUser() == user && !token.isRevoked()
                && token.getExpiresAt().isAfter(Instant.now()) && !token.getTokenHash().equals(raw)
                && token.getTokenHash().equals(service.hashToken(raw))));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" "})
    void blankTokenCannotRefreshAndLogoutIsSafe(String raw) {
        assertThrows(IllegalArgumentException.class, () -> service.validateRefreshToken(raw));
        service.revokeRefreshToken(raw);
        verifyNoInteractions(tokens);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expired", "disabled", "missing-user"})
    void invalidSessionIsRevoked(String scenario) {
        var token = new RefreshToken();
        var user = new User();
        user.setEnabled(!scenario.equals("disabled"));
        if (!scenario.equals("missing-user")) token.setUser(user);
        token.setExpiresAt(scenario.equals("expired") ? Instant.EPOCH : Instant.now().plusSeconds(60));
        when(tokens.findByTokenHash(service.hashToken("raw"))).thenReturn(Optional.of(token));
        assertThrows(IllegalArgumentException.class, () -> service.validateRefreshToken("raw"));
        assertTrue(token.isRevoked());
        verify(tokens).save(token);
    }
}
