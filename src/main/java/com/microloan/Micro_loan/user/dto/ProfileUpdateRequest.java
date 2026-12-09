package com.microloan.Micro_loan.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ProfileUpdateRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 191)
        @Pattern(regexp = "^$|^[A-Za-z0-9][A-Za-z0-9._-]{0,127}@[A-Za-z0-9][A-Za-z0-9.-]{0,62}$",
                message = "Enter a valid UPI ID, such as name@bank")
        String upiId
) {
}
