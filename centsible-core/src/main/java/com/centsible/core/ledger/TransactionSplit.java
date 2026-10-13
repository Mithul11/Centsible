package com.centsible.core.ledger;

import com.centsible.core.money.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;

/**
 * A category share of a transaction. Splits are categorisation metadata: they do not post ledger
 * entries, and together they always sum to the parent transaction's amount.
 */
@Entity
@Table(name = "transaction_split")
public class TransactionSplit {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id", nullable = false, updatable = false)
    private LedgerTransaction transaction;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(length = 64)
    private String category;

    @Column(length = 200)
    private String note;

    protected TransactionSplit() {
    }

    TransactionSplit(LedgerTransaction transaction, int lineNo, SplitLine line) {
        this.transaction = transaction;
        this.lineNo = lineNo;
        this.amount = line.amount().toBigDecimal();
        this.category = line.category();
        this.note = line.note();
    }

    SplitLine toLine(Currency currency) {
        return new SplitLine(Money.of(amount, currency), category, note);
    }

    public int getLineNo() {
        return lineNo;
    }
}
