package com.microloan.Micro_loan.transaction.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.microloan.Micro_loan.support.ApiTest;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class TransactionApiTests extends ApiTest {
    private static final String ROOT = "/api/transactions";
    private User lender, borrower;

    @BeforeEach
    void friends() {
        lender = member("lender");
        borrower = member("borrower");
        connect(lender, borrower);
    }

    private JsonNode requestLoan() throws Exception {
        return call(borrower, body(post(ROOT + "/requests"), Map.of(
                "otherUserEmail", lender.getEmail(), "amount", 100, "incognito", false, "currency", "inr", "note", " food ")), 201);
    }

    private JsonNode repay(User actor, UUID loan, String amount, int status) throws Exception {
        return call(actor, body(post(ROOT + "/{id}/repayments", loan),
                Map.of("amount", new BigDecimal(amount))), status);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void requestToConfirmationUpdatesHistoryAndBalances(boolean acceptFirst) throws Exception {
        var request = requestLoan();
        String path = ROOT + "/" + request.get("id").asText();
        assertEquals("REQUESTED", request.get("status").asText());
        assertEquals("INR", request.get("currency").asText());
        assertEquals("food", request.get("note").asText());
        assertEquals(lender.getId().toString(), request.get("payerId").asText());
        assertEquals(borrower.getId().toString(), request.get("recipientId").asText());
        assertEquals(1, call(lender, get(ROOT + "/requests/incoming"), 200).size());
        assertEquals(1, call(borrower, get(ROOT + "/requests/outgoing"), 200).size());
        if (acceptFirst) {
            assertEquals("ACCEPTED", call(lender, post(path + "/accept"), 200).get("status").asText());
        }
        assertEquals("REPORTED_PAID", call(lender, post(path + "/report-paid"), 200).get("status").asText());
        assertTrue(call(borrower, get("/api/balances"), 200).get("currencies").isEmpty());
        call(borrower, post(path + "/confirm"), 200);
        assertEquals("CONFIRMED", call(lender, get(ROOT), 200).get(0).get("status").asText());
        assertEquals(100, call(borrower, get("/api/balances"), 200).at("/currencies/0/netAmount").intValue());
        assertTrue(call(member("outsider"), get(ROOT), 200).isEmpty());
    }

    @Test void declineClosesRequest() throws Exception {
        String path = ROOT + "/" + requestLoan().get("id").asText();
        assertEquals("DECLINED", call(lender, post(path + "/decline"), 200).get("status").asText());
        call(lender, post(path + "/accept"), 409);
        call(lender, post(path + "/report-paid"), 409);
    }

    @Test void directReportNotifiesBorrowerOnceAndPreventsConflictingActions() throws Exception {
        String id = requestLoan().get("id").asText();
        String path = ROOT + "/" + id;
        call(borrower, post(path + "/report-paid"), 403);
        call(lender, post(path + "/report-paid"), 200);
        call(lender, post(path + "/report-paid"), 409);
        call(lender, post(path + "/accept"), 409);
        call(lender, post(path + "/decline"), 409);
        call(lender, post(path + "/confirm"), 403);
        assertTrue(call(lender, get(ROOT + "/requests/incoming"), 200).isEmpty());
        assertTrue(call(borrower, get(ROOT + "/requests/outgoing"), 200).isEmpty());
        var items = call(borrower, get("/api/notifications"), 200).get("items");
        int notices = 0;
        for (var item : items) {
            if (id.equals(item.path("referenceId").asText())) {
                notices++;
                assertTrue(item.get("message").asText().contains("reported a payment for you to confirm"));
            }
        }
        assertEquals(1, notices);
        assertEquals("DISPUTED", call(borrower, post(path + "/dispute"), 200).get("status").asText());
        assertTrue(call(borrower, get("/api/balances"), 200).get("currencies").isEmpty());
    }

    @Test void disputedOfflinePaymentDoesNotCreateDebt() throws Exception {
        var payment = call(lender, body(post(ROOT + "/offline"), Map.of("otherUserEmail", borrower.getEmail(),
                "amount", 5, "currency", "INR", "incognito", true)), 201);
        assertEquals("INCOGNITO", payment.get("visibility").asText());
        assertEquals("REPORTED_PAID", payment.get("status").asText());
        var result = call(borrower, post(ROOT + "/{id}/dispute", payment.get("id").asText()), 200);
        assertEquals("DISPUTED", result.get("status").asText());
        assertTrue(call(lender, get("/api/balances"), 200).get("currencies").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"accept", "decline", "report-paid", "confirm", "dispute"})
    void outsiderCannotChangePayment(String action) throws Exception {
        String id = requestLoan().get("id").asText();
        call(member("outsider"), post(ROOT + "/{id}/{action}", id, action), 403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"confirm", "dispute"})
    void cannotSkipRequiredSteps(String action) throws Exception {
        String id = requestLoan().get("id").asText();
        call(borrower, post(ROOT + "/{id}/{action}", id, action), 409);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "0.001", "100000000000000000"})
    void rejectsInvalidAmounts(String amount) throws Exception {
        call(lender, body(post(ROOT + "/offline"), Map.of("otherUserEmail", borrower.getEmail(),
                "amount", new BigDecimal(amount), "currency", "INR", "incognito", false)), 400);
    }

    @Test void rejectsUnconnectedUsers() throws Exception {
        call(member("outsider"), body(post(ROOT + "/requests"), Map.of("otherUserEmail", borrower.getEmail(),
                "amount", 1, "currency", "INR", "incognito", false)), 403);
    }

    @Test void rejectsSelfPayment() throws Exception {
        call(lender, body(post(ROOT + "/offline"), Map.of("otherUserEmail", lender.getEmail(),
                "amount", 1, "currency", "INR", "incognito", false)), 400);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void repaymentReversesPartiesAndPreservesVisibility(boolean privateLoan) throws Exception {
        UUID loan = lend(lender, borrower, "10.25", privateLoan);
        var payment = repay(borrower, loan, "10.25", 201);
        assertEquals(loan.toString(), payment.get("loanId").asText());
        assertEquals(borrower.getId().toString(), payment.get("payerId").asText());
        assertEquals(lender.getId().toString(), payment.get("recipientId").asText());
        assertEquals(privateLoan ? "INCOGNITO" : "SHARED", payment.get("visibility").asText());
        assertFalse(payment.get("trackedLoan").asBoolean());
        call(lender, post(ROOT + "/{id}/confirm", payment.get("id").asText()), 200);
        var balance = call(borrower, get("/api/balances"), 200).at("/currencies/0");
        assertEquals(0, balance.get("netAmount").decimalValue().signum());
        assertTrue(balance.get("suggestedPayments").isEmpty());
    }

    @Test void reservesBothConfirmedAndPendingRepayments() throws Exception {
        UUID loan = lend(lender, borrower, "100", true);
        var first = repay(borrower, loan, "40", 201);
        call(lender, post(ROOT + "/{id}/confirm", first.get("id").asText()), 200);
        repay(borrower, loan, "50", 201);
        repay(borrower, loan, "10.01", 409);
    }

    @Test void disputedRepaymentReleasesReservation() throws Exception {
        UUID loan = lend(lender, borrower, "10", true);
        var first = repay(borrower, loan, "10", 201);
        call(lender, post(ROOT + "/{id}/dispute", first.get("id").asText()), 200);
        repay(borrower, loan, "10", 201);
    }

    @Test void lenderCannotRepayOwnLoan() throws Exception {
        repay(lender, lend(lender, borrower, "10", false), "1", 403);
    }

    private JsonNode settle(String amount, int status) throws Exception {
        return call(borrower, body(post(ROOT + "/settlements"), Map.of(
                "recipientId", lender.getId(), "amount", amount, "currency", "inr")), status);
    }

    private JsonNode balance(User user) throws Exception {
        return call(user, get("/api/balances"), 200).at("/currencies/0");
    }

    @Test void oneSettlementClearsTwoDirectLoansAndAnIndirectDebtButKeepsPrivateLoans() throws Exception {
        var friend = member("friend");
        connect(friend, borrower);
        connect(friend, lender);
        var direct = lend(lender, borrower, "100", false);
        lend(lender, borrower, "55", false);
        lend(friend, borrower, "10", false);
        lend(lender, friend, "10", false);
        var personal = lend(lender, borrower, "500", true);
        lend(lender, borrower, "450", true);
        assertEquals(165, balance(borrower).at("/suggestedPayments/0/amount").intValue());
        var tx = settle("165", 201);
        assertTrue(tx.get("settlement").asBoolean());
        assertFalse(tx.get("trackedLoan").asBoolean());
        assertTrue(tx.get("loanId").isNull());
        assertEquals("REPORTED_PAID", tx.get("status").asText());
        assertEquals(165, tx.get("amount").intValue());
        assertEquals(1115, balance(borrower).get("netAmount").intValue());
        assertEquals(2, balance(lender).get("suggestedPayments").size());
        settle("165", 409);
        repay(borrower, direct, "1", 409);
        call(friend, post(ROOT + "/{id}/confirm", tx.get("id").asText()), 403);
        call(lender, post(ROOT + "/{id}/confirm", tx.get("id").asText()), 200);
        assertEquals(950, balance(borrower).get("netAmount").intValue());
        assertEquals(-950, balance(lender).get("netAmount").intValue());
        assertEquals(0, balance(friend).get("netAmount").intValue());
        assertTrue(balance(friend).get("suggestedPayments").isEmpty());
        settle("1", 409);
        repay(borrower, direct, "1", 409);
        repay(borrower, personal, "500", 201);
    }

    @Test void partialAndLegacyReportsShareOneLimitAndDisputesReleaseIt() throws Exception {
        var loan = lend(lender, borrower, "100", false);
        settle("0", 400);
        settle("100.01", 409);
        repay(borrower, loan, "10", 201);
        var tx = settle("35.50", 201);
        assertEquals(54.5, balance(borrower).at("/suggestedPayments/0/amount").doubleValue());
        settle("54.51", 409);
        repay(borrower, loan, "54.51", 409);
        call(lender, post(ROOT + "/{id}/dispute", tx.get("id").asText()), 200);
        settle("90", 201);
        assertTrue(balance(borrower).get("suggestedPayments").isEmpty());
    }

    @Test void pendingMoneyCannotBeReportedAgainAfterAChangeOfRecipient() throws Exception {
        var friend = member("friend");
        connect(friend, lender);
        connect(friend, borrower);
        lend(lender, borrower, "100", false);
        var tx = settle("100", 201);
        lend(friend, lender, "100", false);
        assertTrue(balance(borrower).get("suggestedPayments").isEmpty());
        var request = Map.of("recipientId", friend.getId(), "currency", "INR", "amount", 100);
        call(borrower, body(post(ROOT + "/settlements"), request), 409);
        call(lender, post(ROOT + "/{id}/dispute", tx.get("id").asText()), 200);
        call(borrower, body(post(ROOT + "/settlements"), request), 201);
    }
}
