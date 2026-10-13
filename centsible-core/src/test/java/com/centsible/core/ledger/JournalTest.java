package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JournalTest {

    private final UUID bank = UUID.randomUUID();
    private final UUID wallet = UUID.randomUUID();
    private final UUID card = UUID.randomUUID();
    private final UUID external = UUID.randomUUID();

    @Test
    void expense_debits_the_account_and_credits_external() {
        List<Posting> postings = Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("499.99"));

        assertThat(postings).containsExactly(
                new Posting(bank, Money.inr("-499.99")),
                new Posting(external, Money.inr("499.99")));
        assertThat(sum(postings).isZero()).isTrue();
    }

    @Test
    void income_credits_the_account() {
        assertThat(Journal.postingsFor(TransactionKind.INCOME, bank, external, Money.inr("85000")))
                .containsExactly(
                        new Posting(bank, Money.inr("85000.00")),
                        new Posting(external, Money.inr("-85000.00")));
    }

    @Test
    void transfer_between_own_accounts_is_two_entries_summing_to_zero() {
        List<Posting> postings = Journal.postingsFor(TransactionKind.TRANSFER, bank, wallet, Money.inr("2000.50"));

        assertThat(postings).hasSize(2).containsExactly(
                new Posting(bank, Money.inr("-2000.50")),
                new Posting(wallet, Money.inr("2000.50")));
        assertThat(sum(postings)).isEqualTo(Money.zeroInr());
        assertThat(postings).noneMatch(posting -> posting.accountId().equals(external));
    }

    @Test
    void opening_balance_may_be_negative_for_card_dues() {
        assertThat(Journal.postingsFor(TransactionKind.OPENING_BALANCE, card, external, Money.inr("-12000.00")))
                .containsExactly(
                        new Posting(card, Money.inr("-12000.00")),
                        new Posting(external, Money.inr("12000.00")));
    }

    @Test
    void balances_are_derived_from_entries() {
        /*
         * Bank:    opening +10000.00, salary +50000.00, rent -15000.00, transfer to wallet -2000.50,
         *          groceries reversal: -1234.56 then +1234.56
         *          = 10000.00 + 50000.00 - 15000.00 - 2000.50 - 1234.56 + 1234.56 = 42999.50
         * Wallet:  transfer +2000.50, chai -20.00 = 1980.50
         * External mirrors everything that crossed the boundary:
         *          -10000.00 - 50000.00 + 15000.00 + 1234.56 - 1234.56 + 20.00 = -44980.00
         * Net worth (bank + wallet) = 42999.50 + 1980.50 = 44980.00 = -(external), so the ledger sums to zero.
         */
        List<Posting> ledger = new ArrayList<>();
        ledger.addAll(Journal.postingsFor(TransactionKind.OPENING_BALANCE, bank, external, Money.inr("10000.00")));
        ledger.addAll(Journal.postingsFor(TransactionKind.INCOME, bank, external, Money.inr("50000")));
        ledger.addAll(Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("15000.0")));
        ledger.addAll(Journal.postingsFor(TransactionKind.TRANSFER, bank, wallet, Money.inr("2000.50")));
        List<Posting> groceries = Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("1234.56"));
        ledger.addAll(groceries);
        ledger.addAll(Journal.reversalOf(groceries));
        ledger.addAll(Journal.postingsFor(TransactionKind.EXPENSE, wallet, external, Money.inr("20")));

        assertThat(Journal.balanceOf(bank, ledger, Money.INR)).isEqualTo(Money.inr("42999.50"));
        assertThat(Journal.balanceOf(wallet, ledger, Money.INR)).isEqualTo(Money.inr("1980.50"));
        assertThat(Journal.balanceOf(external, ledger, Money.INR)).isEqualTo(Money.inr("-44980.00"));
        assertThat(sum(ledger).isZero()).isTrue();
    }

    @Test
    void balance_of_an_account_with_no_entries_is_zero() {
        assertThat(Journal.balanceOf(bank, List.of(), Money.INR)).isEqualTo(Money.zeroInr());
    }

    @Test
    void balance_can_go_negative() {
        List<Posting> ledger = Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("0.01"));
        assertThat(Journal.balanceOf(bank, ledger, Money.INR)).isEqualTo(Money.inr("-0.01"));
    }

    @Test
    void reversal_negates_every_leg_and_nets_each_account_to_zero() {
        List<Posting> original = Journal.postingsFor(TransactionKind.TRANSFER, bank, wallet, Money.inr("333.3333"));
        List<Posting> reversal = Journal.reversalOf(original);

        assertThat(reversal).containsExactly(
                new Posting(bank, Money.inr("333.3333")),
                new Posting(wallet, Money.inr("-333.3333")));
        List<Posting> both = new ArrayList<>(original);
        both.addAll(reversal);
        assertThat(Journal.balanceOf(bank, both, Money.INR).isZero()).isTrue();
        assertThat(Journal.balanceOf(wallet, both, Money.INR).isZero()).isTrue();
    }

    @Test
    void scale_differences_do_not_matter() {
        assertThat(Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("10.0")))
                .isEqualTo(Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("10.00")));
    }

    @Test
    void rejects_zero_negative_and_same_account() {
        assertThatThrownBy(() -> Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.zeroInr()))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Journal.postingsFor(TransactionKind.EXPENSE, bank, external, Money.inr("-1")))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> Journal.postingsFor(TransactionKind.TRANSFER, bank, bank, Money.inr("1")))
                .isInstanceOf(DomainValidationException.class);
    }

    @Test
    void unbalanced_postings_are_rejected() {
        List<Posting> unbalanced = List.of(new Posting(bank, Money.inr("-10.00")), new Posting(wallet, Money.inr("9.99")));
        assertThatThrownBy(() -> Journal.requireBalanced(unbalanced))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("INR -0.01");
        assertThatThrownBy(() -> Journal.requireBalanced(List.of(new Posting(bank, Money.inr("1")))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void a_zero_posting_cannot_exist() {
        assertThatThrownBy(() -> new Posting(bank, Money.inr("0.0000"))).isInstanceOf(IllegalArgumentException.class);
    }

    private static Money sum(List<Posting> postings) {
        return Money.sum(postings.stream().map(Posting::amount).toList(), Money.INR);
    }
}
