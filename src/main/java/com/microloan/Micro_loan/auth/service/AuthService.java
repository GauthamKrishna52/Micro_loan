package com.microloan.Micro_loan.auth.service;

import com.microloan.Micro_loan.auth.dto.AuthenticationResponse;
import com.microloan.Micro_loan.auth.dto.LoginRequest;
import com.microloan.Micro_loan.auth.dto.RegisterRequest;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.service.UserService;
import java.util.Collections;
import java.util.Locale;
import java.util.UUID;
import java.io.IOException;
import java.security.GeneralSecurityException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;

@Service
public class AuthService {

    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final GoogleIdTokenVerifier googleIdTokenVerifier;

    public AuthService(UserService userService, PasswordEncoder passwordEncoder,
                       AuthenticationManager authenticationManager, JwtService jwtService,
                       RefreshTokenService refreshTokenService,
                       @Value("${google.oauth.web-client-id:}") String googleWebClientId) {
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.googleIdTokenVerifier = googleWebClientId == null || googleWebClientId.isBlank() ? null
                : new GoogleIdTokenVerifier.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance())
                        .setAudience(Collections.singletonList(googleWebClientId.trim()))
                        .build();
    }

    @Transactional
    public AuthenticationResponse register(RegisterRequest request) {
        if (userService.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("Email already in use");
        }
        if (userService.existsByUsername(request.getUsername().trim())) {
            throw new IllegalArgumentException("Username already in use");
        }

        User user = new User();
        user.setName(request.getName());
        user.setUsername(request.getUsername().trim().toLowerCase(java.util.Locale.ROOT));
        user.setEmail(request.getEmail());
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user = userService.save(user);

        return buildAuthenticationResponse(user);
    }

    public AuthenticationResponse authenticate(LoginRequest request) {
        try {
            Authentication auth = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.getEmail(), request.getPassword())
            );
            UserDetails userDetails = (UserDetails) auth.getPrincipal();
            User user = userService.findByEmail(userDetails.getUsername());
            if (user == null) {
                throw new BadCredentialsException("Invalid credentials");
            }
            return buildAuthenticationResponse(user);
        } catch (AuthenticationException ex) {
            throw new BadCredentialsException("Invalid credentials");
        }
    }

    @Transactional
    public AuthenticationResponse authenticateWithGoogle(String rawIdToken, String requestedUsername) {
        if (googleIdTokenVerifier == null) {
            throw new IllegalStateException("Google sign-in is not configured on the server");
        }

        final GoogleIdToken.Payload payload;
        try {
            GoogleIdToken googleIdToken = googleIdTokenVerifier.verify(rawIdToken);
            if (googleIdToken == null) throw new IllegalArgumentException("Invalid Google ID token");
            payload = googleIdToken.getPayload();
        } catch (GeneralSecurityException | IOException exception) {
            throw new IllegalArgumentException("Could not verify Google sign-in token", exception);
        }

        String subject = payload.getSubject();
        String email = payload.getEmail();
        boolean emailVerified = Boolean.TRUE.equals(payload.getEmailVerified());
        if (subject == null || subject.isBlank() || email == null || email.isBlank() || !emailVerified) {
            throw new IllegalArgumentException("Google account must provide a verified email address");
        }
        email = email.trim().toLowerCase(Locale.ROOT);

        User user = userService.findByGoogleSubject(subject);
        if (user == null) {
            user = userService.findByEmail(email);
            if (user != null) {
                String hostedDomain = payload.getHostedDomain();
                boolean authoritativeGoogleEmail = email.endsWith("@gmail.com")
                        || (hostedDomain != null && !hostedDomain.isBlank());
                if (!authoritativeGoogleEmail) {
                    throw new IllegalArgumentException("This email already has an account. Sign in with your password first.");
                }
                if (user.getGoogleSubject() != null && !user.getGoogleSubject().equals(subject)) {
                    throw new IllegalArgumentException("This email is already linked to another Google account");
                }
                user.setGoogleSubject(subject);
                userService.save(user);
            } else {
                user = createGoogleUser(payload, email, subject, requestedUsername);
            }
        }
        return buildAuthenticationResponse(user);
    }

    private User createGoogleUser(GoogleIdToken.Payload payload, String email, String subject,
                                  String requestedUsername) {
        String username = requestedUsername == null ? "" : requestedUsername.trim().toLowerCase(Locale.ROOT);
        if (!username.isBlank()) {
            if (!username.matches("^[a-z0-9_]{3,30}$")) {
                throw new IllegalArgumentException("Username must be 3 to 30 letters, numbers, or underscores");
            }
            if (userService.existsByUsername(username)) {
                throw new IllegalArgumentException("Username already in use");
            }
        } else {
            username = generatedGoogleUsername(subject);
        }

        User user = new User();
        Object nameClaim = payload.get("name");
        user.setName(nameClaim instanceof String name && !name.isBlank() ? name : email.substring(0, email.indexOf('@')));
        user.setUsername(username);
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setGoogleSubject(subject);
        return userService.save(user);
    }

    private String generatedGoogleUsername(String subject) {
        String base = "google_" + Integer.toUnsignedString(subject.hashCode(), 36);
        if (base.length() > 30) base = base.substring(0, 30);
        String candidate = base;
        int suffix = 1;
        while (userService.existsByUsername(candidate)) {
            String tail = "_" + suffix++;
            candidate = base.substring(0, Math.min(base.length(), 30 - tail.length())) + tail;
        }
        return candidate;
    }

    public AuthenticationResponse issueAccessTokenForUser(User user) {
        UserDetails userDetails = new org.springframework.security.core.userdetails.User(
                user.getEmail(),
                user.getPassword(),
                Collections.emptyList()
        );
        String accessToken = jwtService.generateToken(userDetails);
        return new AuthenticationResponse(accessToken);
    }

    private AuthenticationResponse buildAuthenticationResponse(User user) {
        UserDetails userDetails = new org.springframework.security.core.userdetails.User(
                user.getEmail(),
                user.getPassword(),
                Collections.emptyList()
        );
        String accessToken = jwtService.generateToken(userDetails);
        String refreshToken = refreshTokenService.createRefreshToken(user);
        return new AuthenticationResponse(accessToken, refreshToken);
    }
}
