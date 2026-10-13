package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.idempotency.IdempotentOperation;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import com.centsible.core.money.Money;
import com.centsible.core.money.SupportedCurrencies;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Accounts and their derived balances. Every method takes the requesting user's ID and is scoped to it. */
@Service
public class AccountService {

    public static final int MAX_NAME_LENGTH = 100;

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;
    private final LedgerWriter ledger;
    private final IdempotentExecutor idempotent;
    private final Clock clock;

    AccountService(AccountRepository accounts, LedgerEntryRepository entries, LedgerWriter ledger,
                   IdempotentExecutor idempotent, Clock clock) {
        this.accounts = accounts;
        this.entries = entries;
        this.ledger = ledger;
        this.idempotent = idempotent;
        this.clock = clock;
    }

    /**
     * Creates an account, optionally with an opening balance posted against the user's EXTERNAL account.
     * Retrying with the same key and request returns the original account and posts nothing.
     */
    public IdempotentResult<AccountView> createAccount(UUID userId, IdempotencyKey key, CreateAccount command) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(key, "key");
        String name = requireName(command.name());
        AccountType type = command.type();
        if (type == null || !type.isUserFacing()) {
            throw new DomainValidationException("Account type must be one of BANK, CARD, CASH, WALLET.");
        }
        Currency currency = command.currency() == null ? Money.INR : command.currency();
        if (!SupportedCurrencies.isSupported(currency)) {
            // Checked before anything is written: an account in a currency Money cannot hold (XAU, XXX, XDR)
            // would make every later read of the user's accounts fail.
            throw new DomainValidationException("Unsupported currency: " + currency.getCurrencyCode()
                    + ". Supported: " + SupportedCurrencies.codes() + ".");
        }
        Money opening = command.openingBalance();
        if (opening != null && !opening.currency().equals(currency)) {
            throw new DomainValidationException("Opening balance must be in the account's currency.");
        }
        // The fingerprint uses the requested date (possibly null), not the defaulted one, so a retry on a
        // later day still matches.
        String fingerprint = RequestFingerprint.of(name, type, currency.getCurrencyCode(),
                opening == null ? null : opening.toPlainString(), command.openingDate());

        return idempotent.execute(userId, key, IdempotentOperation.CREATE_ACCOUNT, fingerprint, accountId -> {
            Instant now = ledger.now();
            Account account = new Account(accountId, userId, name, type, currency, now);
            accounts.save(account);
            if (opening != null && !opening.isZero()) {
                LocalDate date = command.openingDate() == null ? TimeZones.todayInIndia(clock) : command.openingDate();
                Account external = ledger.externalAccount(userId, currency);
                LedgerTransaction header = new LedgerTransaction(UUID.randomUUID(), userId,
                        TransactionKind.OPENING_BALANCE, accountId, external.getId(), opening, date, null,
                        key.value(), now);
                header.replaceDetails("Opening balance", null, List.of(), List.of(), now);
                ledger.post(header, Journal.postingsFor(TransactionKind.OPENING_BALANCE, accountId,
                        external.getId(), opening));
            }
        }, this::loadAccount);
    }

    @Transactional(readOnly = true)
    public AccountView getAccount(UUID userId, UUID accountId) {
        return loadAccount(userId, accountId);
    }

    /** The balance at the end of {@code asOf} (inclusive), from entries dated on or before it. */
    @Transactional(readOnly = true)
    public AccountView getAccountAsOf(UUID userId, UUID accountId, LocalDate asOf) {
        Objects.requireNonNull(asOf, "asOf");
        Account account = ledger.requireUserAccount(userId, accountId);
        return AccountView.of(account, toMoney(entries.sumForAccountAsOf(userId, accountId, asOf), account));
    }

    @Transactional(readOnly = true)
    public List<AccountView> listAccounts(UUID userId) {
        Map<UUID, BigDecimal> sums = new HashMap<>();
        for (Object[] row : entries.sumsByAccount(userId)) {
            sums.put((UUID) row[0], (BigDecimal) row[1]);
        }
        return accounts.findByUserIdAndTypeNotOrderByCreatedAtAscIdAsc(userId, AccountType.EXTERNAL).stream()
                .map(account -> AccountView.of(account, toMoney(sums.get(account.getId()), account)))
                .toList();
    }

    private AccountView loadAccount(UUID userId, UUID accountId) {
        Account account = ledger.requireUserAccount(userId, accountId);
        return AccountView.of(account, toMoney(entries.sumForAccount(userId, accountId), account));
    }

    /**
     * Wraps a derived balance. Writes are rejected when they would push a balance out of the NUMERIC(19,4)
     * range ({@link LedgerWriter#post}), but entries are immutable, so a read must still work if such a sum
     * exists anyway (e.g. two concurrent writes that each passed the check). Then the balance is reported as
     * unavailable (null) instead of failing every account read for the user.
     */
    private static Money toMoney(BigDecimal sum, Account account) {
        if (sum == null) {
            return Money.zero(account.getCurrency());
        }
        if (!Money.fits(sum)) {
            log.warn("Derived balance of account {} is outside the NUMERIC(19,4) range; reporting it as unavailable.",
                    account.getId());
            return null;
        }
        return Money.of(sum, account.getCurrency());
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new DomainValidationException("Account name must be 1 to " + MAX_NAME_LENGTH + " characters.");
        }
        return trimmed;
    }
}
