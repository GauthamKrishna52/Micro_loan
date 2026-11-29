package com.microloan.Micro_loan.connection.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreateConnectionRequest(@NotNull UUID userId) {
}
