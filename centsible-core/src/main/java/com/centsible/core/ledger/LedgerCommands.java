package com.centsible.core.ledger;

import com.centsible.core.money.Money;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/** Inputs to {@link AccountService} and {@link TransactionService}. Rules are checked by the services. */
public final class LedgerCommands {

    private LedgerCommands() {
    }

    /**
     * @param currency       defaults to INR when null
     * @param openingBalance optional; may be negative (e.g. card dues). Posted against the EXTERNAL account.
     * @param openingDate    date of the opening balance; defaults to today in India
     */
    public record CreateAccount(String name, AccountType type, Currency currency, Money openingBalance,
                                LocalDate openingDate) {
    }

    /**
     * @param toAccountId required for {@link TransactionKind#TRANSFER}, must be null otherwise
     * @param amount      positive, in the account's currency
     * @param splits      optional; if present they must sum exactly to {@code amount}
     */
    public record RecordTransaction(TransactionKind kind, UUID accountId, UUID toAccountId, Money amount,
                                    LocalDate date, String description, String category, List<String> tags,
                                    List<SplitLine> splits) {
    }

    /**
     * Where a recorded transaction came from. Stored with it for the audit trail; a non-blank {@code reference}
     * (bank reference, UPI RRN, cheque number) also makes it subject to cross-source dedup.
     */
    public record Origin(TransactionSource source, String reference) {

        public static Origin manual() {
            return new Origin(TransactionSource.MANUAL, null);
        }
    }

    /** Replaces the descriptive details. {@code expectedVersion} guards against lost updates. */
    public record UpdateDetails(long expectedVersion, String description, String category, List<String> tags,
                                List<SplitLine> splits) {
    }

    /**
     * @param date   date of the reversing entries; defaults to the original transaction's date so the
     *               mistaken entry nets out on the same day
     * @param reason optional; stored as the reversal's description
     */
    public record Reverse(LocalDate date, String reason) {
    }

    /**
     * All fields optional. Amount bounds apply to the transaction amount and are inclusive.
     *
     * @param uncategorized when true, only expenses and incomes that have no category and no categorised split
     * @param text          case-insensitive substring of the description, matched literally ({@code %} and
     *                      {@code _} are not wildcards); at most {@link TransactionService#MAX_TEXT_QUERY_LENGTH}
     *                      characters
     */
    public record TransactionFilter(LocalDate from, LocalDate to, String category, UUID accountId,
                                    Money minAmount, Money maxAmount, boolean uncategorized, String text) {

        /** Without the uncategorized and text filters. */
        public TransactionFilter(LocalDate from, LocalDate to, String category, UUID accountId,
                                 Money minAmount, Money maxAmount) {
            this(from, to, category, accountId, minAmount, maxAmount, false, null);
        }

        public static TransactionFilter none() {
            return new TransactionFilter(null, null, null, null, null, null, false, null);
        }
    }
}
