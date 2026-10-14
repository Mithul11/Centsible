package com.centsible.core.importing.email;

import com.centsible.core.importing.email.BankAlert.AlertKind;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionDetector;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

/** A parsed bank alert waiting for the user to preview and confirm (or dismiss). Never in the ledger by itself. */
@Entity
@Table(name = "email_import")
public class PendingEmailImport {

    public enum Status { PENDING, DISMISSED }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "message_key", nullable = false, updatable = false, length = 64)
    private String messageKey;

    @Column(name = "bank_id", nullable = false, updatable = false, length = 40)
    private String bankId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 16)
    private AlertKind kind;

    @Column(name = "account_last4", updatable = false, length = 4)
    private String accountLast4;

    @Column(name = "txn_date", nullable = false, updatable = false)
    private LocalDate date;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currencyCode;

    @Column(updatable = false, length = 500)
    private String description;

    @Column(updatable = false, length = 100)
    private String reference;

    @Column(name = "injection_flags", updatable = false, length = 255)
    private String injectionFlags;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected PendingEmailImport() {
    }

    PendingEmailImport(UUID userId, String messageKey, BankAlert alert, Instant receivedAt, Instant now) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.messageKey = messageKey;
        this.bankId = alert.bankId();
        this.kind = alert.kind();
        this.accountLast4 = alert.accountLast4();
        this.date = alert.date();
        this.amount = alert.amount().toBigDecimal();
        this.currencyCode = alert.amount().currency().getCurrencyCode();
        this.description = alert.description();
        this.reference = alert.reference();
        this.injectionFlags = InjectionDetector.toStorage(alert.flags());
        this.status = Status.PENDING;
        this.receivedAt = receivedAt;
        this.createdAt = now;
    }

    void dismiss() {
        this.status = Status.DISMISSED;
    }

    public BankAlert toAlert() {
        return new BankAlert(bankId, kind, date, Money.of(amount, Currency.getInstance(currencyCode)), description,
                reference, accountLast4, InjectionDetector.fromStorage(injectionFlags));
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getMessageKey() {
        return messageKey;
    }

    public Status getStatus() {
        return status;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
