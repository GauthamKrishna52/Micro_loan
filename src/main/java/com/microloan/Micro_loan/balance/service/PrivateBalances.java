package com.microloan.Micro_loan.balance.service;

import com.microloan.Micro_loan.balance.dto.BalanceResponse;
import com.microloan.Micro_loan.balance.dto.BalanceResponse.*;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Status;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

final class PrivateBalances {
    static BalanceResponse include(BalanceResponse shared, List<MoneyTransaction> personal) {
        if (personal.isEmpty()) return shared;
        Map<String, CurrencyBalance> currencies = new TreeMap<>();
        shared.currencies().forEach(balance -> currencies.put(balance.currency(), balance));
        var byCurrency = personal.stream().collect(Collectors.groupingBy(MoneyTransaction::getCurrency));
        byCurrency.forEach((currency, entries) -> {
            if (entries.stream().noneMatch(t -> t.getStatus() == Status.CONFIRMED)) return;
            var base = currencies.getOrDefault(currency, new CurrencyBalance(currency, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of(), List.of()));
            currencies.put(currency, merge(shared.currentUserId(), base, entries));
        });
        return new BalanceResponse(shared.currentUserId(), Instant.now().toString(), List.copyOf(currencies.values()));
    }

    private static CurrencyBalance merge(UUID viewer, CurrencyBalance base, List<MoneyTransaction> entries) {
        var transactions = new ArrayList<>(base.includedTransactions());
        var suggestions = new ArrayList<>(base.suggestedPayments());
        Map<UUID, BigDecimal> repayments = new HashMap<>();
        // Confirmed repayments reduce the debt. Pending reports reserve the amount for suggestions only.
        for (var entry : entries) {
            if (entry.getLoanId() != null) repayments.merge(entry.getLoanId(), entry.getAmount(), BigDecimal::add);
        }
        BigDecimal paid = base.totalPaid();
        BigDecimal received = base.totalReceived();
        Map<UUID, BigDecimal> historical = new LinkedHashMap<>();
        Map<UUID, User> participants = new HashMap<>();
        for (var entry : entries) {
            if (entry.getStatus() != Status.CONFIRMED) continue;
            User lender = entry.getPayer();
            User borrower = entry.getRecipient();
            participants.put(lender.getId(), lender);
            participants.put(borrower.getId(), borrower);
            boolean sent = viewer.equals(lender.getId());
            User other = sent ? borrower : lender;
            BigDecimal amount = entry.getAmount();
            if (sent) paid = paid.add(amount);
            else received = received.add(amount);
            transactions.add(new IncludedTransaction(entry.getId(), sent ? Direction.PAID : Direction.RECEIVED,
                    other.getId(), other.getName(), amount, entry.getCreatedAt().toString()));
            if (entry.getLoanId() != null) continue;
            if (entry.isTrackedLoan()) {
                add(suggestions, borrower, lender, amount.subtract(repayments.getOrDefault(entry.getId(), BigDecimal.ZERO)), entry.getId());
            } else {
                // Before loan links existed, only the bilateral net can be reconstructed reliably.
                historical.merge(other.getId(), sent ? amount.negate() : amount, BigDecimal::add);
            }
        }
        historical.forEach((otherId, net) -> {
            User me = participants.get(viewer);
            User other = participants.get(otherId);
            add(suggestions, net.signum() > 0 ? me : other, net.signum() > 0 ? other : me, net.abs(), null);
        });
        return new CurrencyBalance(base.currency(), received.subtract(paid), paid, received,
                transactions, suggestions, base.debtOffsets());
    }

    private static void add(List<SuggestedPayment> suggestions, User borrower, User lender, BigDecimal amount, UUID loanId) {
        if (amount.signum() > 0) suggestions.add(new SuggestedPayment(borrower.getId(), borrower.getName(),
                lender.getId(), lender.getName(), amount, true, loanId));
    }
}
