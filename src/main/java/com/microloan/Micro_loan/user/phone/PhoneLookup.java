package com.microloan.Micro_loan.user.phone;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class PhoneLookup {
    private final SecretKeySpec key;

    PhoneLookup(@Value("${PHONE_LOOKUP_SECRET:}") String secret) {
        key = secret.isBlank() || secret.length() < 32 ? null
                : new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    // India is the default region. Other countries require an explicit calling code.
    static String normalize(String input) {
        if (input == null || input.length() > 40) return null;
        String value = input.replaceAll("[\\s().-]", "");
        if (value.matches("0?[6-9][0-9]{9}")) return "+91" + value.substring(value.length() - 10);
        if (value.matches("91[6-9][0-9]{9}")) return "+" + value;
        if (value.startsWith("00")) value = "+" + value.substring(2);
        if (value.startsWith("+91") && !value.matches("[+]91[6-9][0-9]{9}")) return null;
        return value.matches("[+][1-9][0-9]{7,14}") ? value : null;
    }

    String hash(String number) {
        if (key == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Phone lookup is not configured");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(number.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Phone lookup unavailable", e);
        }
    }
}
