package com.microloan.Micro_loan.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GoogleLoginRequest(
        @NotBlank @Size(max = 8192) String idToken,
        @Size(max = 30) String username) {
}
