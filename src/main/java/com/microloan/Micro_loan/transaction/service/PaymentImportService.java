package com.microloan.Micro_loan.transaction.service;

import com.microloan.Micro_loan.balance.service.BalanceSnapshotService;
import com.microloan.Micro_loan.transaction.dto.PaymentImportPreview;
import com.microloan.Micro_loan.transaction.dto.PaymentImportPreview.Action;
import com.microloan.Micro_loan.transaction.dto.PaymentImportPreview.Option;
import com.microloan.Micro_loan.transaction.dto.PaymentImportRequest;
import com.microloan.Micro_loan.transaction.dto.PaymentImportRequest.Direction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.*;
import com.microloan.Micro_loan.transaction.repository.MoneyTransactionRepository;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PaymentImportService {
    private static final ZoneId RECEIPT_ZONE = ZoneId.of("Asia/Kolkata");
    private final UserRepository users;
    private final MoneyTransactionRepository repository;
    private final MoneyTransactionService transactions;
    private final BalanceSnapshotService balances;
    private final EntityManager entityManager;

    public PaymentImportService(UserRepository users, MoneyTransactionRepository repository,
                                MoneyTransactionService transactions, BalanceSnapshotService balances,
                                EntityManager entityManager) {
        this.users = users;
        this.repository = repository;
        this.transactions = transactions;
        this.balances = balances;
        this.entityManager = entityManager;
    }

    private record Payment(User payer, User recipient, UUID reporter, String currency,
                           String reference, ImportSource source) {}

    @Transactional(readOnly = true)
    public PaymentImportPreview preview(String email, PaymentImportRequest input) {
        return classify(resolve(email, input), input);
    }

    @Transactional
    public MoneyTransaction submit(String email, PaymentImportRequest input) {
        if (input.previewId() == null || input.previewId().isBlank()) throw invalid("Preview the payment first");
        // Serialize with repayment reservations, confirmations and other imports.
        balances.lockBalances();
        Payment payment = resolve(email, input);
        var review = classify(payment, input);
        if (review.action() == Action.DUPLICATE) throw conflict("Payment reference already recorded");
        if (!review.canSubmit() || !input.previewId().equals(review.previewId())) {
            throw conflict("Review the latest payment details before submitting");
        }
        if (!review.possibleDuplicates().isEmpty() && !Boolean.TRUE.equals(input.acknowledgeDuplicate())) {
            throw conflict("Check for an existing payment first");
        }

        Option option = review.options().getFirst();
        MoneyTransaction tx;
        if (option.requestId() != null) {
            tx = repository.findById(option.requestId()).orElseThrow(() -> conflict("Request unavailable"));
            // A manual decline or payment may have raced the preview. Refresh the managed row under lock.
            entityManager.refresh(tx, LockModeType.PESSIMISTIC_WRITE);
            if (!openRequest(tx)) throw conflict("Request already handled");
            tx.setStatus(Status.REPORTED_PAID);
        } else {
            boolean repayment = review.action() == Action.REPAYMENT || review.action() == Action.RECEIVED_REPAYMENT;
            tx = transactions.prepare(payment.payer(), payment.recipient(), input.amount(), payment.currency(),
                    null, option.incognito(), Origin.OFFLINE, Status.REPORTED_PAID, option.loanId(),
                    repayment && !option.incognito());
        }
        tx.recordImport(payment.reporter(), payment.reference(), input.paymentDate(), payment.source());
        return transactions.saveReport(tx);
    }

    private Payment resolve(String email, PaymentImportRequest input) {
        if (input.paymentStatus() != PaymentImportRequest.PaymentStatus.SUCCESS) {
            throw invalid("Only successful payments can be imported");
        }
        if (input.paymentDate() != null && input.paymentDate().isAfter(LocalDate.now(RECEIPT_ZONE))) {
            throw invalid("Payment date cannot be in the future");
        }
        if (input.requestId() != null && input.loanId() != null) throw invalid("Choose only one target");
        var actor = users.findByEmail(email).filter(User::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        var friend = users.findById(input.otherUserId()).filter(User::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Friend unavailable"));
        transactions.ensureConnected(actor, friend);
        boolean sent = input.direction() == Direction.SENT;
        return new Payment(sent ? actor : friend, sent ? friend : actor, actor.getId(),
                input.currency().toUpperCase(Locale.ROOT), normalize(input.paymentReference()),
                input.importSource() == null ? ImportSource.SCREENSHOT : input.importSource());
    }

    private PaymentImportPreview classify(Payment p, PaymentImportRequest in) {
        if (p.reference() != null && repository.existsByPaymentReference(p.reference())) {
            return new PaymentImportPreview(null, Action.DUPLICATE, List.of(), List.of(), false);
        }
        var entries = repository.findByPayer_IdAndRecipient_IdAndCurrencyAndStatusIn(
                p.payer().getId(), p.recipient().getId(), p.currency(),
                Set.of(Status.REQUESTED, Status.ACCEPTED, Status.REPORTED_PAID, Status.CONFIRMED));
        var similar = entries.stream()
                .filter(t -> t.getStatus() == Status.REPORTED_PAID || t.getStatus() == Status.CONFIRMED)
                .filter(t -> t.getAmount().compareTo(in.amount()) == 0)
                .filter(t -> p.reference() == null || t.getPaymentReference() == null)
                .filter(t -> in.paymentDate() == null || in.paymentDate().equals(dateOf(t)))
                .map(MoneyTransaction::getId).sorted().toList();

        var requests = entries.stream().filter(PaymentImportService::openRequest)
                .filter(t -> t.getAmount().compareTo(in.amount()) == 0)
                .filter(t -> acceptsVisibility(in, t.getVisibility() == Visibility.INCOGNITO))
                .filter(t -> in.requestId() == null || in.requestId().equals(t.getId()))
                .sorted(Comparator.comparing(MoneyTransaction::getId))
                .map(t -> new Option(t.getId(), null, t.getVisibility() == Visibility.INCOGNITO,
                        t.getAmount(), BigDecimal.ZERO)).toList();
        Action loan = in.direction() == Direction.SENT ? Action.LEND : Action.BORROW;
        if (in.requestId() != null && requests.isEmpty()) throw conflict("No matching request");
        if (!requests.isEmpty() && in.loanId() == null) {
            return review(p, in, requests.size() == 1 ? loan : Action.SELECT_REQUEST, requests, similar);
        }

        var options = balances.previewBalance(p.payer().getId()).currencies().stream()
                .filter(c -> p.currency().equals(c.currency()))
                .flatMap(c -> c.suggestedPayments().stream())
                .filter(s -> p.payer().getId().equals(s.fromUserId()) && p.recipient().getId().equals(s.toUserId()))
                .filter(s -> acceptsVisibility(in, s.privatePayment()))
                .filter(s -> !s.privatePayment() || s.loanId() != null)
                .filter(s -> in.loanId() == null || in.loanId().equals(s.loanId()))
                .map(s -> new Option(null, s.loanId(), s.privatePayment(), s.amount(),
                        in.amount().subtract(s.amount()).max(BigDecimal.ZERO)))
                .sorted(Comparator.comparing(Option::loanId, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        if (options.isEmpty()) {
            if (in.loanId() != null) throw conflict("No matching private repayment");
            // A fully reserved debt must not turn a second payment into a new loan.
            boolean reserved = entries.stream().anyMatch(t -> t.getStatus() == Status.REPORTED_PAID
                    && (t.isSettlement() || t.getLoanId() != null)
                    && acceptsVisibility(in, t.getVisibility() == Visibility.INCOGNITO));
            if (reserved) return review(p, in, Action.PENDING_REPAYMENT, List.of(), similar);
            var newLoan = new Option(null, null, Boolean.TRUE.equals(in.incognito()), null, BigDecimal.ZERO);
            return review(p, in, loan, List.of(newLoan), similar);
        }
        if (options.size() > 1) return review(p, in, Action.SELECT_REPAYMENT, options, similar);
        if (options.getFirst().excess().signum() > 0) return review(p, in, Action.EXCESS, options, similar);
        Action repayment = in.direction() == Direction.SENT ? Action.REPAYMENT : Action.RECEIVED_REPAYMENT;
        return review(p, in, repayment, options, similar);
    }

    private static boolean openRequest(MoneyTransaction tx) {
        return tx.getOrigin() == Origin.REQUEST
                && (tx.getStatus() == Status.REQUESTED || tx.getStatus() == Status.ACCEPTED);
    }

    private static boolean acceptsVisibility(PaymentImportRequest in, boolean incognito) {
        return in.incognito() == null || in.incognito() == incognito;
    }

    private static LocalDate dateOf(MoneyTransaction tx) {
        return tx.getPaymentDate() != null ? tx.getPaymentDate() : tx.getCreatedAt().atZone(RECEIPT_ZONE).toLocalDate();
    }

    private static String normalize(String reference) {
        if (reference == null || reference.isBlank()) return null;
        String cleaned = reference.replaceAll("[ -]", "");
        if (!cleaned.matches("[A-Za-z0-9]{6,64}")) throw invalid("Invalid payment reference");
        return cleaned.toUpperCase(Locale.ROOT);
    }

    // Stateless review fingerprint. Authorization and all business checks run again at submission.
    private static PaymentImportPreview review(Payment p, PaymentImportRequest in, Action action,
                                               List<Option> options, List<UUID> similar) {
        boolean allowed = switch (action) {
            case LEND, BORROW, REPAYMENT, RECEIVED_REPAYMENT -> true;
            default -> false;
        };
        String details = Arrays.asList(p.reporter(), p.payer().getId(), p.recipient().getId(),
                p.currency(), in.amount().setScale(2), p.reference(), in.paymentDate(), p.source(),
                action, options, similar).toString();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(details.getBytes(StandardCharsets.UTF_8));
            return new PaymentImportPreview(HexFormat.of().formatHex(digest), action, options, similar, allowed);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
