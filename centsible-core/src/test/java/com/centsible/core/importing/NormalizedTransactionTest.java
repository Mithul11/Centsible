package com.centsible.core.importing;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.ledger.DedupKeys;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shape every import source produces: amount sign rules, reference normalisation and the dedup key. */
class NormalizedTransactionTest {

    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-00000000a003");
    private static final LocalDate DATE = LocalDate.of(2026, 3, 31);

    @Test
    void zero_and_negative_amounts_are_rejected() {
        assertThatThrownBy(() -> txn(Money.zeroInr(), TransactionDirection.DEBIT, "R1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> txn(Money.inr("-0.01"), TransactionDirection.CREDIT, "R1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void the_dedup_key_is_signed_by_direction_and_independent_of_scale_and_source() {
        NormalizedTransaction debit = txn(Money.inr("486"), TransactionDirection.DEBIT, " upi600000000001 ");
        NormalizedTransaction sameAtScaleFour = new NormalizedTransaction(DATE, Money.inr(new BigDecimal("486.0000")),
                TransactionDirection.DEBIT, "different words", ACCOUNT, TransactionSource.CHAT, "UPI600000000001");
        NormalizedTransaction credit = txn(Money.inr("486"), TransactionDirection.CREDIT, "UPI600000000001");

        assertThat(debit.reference()).isEqualTo("UPI600000000001");
        assertThat(debit.dedupHash())
                .isEqualTo(sameAtScaleFour.dedupHash())
                .isEqualTo(DedupKeys.hash(ACCOUNT, DATE, Money.inr("-486.00"), "UPI600000000001"));
        assertThat(credit.dedupHash())
                .isEqualTo(DedupKeys.hash(ACCOUNT, DATE, Money.inr("486.00"), "UPI600000000001"))
                .isNotEqualTo(debit.dedupHash());
    }

    @Test
    void blank_references_mean_no_dedup_key_and_overlong_ones_are_rejected() {
        assertThat(txn(Money.inr("1"), TransactionDirection.DEBIT, " \t ").reference()).isNull();
        assertThat(txn(Money.inr("1"), TransactionDirection.DEBIT, " \t ").dedupHash()).isNull();
        assertThat(txn(Money.inr("1"), TransactionDirection.DEBIT, " " + "r".repeat(100) + " ").reference())
                .isEqualTo("R".repeat(100));
        assertThatThrownBy(() -> txn(Money.inr("1"), TransactionDirection.DEBIT, "r".repeat(101)))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void dates_on_either_side_of_midnight_give_different_keys() {
        NormalizedTransaction lastOfMonth = txn(Money.inr("60"), TransactionDirection.DEBIT, "R1");
        NormalizedTransaction firstOfNext = new NormalizedTransaction(DATE.plusDays(1), Money.inr("60"),
                TransactionDirection.DEBIT, "x", ACCOUNT, TransactionSource.CSV, "R1");

        assertThat(firstOfNext.date()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(firstOfNext.dedupHash()).isNotEqualTo(lastOfMonth.dedupHash());
    }

    private static NormalizedTransaction txn(Money amount, TransactionDirection direction, String reference) {
        return new NormalizedTransaction(DATE, amount, direction, "DEMO", ACCOUNT, TransactionSource.CSV, reference);
    }
}
