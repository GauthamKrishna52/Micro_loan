package com.microloan.Micro_loan.user.service;

import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import jakarta.transaction.Transactional;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
@Transactional
public class UserService implements UserDetailsService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public User save(User user) {
        return userRepository.save(user);
    }

    public boolean existsByEmail(String email) {
        return userRepository.existsByEmail(email);
    }

    public boolean existsByUsername(String username) {
        return userRepository.existsByUsernameIgnoreCase(username);
    }

    public User findByEmail(String email) {
        return userRepository.findByEmail(email).orElse(null);
    }

    public User findByGoogleSubject(String googleSubject) {
        return userRepository.findByGoogleSubject(googleSubject).orElse(null);
    }

    public User getProfile(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        ensureUsername(user);
        return user;
    }

    public User updateProfile(String email, String name, String upiId) {
        User user = getProfile(email);
        String normalizedUpiId = upiId == null || upiId.isBlank()
                ? null : upiId.trim().toLowerCase(Locale.ROOT);
        if (!user.getName().equals(name) || !java.util.Objects.equals(user.getUpiId(), normalizedUpiId)) {
            user.setName(name);
            user.setUpiId(normalizedUpiId);
            return userRepository.save(user);
        }
        return user;
    }

    public List<User> search(String query, String currentEmail) {
        String normalized = query.trim();
        List<User> matches = userRepository.findTop20ByUsernameContainingIgnoreCaseOrEmailContainingIgnoreCaseOrNameContainingIgnoreCaseOrderByUsernameAsc(
                        normalized, normalized, normalized)
                .stream()
                .filter(user -> !user.getEmail().equalsIgnoreCase(currentEmail))
                .toList();
        matches.forEach(this::ensureUsername);
        return matches.stream().limit(20).toList();
    }

    private void ensureUsername(User user) {
        if (user.getUsername() == null || user.getUsername().isBlank()) {
            if (user.getId() == null) return;
            String base = "user_" + user.getId().toString().replace("-", "").substring(0, 12);
            user.setUsername(base);
            userRepository.save(user);
        }
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userRepository.findByEmail(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
        return new org.springframework.security.core.userdetails.User(
                user.getEmail(),
                user.getPassword(),
                user.isEnabled(), true, true, true,
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_USER"))
        );
    }
}
