package com.microloan.Micro_loan.transaction.dto;

import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.ImportSource;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record PaymentImportRequest(
        @NotNull UUID otherUserId,
        @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
        @NotBlank @Pattern(regexp = "[A-Za-z]{3}") String currency,
        @NotNull Direction direction,
        @NotNull PaymentStatus paymentStatus,
        @Size(max = 100) String paymentReference,
        LocalDate paymentDate,
        ImportSource importSource,
        Boolean incognito,
        UUID requestId,
        UUID loanId,
        @Size(max = 64) String previewId,
        boolean acknowledgeDuplicate) {
    public enum Direction { SENT, RECEIVED }
    public enum PaymentStatus { SUCCESS, FAILED, PENDING, UNKNOWN }
}
