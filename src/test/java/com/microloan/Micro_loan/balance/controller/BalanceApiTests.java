package com.microloan.Micro_loan.balance.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.microloan.Micro_loan.support.ApiTest;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class BalanceApiTests extends ApiTest {
    private JsonNode balances(User user) throws Exception {
        return call(user, get("/api/balances"), 200).get("currencies");
    }

    private JsonNode inr(User user, int net) throws Exception {
        var currencies = balances(user);
        assertEquals(1, currencies.size());
        var balance = currencies.get(0);
        assertEquals("INR", balance.get("currency").asText());
        assertEquals(0, BigDecimal.valueOf(net).compareTo(balance.get("netAmount").decimalValue()));
        return balance.get("suggestedPayments");
    }

    @Test void privateLoansAndSharedShortcutAppearTogetherImmediately() throws Exception {
        var a = member("a");
        var b = member("b");
        var c = member("c");
        connect(a, b);
        connect(b, c);
        connect(a, c);
        lend(b, a, "500", true);
        lend(b, a, "450", true);
        lend(b, c, "100", false);
        assertEquals(2, inr(a, 950).size());
        lend(c, a, "10", false);

        var payments = inr(a, 960);
        assertEquals(3, payments.size());
        for (var payment : payments) {
            assertEquals(a.getId().toString(), payment.get("fromUserId").asText());
            assertEquals(b.getId().toString(), payment.get("toUserId").asText());
        }
        assertEquals(List.of(10, 450, 500), StreamSupport.stream(payments.spliterator(), false)
                .map(p -> p.get("amount").decimalValue().intValueExact()).sorted().toList());
        var creditor = inr(b, -1050);
        for (var payment : payments) assertTrue(creditor.findValues("amount").contains(payment.get("amount")));
        assertEquals(4, creditor.size());
        var remaining = inr(c, 90);
        assertEquals(1, remaining.size());
        assertEquals(90, remaining.get(0).get("amount").decimalValue().intValueExact());
        assertEquals(b.getId().toString(), remaining.get(0).get("toUserId").asText());
    }

    @Test void balancedCycleRequiresNoPayment() throws Exception {
        var a = member("a");
        var b = member("b");
        var c = member("c");
        connect(a, b);
        connect(b, c);
        connect(c, a);
        lend(a, b, "10", false);
        lend(b, c, "10", false);
        lend(c, a, "10", false);
        for (User member : List.of(a, b, c)) assertTrue(inr(member, 0).isEmpty());
    }

    @Test void separateCurrenciesNeverCancelOneAnother() throws Exception {
        var a = member("a");
        var b = member("b");
        connect(a, b);
        lend(b, a, "10", false);
        var usd = transactions.recordOfflinePayment(a.getEmail(), b.getEmail(), BigDecimal.TEN, "USD", null, false);
        transactions.confirm(b.getEmail(), usd.getId());
        var result = balances(a);
        assertEquals(2, result.size());
        assertEquals("INR", result.at("/0/currency").asText());
        assertEquals(10, result.at("/0/netAmount").intValue());
        assertEquals("USD", result.at("/1/currency").asText());
        assertEquals(-10, result.at("/1/netAmount").intValue());
    }

    @Test void privateDebtIsInvisibleToThirdPartyAndSurvivesDisconnection() throws Exception {
        var a = member("a");
        var b = member("b");
        var c = member("c");
        connect(a, b);
        connect(b, c);
        lend(a, b, "50", true);
        assertTrue(balances(c).isEmpty());
        call(a, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                "/api/connections/{id}", b.getId()), 204);
        assertEquals(1, inr(b, 50).size());
        assertEquals(1, inr(a, -50).size());
    }
}
