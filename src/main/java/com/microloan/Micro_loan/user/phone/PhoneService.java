package com.microloan.Micro_loan.user.phone;

import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class PhoneService {
    public record Settings(String lastFour, boolean discoverable, boolean verified) {}
    public record Match(int index, UUID id, String name, String username, boolean verified) {}

    private final UserRepository users;
    private final UserPhoneRepository phones;
    private final PhoneLookup lookup;
    private final DiscoveryLimit limit;

    PhoneService(UserRepository users, UserPhoneRepository phones, PhoneLookup lookup, DiscoveryLimit limit) {
        this.users = users;
        this.phones = phones;
        this.lookup = lookup;
        this.limit = limit;
    }

    private User actor(String email) {
        return users.findByEmail(email).filter(User::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
    }

    private Settings view(UserPhone phone) {
        return new Settings(phone.lastFour, phone.discoverable, false);
    }

    @Transactional(readOnly = true)
    public Settings settings(String email) {
        return phones.findByUser_Id(actor(email).getId()).map(this::view)
                .orElse(new Settings(null, false, false));
    }

    public Settings save(String email, String input, Boolean discoverable) {
        User user = actor(email);
        String number = PhoneLookup.normalize(input);
        if (number == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid phone number");
        limit.charge(user.getId(), 250);
        String hash = lookup.hash(number);
        if (phones.existsByLookupHashAndUser_IdNot(hash, user.getId())) throw conflict();
        UserPhone phone = phones.findByUser_Id(user.getId()).orElseGet(() -> new UserPhone(user));
        if (!hash.equals(phone.lookupHash)) phone.discoverable = false;
        if (discoverable != null) phone.discoverable = discoverable;
        phone.lookupHash = hash;
        phone.lastFour = number.substring(number.length() - 4);
        try {
            return view(phones.saveAndFlush(phone));
        } catch (DataIntegrityViolationException e) {
            // The unique constraints also cover concurrent claims.
            throw conflict();
        }
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Phone number unavailable");
    }

    public void remove(String email) {
        phones.findByUser_Id(actor(email).getId()).ifPresent(phones::delete);
    }

    public Settings visibility(String email, boolean discoverable) {
        var phone = phones.findByUser_Id(actor(email).getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Add a phone number first"));
        phone.discoverable = discoverable;
        return view(phone);
    }

    @Transactional(readOnly = true)
    public List<Match> match(String email, List<String> numbers) {
        UUID viewer = actor(email).getId();
        limit.charge(viewer, Math.max(50, numbers.size()));
        Map<String, Integer> indices = new HashMap<>();
        for (int i = 0; i < numbers.size(); i++) {
            String number = PhoneLookup.normalize(numbers.get(i));
            if (number != null) indices.putIfAbsent(lookup.hash(number), i);
        }
        if (indices.isEmpty()) return List.of();
        return phones.matches(viewer, indices.keySet()).stream()
                .map(p -> new Match(indices.get(p.lookupHash), p.user.getId(),
                        p.user.getName(), p.user.getUsername(), false))
                .sorted(Comparator.comparingInt(Match::index)).toList();
    }
}
