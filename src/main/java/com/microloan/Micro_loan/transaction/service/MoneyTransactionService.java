package com.microloan.Micro_loan.transaction.service;

import com.microloan.Micro_loan.notification.service.NotificationService;
import com.microloan.Micro_loan.balance.service.BalanceSnapshotService;
import com.microloan.Micro_loan.connection.entity.ConnectionRequest.Status;
import com.microloan.Micro_loan.connection.repository.ConnectionRequestRepository;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Origin;
import com.microloan.Micro_loan.transaction.entity.MoneyTransaction.Visibility;
import com.microloan.Micro_loan.transaction.repository.MoneyTransactionRepository;
import com.microloan.Micro_loan.user.entity.User;
import com.microloan.Micro_loan.user.repository.UserRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class MoneyTransactionService {

    private final MoneyTransactionRepository transactionRepository;
    private final ConnectionRequestRepository connectionRepository;
    private final UserRepository userRepository;
    private final NotificationService notifications;
    private final BalanceSnapshotService balanceSnapshotService;

    public MoneyTransactionService(MoneyTransactionRepository transactionRepository,
                                   ConnectionRequestRepository connectionRepository,
                                   UserRepository userRepository,
                                   BalanceSnapshotService balanceSnapshotService, NotificationService notifications) {
        this.notifications = notifications;
        this.transactionRepository = transactionRepository;
        this.connectionRepository = connectionRepository;
        this.userRepository = userRepository;
        this.balanceSnapshotService = balanceSnapshotService;
    }

    public MoneyTransaction requestMoney(String recipientEmail, String payerEmail, BigDecimal amount,
                                         String currency, String note, boolean incognito) {
        User recipient = findUser(recipientEmail);
        User payer = findUser(payerEmail);
        ensureConnected(recipient, payer);
        return create(payer, recipient, amount, currency, note, incognito, Origin.REQUEST,
                MoneyTransaction.Status.REQUESTED, null, false);
    }

    public MoneyTransaction recordOfflinePayment(String payerEmail, String recipientEmail, BigDecimal amount,
                                                 String currency, String note, boolean incognito) {
        User payer = findUser(payerEmail);
        User recipient = findUser(recipientEmail);
        ensureConnected(payer, recipient);
        return create(payer, recipient, amount, currency, note, incognito, Origin.OFFLINE,
                MoneyTransaction.Status.REPORTED_PAID, null, false);
    }

    @Transactional(readOnly = true)
    public List<MoneyTransaction> incomingRequests(String email) {
        return transactionRepository.findIncoming(findUser(email).getId(), MoneyTransaction.Status.REQUESTED);
    }

    @Transactional(readOnly = true)
    public List<MoneyTransaction> outgoingRequests(String email) {
        User user = findUser(email);
        // Outgoing requests are those the current user initiated as the recipient (the other person is the payer).
        return transactionRepository.findOutgoing(user.getId(), MoneyTransaction.Status.REQUESTED);
    }

    @Transactional(readOnly = true)
    public List<MoneyTransaction> history(String email) {
        return transactionRepository.findHistory(findUser(email).getId());
    }

    public MoneyTransaction acceptRequest(String email, UUID transactionId) {
        MoneyTransaction transaction = findTransaction(transactionId);
        requireParticipantEmail(transaction.getPayer(), email, "Only the requested payer can accept this request");
        requireStatus(transaction, MoneyTransaction.Status.REQUESTED);
        transaction.setStatus(MoneyTransaction.Status.ACCEPTED);
        MoneyTransaction saved = transactionRepository.save(transaction);
        notifications.payment(saved);
        return saved;
    }

    public MoneyTransaction declineRequest(String email, UUID transactionId) {
        MoneyTransaction transaction = findTransaction(transactionId);
        requireParticipantEmail(transaction.getPayer(), email, "Only the requested payer can decline this request");
        requireStatus(transaction, MoneyTransaction.Status.REQUESTED);
        transaction.setStatus(MoneyTransaction.Status.DECLINED);
        MoneyTransaction saved = transactionRepository.save(transaction);
        notifications.payment(saved);
        return saved;
    }

    public MoneyTransaction reportPaid(String email, UUID transactionId) {
        MoneyTransaction transaction = findTransaction(transactionId);
        requireParticipantEmail(transaction.getPayer(), email, "Only the payer can report this payment as sent");
        // Older clients can still accept first. New clients report payment directly.
        if (transaction.getStatus() != MoneyTransaction.Status.REQUESTED
                && transaction.getStatus() != MoneyTransaction.Status.ACCEPTED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This request is no longer awaiting payment");
        }
        transaction.setStatus(MoneyTransaction.Status.REPORTED_PAID);
        MoneyTransaction saved = transactionRepository.save(transaction);
        notifications.payment(saved);
        return saved;
    }

    public MoneyTransaction settle(String email, UUID recipientId, BigDecimal amount, String currency) {
        balanceSnapshotService.lockBalances();
        User payer = findUser(email);
        User recipient = userRepository.findById(recipientId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recipient not found"));
        ensureConnected(payer, recipient);
        String code = currency.toUpperCase(java.util.Locale.ROOT);
        requireSharedSuggestion(payer, recipient, code, amount);
        return create(payer, recipient, amount, code, null, false, Origin.OFFLINE,
                MoneyTransaction.Status.REPORTED_PAID, null, true);
    }

    private void requireSharedSuggestion(User payer, User recipient, String currency, BigDecimal amount) {
        boolean available = balanceSnapshotService.getBalance(payer.getEmail()).currencies().stream()
                .filter(balance -> balance.currency().equals(currency))
                .flatMap(balance -> balance.suggestedPayments().stream())
                .anyMatch(payment -> !payment.privatePayment() && payment.fromUserId().equals(payer.getId())
                        && payment.toUserId().equals(recipient.getId()) && payment.amount().compareTo(amount) >= 0);
        if (!available) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This suggested payment has changed");
        }
    }

    public MoneyTransaction repay(String email, UUID loanId, BigDecimal amount) {
        balanceSnapshotService.lockBalances();
        MoneyTransaction loan = findTransaction(loanId);
        requireParticipantEmail(loan.getRecipient(), email, "Only the borrower can record a repayment");
        requireStatus(loan, MoneyTransaction.Status.CONFIRMED);
        if (!loan.isTrackedLoan() || loan.getLoanId() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select the original loan");
        }
        ensureConnected(loan.getRecipient(), loan.getPayer());
        if (loan.getVisibility() == Visibility.SHARED) {
            requireSharedSuggestion(loan.getRecipient(), loan.getPayer(), loan.getCurrency(), amount);
        }
        // The loan row stays locked until the new repayment is committed.
        BigDecimal reserved = transactionRepository.findByLoanId(loanId).stream()
                .filter(t -> t.getStatus() == MoneyTransaction.Status.CONFIRMED
                        || t.getStatus() == MoneyTransaction.Status.REPORTED_PAID)
                .map(MoneyTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.compareTo(loan.getAmount().subtract(reserved)) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Repayment exceeds the available balance");
        }
        return create(loan.getRecipient(), loan.getPayer(), amount, loan.getCurrency(), null,
                loan.getVisibility() == Visibility.INCOGNITO, Origin.OFFLINE,
                MoneyTransaction.Status.REPORTED_PAID, loanId, false);
    }

    public MoneyTransaction confirm(String email, UUID transactionId) {
        balanceSnapshotService.lockBalances();
        MoneyTransaction transaction = findTransaction(transactionId);
        requireParticipantEmail(transaction.confirmationUser(), email, "Only the other participant can confirm");
        requireStatus(transaction, MoneyTransaction.Status.REPORTED_PAID);
        transaction.setStatus(MoneyTransaction.Status.CONFIRMED);
        MoneyTransaction confirmed = transactionRepository.save(transaction);
        notifications.payment(confirmed);
        if (confirmed.getVisibility() == Visibility.SHARED) {
            transactionRepository.flush();
            balanceSnapshotService.refreshComponentsFor(List.of(
                    confirmed.getPayer().getId(), confirmed.getRecipient().getId()));
        }
        return confirmed;
    }

    public MoneyTransaction dispute(String email, UUID transactionId) {
        balanceSnapshotService.lockBalances();
        MoneyTransaction transaction = findTransaction(transactionId);
        requireParticipantEmail(transaction.confirmationUser(), email, "Only the other participant can dispute");
        requireStatus(transaction, MoneyTransaction.Status.REPORTED_PAID);
        transaction.setStatus(MoneyTransaction.Status.DISPUTED);
        MoneyTransaction saved = transactionRepository.save(transaction);
        notifications.payment(saved);
        refreshReservation(saved);
        return saved;
    }

    private void refreshReservation(MoneyTransaction payment) {
        if (payment.getVisibility() == Visibility.SHARED && (payment.isSettlement() || payment.getLoanId() != null)) {
            transactionRepository.flush();
            balanceSnapshotService.refreshComponentsFor(List.of(payment.getPayer().getId(), payment.getRecipient().getId()));
        }
    }

    private MoneyTransaction create(User payer, User recipient, BigDecimal amount, String currency, String note,
                                    boolean incognito, Origin origin, MoneyTransaction.Status status, UUID loanId, boolean settlement) {
        return saveReport(prepare(payer, recipient, amount, currency, note, incognito, origin, status, loanId, settlement));
    }

    MoneyTransaction prepare(User payer, User recipient, BigDecimal amount, String currency, String note,
                             boolean incognito, Origin origin, MoneyTransaction.Status status, UUID loanId, boolean settlement) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || amount.scale() > 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Amount must be positive with at most 2 decimal places");
        }
        MoneyTransaction transaction = new MoneyTransaction();
        transaction.setLoanId(loanId);
        transaction.setSettlement(settlement);
        transaction.setTrackedLoan(loanId == null && !settlement);
        transaction.setPayer(payer);
        transaction.setRecipient(recipient);
        transaction.setAmount(amount);
        transaction.setCurrency(currency.trim().toUpperCase());
        transaction.setNote(note == null || note.isBlank() ? null : note.trim());
        transaction.setVisibility(incognito ? Visibility.INCOGNITO : Visibility.SHARED);
        transaction.setOrigin(origin);
        transaction.setStatus(status);
        return transaction;
    }

    MoneyTransaction saveReport(MoneyTransaction transaction) {
        MoneyTransaction saved = transactionRepository.save(transaction);
        notifications.payment(saved);
        refreshReservation(saved);
        return saved;
    }

    void ensureConnected(User first, User second) {
        if (first.getId().equals(second.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A transaction must be between two different users");
        }
        if (!connectionRepository.existsBetweenUsersWithStatus(first.getId(), second.getId(), Status.ACCEPTED)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Transactions are only allowed between connected users");
        }
    }

    private User findUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private MoneyTransaction findTransaction(UUID id) {
        return transactionRepository.findWithUsersById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transaction not found"));
    }

    private static void requireParticipantEmail(User expected, String email, String message) {
        if (!expected.getEmail().equals(email)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
        }
    }

    private static void requireStatus(MoneyTransaction transaction, MoneyTransaction.Status status) {
        if (transaction.getStatus() != status) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Transaction is not in the required state");
        }
    }
}
