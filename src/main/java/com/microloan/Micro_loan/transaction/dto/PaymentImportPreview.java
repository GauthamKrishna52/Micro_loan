package com.microloan.Micro_loan.transaction.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record PaymentImportPreview(String previewId, Action action, List<Option> options,
                                   List<UUID> possibleDuplicates, boolean canSubmit) {
    public enum Action { LEND, BORROW, REPAYMENT, RECEIVED_REPAYMENT, SELECT_REQUEST, SELECT_REPAYMENT,
                         EXCESS, PENDING_REPAYMENT, DUPLICATE }
    public record Option(UUID requestId, UUID loanId, boolean incognito, BigDecimal limit, BigDecimal excess) {}
}
