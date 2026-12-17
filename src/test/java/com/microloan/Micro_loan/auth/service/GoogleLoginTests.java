package com.microloan.Micro_loan.auth.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GoogleLoginTests {
    private final UserService users = mock(UserService.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final JwtService jwt = mock(JwtService.class);
    private final RefreshTokenService refresh = mock(RefreshTokenService.class);
    private final AuthService auth = new AuthService(users, encoder, mock(AuthenticationManager.class), jwt, refresh, "");
    private final GoogleIdTokenVerifier verifier = mock(GoogleIdTokenVerifier.class);

    private GoogleIdToken.Payload identity(String email) throws Exception {
        ReflectionTestUtils.setField(auth, "googleIdTokenVerifier", verifier);
        var payload = new GoogleIdToken.Payload();
        payload.setSubject("google-subject");
        payload.setEmail(email);
        payload.setEmailVerified(true);
        var token = mock(GoogleIdToken.class);
        when(token.getPayload()).thenReturn(payload);
        when(verifier.verify("id-token")).thenReturn(token);
        return payload;
    }

    @Test void disabledGoogleLoginFailsBeforeAccountLookup() {
        assertThrows(IllegalStateException.class, () -> auth.authenticateWithGoogle("id-token", null));
        verifyNoInteractions(users);
    }

    @Test void rejectsInvalidToken() throws Exception {
        identity("test@gmail.com");
        assertThrows(IllegalArgumentException.class, () -> auth.authenticateWithGoogle("unknown", null));
        verifyNoInteractions(users);
    }

    @Test void rejectsUnverifiedEmail() throws Exception {
        identity("test@gmail.com").setEmailVerified(false);
        assertThrows(IllegalArgumentException.class, () -> auth.authenticateWithGoogle("id-token", null));
        verifyNoInteractions(users);
    }

    @Test void newAccountUsesNormalizedUsernameAndVerifiedEmail() throws Exception {
        identity("Alice@Gmail.com").set("name", "Alice");
        when(encoder.encode(any())).thenReturn("encoded");
        when(users.save(any())).thenAnswer(call -> call.getArgument(0));
        when(jwt.generateToken(any())).thenReturn("access");
        when(refresh.createRefreshToken(any())).thenReturn("refresh");
        var result = auth.authenticateWithGoogle("id-token", " Alice_1 ");
        assertEquals("access", result.getToken());
        assertEquals("refresh", result.getRefreshToken());
        verify(users).save(argThat(user -> "Alice".equals(user.getName()) && "alice_1".equals(user.getUsername())
                && "alice@gmail.com".equals(user.getEmail()) && "google-subject".equals(user.getGoogleSubject())
                && "encoded".equals(user.getPassword())));
    }

    @Test void generatedUsernameHandlesACollision() throws Exception {
        identity("alice@gmail.com");
        when(users.existsByUsername(anyString())).thenReturn(true, false);
        when(encoder.encode(any())).thenReturn("encoded");
        when(users.save(any())).thenAnswer(call -> call.getArgument(0));
        auth.authenticateWithGoogle("id-token", null);
        verify(users).save(argThat(user -> user.getUsername().matches("google_[a-z0-9]+_1")
                && user.getName().equals("alice")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad name", "ab", "taken"})
    void rejectsInvalidOrTakenName(String name) throws Exception {
        identity("alice@gmail.com");
        when(users.existsByUsername("taken")).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> auth.authenticateWithGoogle("id-token", name));
        verify(users, never()).save(any());
    }

    @Test void existingSubjectTakesPrecedenceOverEmail() throws Exception {
        identity("new@gmail.com");
        User user = new User();
        user.setEmail("original@gmail.com");
        user.setPassword("encoded");
        when(users.findByGoogleSubject("google-subject")).thenReturn(user);
        auth.authenticateWithGoogle("id-token", null);
        verify(users, never()).findByEmail(any());
        verify(refresh).createRefreshToken(user);
    }

    @Test void linksExistingGmailAccount() throws Exception {
        identity("alice@gmail.com");
        User user = new User();
        user.setEmail("alice@gmail.com");
        user.setPassword("encoded");
        when(users.findByEmail(user.getEmail())).thenReturn(user);
        auth.authenticateWithGoogle("id-token", null);
        assertEquals("google-subject", user.getGoogleSubject());
        verify(users).save(user);
    }

    @Test void refusesToRelinkAnotherGoogleSubject() throws Exception {
        identity("alice@gmail.com");
        User user = new User();
        user.setGoogleSubject("different-subject");
        when(users.findByEmail("alice@gmail.com")).thenReturn(user);
        assertThrows(IllegalArgumentException.class, () -> auth.authenticateWithGoogle("id-token", null));
        verify(users, never()).save(any());
    }

    @Test void thirdPartyEmailCannotClaimExistingPasswordAccount() throws Exception {
        identity("alice@example.org");
        when(users.findByEmail("alice@example.org")).thenReturn(new User());
        assertThrows(IllegalArgumentException.class, () -> auth.authenticateWithGoogle("id-token", null));
        verify(users, never()).save(any());
    }
}
