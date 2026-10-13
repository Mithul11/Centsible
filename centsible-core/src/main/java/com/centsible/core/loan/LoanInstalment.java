package com.centsible.core.loan;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

/** One stored row of a loan's amortization schedule. Never updated or deleted (a trigger enforces it too). */
@Entity
@Immutable
@IdClass(LoanInstalment.Key.class)
@Table(name = "loan_instalment")
public class LoanInstalment implements Persistable<LoanInstalment.Key> {

    /** Composite key: (loan, instalment number). */
    public static class Key implements Serializable {
        private UUID loanId;
        private Integer instalmentNo;

        public Key() {
        }

        public Key(UUID loanId, Integer instalmentNo) {
            this.loanId = loanId;
            this.instalmentNo = instalmentNo;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key other && Objects.equals(loanId, other.loanId)
                    && Objects.equals(instalmentNo, other.instalmentNo);
        }

        @Override
        public int hashCode() {
            return Objects.hash(loanId, instalmentNo);
        }
    }

    @Id
    @Column(name = "loan_id")
    private UUID loanId;

    @Id
    @Column(name = "instalment_no")
    private Integer instalmentNo;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "due_date", nullable = false, updatable = false)
    private LocalDate dueDate;

    @Column(name = "opening_balance", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal openingBalance;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal payment;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal principal;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal interest;

    @Column(name = "closing_balance", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal closingBalance;

    @Transient
    private boolean isNew = true;

    protected LoanInstalment() {
    }

    LoanInstalment(UUID loanId, UUID userId, ScheduledInstalment row) {
        this.loanId = loanId;
        this.instalmentNo = row.number();
        this.userId = userId;
        this.dueDate = row.dueDate();
        this.openingBalance = row.openingBalance().toBigDecimal();
        this.payment = row.payment().toBigDecimal();
        this.principal = row.principal().toBigDecimal();
        this.interest = row.interest().toBigDecimal();
        this.closingBalance = row.closingBalance().toBigDecimal();
    }

    ScheduledInstalment toScheduled(Currency currency) {
        return new ScheduledInstalment(instalmentNo, dueDate, Money.of(openingBalance, currency),
                Money.of(payment, currency), Money.of(principal, currency), Money.of(interest, currency),
                Money.of(closingBalance, currency));
    }

    @Override
    public Key getId() {
        return new Key(loanId, instalmentNo);
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }

    public UUID getLoanId() {
        return loanId;
    }

    public int getInstalmentNo() {
        return instalmentNo;
    }
}
