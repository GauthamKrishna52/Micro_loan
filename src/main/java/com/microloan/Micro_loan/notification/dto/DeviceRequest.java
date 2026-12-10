package com.microloan.Micro_loan.notification.dto;

import jakarta.validation.constraints.*;
public record DeviceRequest(@NotBlank @Size(max=512) String token) {}
