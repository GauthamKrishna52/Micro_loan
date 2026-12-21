package com.microloan.Micro_loan.transaction.entity;

import com.microloan.Micro_loan.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "money_transaction")
public class MoneyTransaction {

    public enum Status { REQUESTED, ACCEPTED, REPORTED_PAID, CONFIRMED, DECLINED, DISPUTED }
    public enum Visibility { SHARED, INCOGNITO }
    public enum Origin { REQUEST, OFFLINE }

    @Id
    @GeneratedValue
    private UUID id;

    public enum ImportSource { SCREENSHOT, SHARED_RECEIPT }

    @Column(name = "payment_reference", unique = true, length = 64)
    private String paymentReference;

    @Column(name = "payment_date")
    private LocalDate paymentDate;

    @Column(name = "reported_by_user_id")
    private UUID reportedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "import_source", length = 20)
    private ImportSource importSource;

    @Column(name = "recipient_acknowledged")
    private Boolean recipientAcknowledged;

    public void recordImport(UUID reporter, String reference, LocalDate date, ImportSource source) {
        reportedByUserId = reporter;
        paymentReference = reference;
        paymentDate = date;
        importSource = source;
        recipientAcknowledged = recipient.getId().equals(reporter);
    }

    public String getPaymentReference() { return paymentReference; }
    public LocalDate getPaymentDate() { return paymentDate; }
    public UUID getReportedByUserId() { return reportedByUserId; }
    public ImportSource getImportSource() { return importSource; }
    public boolean isRecipientReporter() { return Boolean.TRUE.equals(recipientAcknowledged); }
    public User confirmationUser() { return isRecipientReporter() ? payer : recipient; }

    @Column(name = "loan_id")
    private UUID loanId;

    // Nullable so historical offline payments remain distinguishable from settlements.
    @Column(name = "shared_settlement")
    private Boolean sharedSettlement;

    public boolean isSettlement() { return Boolean.TRUE.equals(sharedSettlement); }
    public void setSettlement(boolean settlement) { this.sharedSettlement = settlement; }

    // Older payments predate loan tracking and may themselves be repayments.
    @Column(name = "tracked_loan")
    private Boolean trackedLoan;

    public boolean isTrackedLoan() { return Boolean.TRUE.equals(trackedLoan); }
    public void setTrackedLoan(boolean trackedLoan) { this.trackedLoan = trackedLoan; }

    public UUID getLoanId() { return loanId; }
    public void setLoanId(UUID loanId) { this.loanId = loanId; }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payer_id", nullable = false)
    private User payer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipient_id", nullable = false)
    private User recipient;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(length = 500)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Visibility visibility;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Origin origin;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @PrePersist
    void prePersist() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void preUpdate() { updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public User getPayer() { return payer; }
    public void setPayer(User payer) { this.payer = payer; }
    public User getRecipient() { return recipient; }
    public void setRecipient(User recipient) { this.recipient = recipient; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public Visibility getVisibility() { return visibility; }
    public void setVisibility(Visibility visibility) { this.visibility = visibility; }
    public Origin getOrigin() { return origin; }
    public void setOrigin(Origin origin) { this.origin = origin; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
