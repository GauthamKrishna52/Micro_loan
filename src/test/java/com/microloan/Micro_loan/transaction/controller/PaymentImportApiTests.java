package com.microloan.Micro_loan.transaction.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.microloan.Micro_loan.support.ApiTest;
import com.microloan.Micro_loan.user.entity.User;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaymentImportApiTests extends ApiTest {
    private static final String ROOT = "/api/transactions";
    private static final String IMPORT = ROOT + "/import";
    private User payer, recipient;

    @BeforeEach void friends() {
        payer = member("payer");
        recipient = member("recipient");
        connect(payer, recipient);
    }

    private Map<String, Object> payment(User reporter, int amount) {
        return new HashMap<>(Map.of("otherUserId", reporter == payer ? recipient.getId() : payer.getId(),
                "direction", reporter == payer ? "SENT" : "RECEIVED", "currency", "inr",
                "amount", amount, "paymentStatus", "SUCCESS", "paymentReference", "AB-123 456"));
    }

    private JsonNode preview(User actor, Map<String, Object> data, String expected) throws Exception {
        var view = call(actor, body(post(IMPORT + "/preview"), data), 200);
        assertEquals(expected, view.get("action").asText());
        data.put("previewId", view.path("previewId").asText(""));
        return view;
    }

    private JsonNode submit(User actor, Map<String, Object> data) throws Exception {
        return call(actor, body(post(IMPORT), data), 200);
    }

    private int net(User user) throws Exception {
        return call(user, get("/api/balances"), 200).at("/currencies/0/netAmount").asInt();
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void onlyCounterpartyCanApproveAndPreviewHasNoSideEffects(boolean sent) throws Exception {
        var actor = sent ? payer : recipient;
        var other = sent ? recipient : payer;
        var data = payment(actor, 120);
        data.put("paymentDate", "2025-02-01");
        data.put("importSource", "SHARED_RECEIPT");
        var before = call(other, get("/api/notifications"), 200);
        preview(actor, data, sent ? "LEND" : "BORROW");
        assertTrue(call(actor, get(ROOT), 200).isEmpty());
        assertEquals(before, call(other, get("/api/notifications"), 200));
        var tx = submit(actor, data);
        assertEquals("REPORTED_PAID", tx.get("status").asText());
        assertEquals("2025-02-01", tx.get("paymentDate").asText());
        assertEquals("SHARED_RECEIPT", tx.get("importSource").asText());
        assertEquals(actor.getId().toString(), tx.get("reportedByUserId").asText());
        assertEquals(other.getId().toString(), tx.get("confirmationUserId").asText());
        assertEquals(payer.getId().toString(), tx.get("payerId").asText());
        assertFalse(tx.has("paymentReference"));
        assertEquals(0, net(recipient));
        assertEquals(before.get("unread").asInt() + 1, call(other, get("/api/notifications"), 200).get("unread").asInt());
        String path = ROOT + "/" + tx.get("id").asText();
        call(actor, post(path + "/confirm"), 403);
        call(actor, post(path + "/dispute"), 403);
        call(member("outsider"), post(path + "/confirm"), 403);
        call(other, post(path + "/confirm"), 200);
        assertEquals(120, net(recipient));
        assertEquals(-120, net(payer));
        call(other, post(path + "/confirm"), 409);
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void partialAndFullSettlementIncludingIndirectDebt(boolean sent) throws Exception {
        var middle = member("middle");
        connect(middle, payer);
        connect(middle, recipient);
        lend(recipient, payer, "55", false);
        lend(recipient, middle, "10", false);
        lend(middle, payer, "10", false);
        var actor = sent ? payer : recipient;
        var other = sent ? recipient : payer;
        var data = payment(actor, 60);
        var action = sent ? "REPAYMENT" : "RECEIVED_REPAYMENT";
        assertEquals(65, preview(actor, data, action).at("/options/0/limit").asInt());
        var first = submit(actor, data);
        assertTrue(first.get("settlement").asBoolean());
        assertEquals(65, net(payer));
        data.put("paymentReference", "987654321001");
        data.put("amount", 5);
        assertEquals(5, preview(actor, data, action).at("/options/0/limit").asInt());
        call(other, post(ROOT + "/{id}/confirm", first.get("id").asText()), 200);
        assertEquals(5, net(payer));
        preview(actor, data, action);
        var last = submit(actor, data);
        call(other, post(ROOT + "/{id}/confirm", last.get("id").asText()), 200);
        assertEquals(0, net(payer));
    }

    @Test void fullyReservedRepaymentCannotBecomeALoanAndDisputeReleasesIt() throws Exception {
        lend(recipient, payer, "100", false);
        var data = payment(recipient, 100);
        preview(recipient, data, "RECEIVED_REPAYMENT");
        var tx = submit(recipient, data);
        data.put("paymentReference", "SECOND001");
        preview(recipient, data, "PENDING_REPAYMENT");
        call(recipient, body(post(IMPORT), data), 409);
        call(payer, post(ROOT + "/{id}/dispute", tx.get("id").asText()), 200);
        assertEquals(100, preview(recipient, data, "RECEIVED_REPAYMENT").at("/options/0/limit").asInt());
    }

    @Test void privateRepaymentRequiresSelectionAndRejectsExcess() throws Exception {
        var loan = lend(recipient, payer, "50", true);
        lend(recipient, payer, "70", true);
        var data = payment(payer, 55);
        assertEquals(2, preview(payer, data, "SELECT_REPAYMENT").get("options").size());
        call(payer, body(post(IMPORT), data), 409);
        data.put("loanId", loan);
        assertEquals(5, preview(payer, data, "EXCESS").at("/options/0/excess").asInt());
        call(payer, body(post(IMPORT), data), 409);
        data.put("amount", 40);
        preview(payer, data, "REPAYMENT");
        var tx = submit(payer, data);
        assertEquals(loan.toString(), tx.get("loanId").asText());
        assertEquals("INCOGNITO", tx.get("visibility").asText());
        call(recipient, post(ROOT + "/{id}/confirm", tx.get("id").asText()), 200);
        assertEquals(80, net(payer));
    }

    @Test void reuseOnlySelectedMatchingBorrowRequest() throws Exception {
        var request = transactions.requestMoney(recipient.getEmail(), payer.getEmail(), BigDecimal.TEN, "INR", "food", false);
        transactions.requestMoney(recipient.getEmail(), payer.getEmail(), BigDecimal.TEN, "INR", "bus", false);
        var data = payment(recipient, 10);
        preview(recipient, data, "SELECT_REQUEST");
        call(recipient, body(post(IMPORT), data), 409);
        data.put("requestId", request.getId());
        preview(recipient, data, "BORROW");
        var tx = submit(recipient, data);
        assertEquals(request.getId().toString(), tx.get("id").asText());
        assertEquals("food", tx.get("note").asText());
        assertEquals(2, call(payer, get(ROOT), 200).size());
        call(payer, post(ROOT + "/{id}/confirm", request.getId()), 200);
        assertEquals(10, net(recipient));
    }

    @Test void payerCanCompleteSingleAcceptedRequest() throws Exception {
        var request = transactions.requestMoney(recipient.getEmail(), payer.getEmail(), BigDecimal.TEN, "INR", null, true);
        transactions.acceptRequest(payer.getEmail(), request.getId());
        var data = payment(payer, 10);
        assertEquals(request.getId().toString(), preview(payer, data, "LEND").at("/options/0/requestId").asText());
        assertEquals(request.getId().toString(), submit(payer, data).get("id").asText());
        call(recipient, post(ROOT + "/{id}/confirm", request.getId()), 200);
        assertEquals(10, net(recipient));
    }

    @Test void preventOppositePartyDuplicateEvenAfterFormattingChanges() throws Exception {
        var first = payment(payer, 10);
        var second = payment(recipient, 10);
        second.put("paymentReference", "ab123456");
        preview(payer, first, "LEND");
        preview(recipient, second, "BORROW");
        submit(payer, first);
        call(recipient, body(post(IMPORT), second), 409);
        preview(recipient, second, "DUPLICATE");
        assertEquals(1, call(recipient, get(ROOT), 200).size());
    }

    @Test void missingReferenceRequiresReviewOfSimilarManualPayment() throws Exception {
        lend(payer, recipient, "12", false);
        var data = payment(payer, 12);
        data.remove("paymentReference");
        assertEquals(1, preview(payer, data, "LEND").get("possibleDuplicates").size());
        call(payer, body(post(IMPORT), data), 409);
        data.put("acknowledgeDuplicate", true);
        submit(payer, data);
    }

    @Test void stalePreviewCannotSilentlySwitchFromLoanToRepayment() throws Exception {
        var data = payment(payer, 20);
        preview(payer, data, "LEND");
        lend(recipient, payer, "50", false);
        call(payer, body(post(IMPORT), data), 409);
        preview(payer, data, "REPAYMENT");
    }

    @Test void rejectsUnauthorizedAndInvalidImports() throws Exception {
        var data = payment(payer, 10);
        mvc.perform(body(post(IMPORT), data)).andExpect(status().isUnauthorized());
        call(payer, body(post(IMPORT), data), 400);
        call(member("outsider"), body(post(IMPORT + "/preview"), data), 403);
        for (String state : new String[]{"PENDING", "FAILED", "UNKNOWN"}) {
            data.put("paymentStatus", state);
            call(payer, body(post(IMPORT + "/preview"), data), 400);
        }
        data.put("paymentStatus", "SUCCESS");
        data.put("amount", 0);
        call(payer, body(post(IMPORT + "/preview"), data), 400);
    }
}
