package com.centsible.core.importing.email;

import com.centsible.core.importing.NormalizedTransaction;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.ledger.TransactionSource;
import com.centsible.core.money.Money;
import com.centsible.core.safety.InjectionFlag;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What a bank alert email says, parsed. A transaction alert becomes a {@link NormalizedTransaction} (source EMAIL)
 * once the user picks the account; a balance alert is only an observation and never touches the ledger.
 *
 * @param amount       the transaction amount, or for {@link AlertKind#BALANCE} the reported balance
 * @param accountLast4 the last four digits the alert shows; never a full account number
 * @param flags        injection flags from the subject, body and description
 */
public record BankAlert(String bankId, AlertKind kind, LocalDate date, Money amount, String description,
                        String reference, String accountLast4, Set<InjectionFlag> flags) {

    public enum AlertKind {
        DEBIT, CREDIT, EMI_DEBIT, BALANCE;

        public TransactionDirection direction() {
            return switch (this) {
                case DEBIT, EMI_DEBIT -> TransactionDirection.DEBIT;
                case CREDIT -> TransactionDirection.CREDIT;
                case BALANCE -> null;
            };
        }
    }

    public BankAlert {
        Objects.requireNonNull(bankId, "bankId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(amount, "amount");
        flags = flags == null ? Set.of() : Set.copyOf(flags);
    }

    public boolean isTransaction() {
        return kind != AlertKind.BALANCE;
    }

    public NormalizedTransaction toTransaction(UUID accountId) {
        if (!isTransaction()) {
            throw new IllegalStateException("A balance alert is not a transaction.");
        }
        return new NormalizedTransaction(date, amount, kind.direction(), description, accountId,
                TransactionSource.EMAIL, reference);
    }
}
