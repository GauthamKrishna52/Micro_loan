package com.microloan.Micro_loan.auth.dto;

import jakarta.validation.constraints.Size;

public record RefreshRequest(@Size(max = 1024) String refreshToken) {
}
