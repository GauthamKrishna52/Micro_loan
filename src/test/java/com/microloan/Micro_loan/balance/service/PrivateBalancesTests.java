package com.microloan.Micro_loan.balance.service;

import com.microloan.Micro_loan.balance.dto.BalanceResponse;
import com.microloan.Micro_loan.balance.dto.BalanceResponse.*;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Status;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class PrivateBalancesTests {
    @Test void pendingAndConfirmedRepaymentsAffectDifferentAmounts() {
        User me = user(), friend = user();
        var loan = entry(friend, me, 150);
        var repayment = entry(me, friend, 50);
        repayment.setLoanId(loan.getId());
        repayment.setStatus(Status.REPORTED_PAID);
        var shared = new CurrencyBalance("INR", money(-400), money(400), money(0), List.of(), List.of(), List.of());
        var snapshot = new BalanceResponse(me.getId(), "", List.of(shared));
        var entries = List.of(loan, repayment);
        var pending = PrivateBalances.include(snapshot, entries).currencies().getFirst();
        assertEquals(money(-250), pending.netAmount());
        var payment = pending.suggestedPayments().getFirst();
        assertEquals(money(100), payment.amount());
        assertEquals(me.getId(), payment.fromUserId());
        assertEquals(friend.getId(), payment.toUserId());
        assertTrue(payment.privatePayment());
        repayment.setStatus(Status.CONFIRMED);
        var confirmed = PrivateBalances.include(snapshot, entries).currencies().getFirst();
        assertEquals(money(-300), confirmed.netAmount());
        assertEquals(money(100), confirmed.suggestedPayments().getFirst().amount());
        var lender = PrivateBalances.include(new BalanceResponse(friend.getId(), "", List.of()), entries);
        assertEquals(money(-100), lender.currencies().getFirst().netAmount());
    }

    private static BigDecimal money(int n) { return BigDecimal.valueOf(n); }
    private static User user() {
        User user = new User();
        user.setId(UUID.randomUUID());
        return user;
    }
    private static MoneyTransaction entry(User from, User to, int amount) {
        var t = new MoneyTransaction();
        ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(t, "createdAt", Instant.EPOCH);
        t.setPayer(from);
        t.setRecipient(to);
        t.setCurrency("INR");
        t.setAmount(money(amount));
        t.setTrackedLoan(true);
        t.setStatus(Status.CONFIRMED);
        return t;
    }
}
