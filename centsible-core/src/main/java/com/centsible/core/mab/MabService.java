package com.centsible.core.mab;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.ledger.LedgerReader.AccountActivity;
import com.centsible.core.mab.MabCalculator.MabResult;
import com.centsible.core.money.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** MAB requirements per account and the month's MAB status, derived from ledger entries. */
@Service
public class MabService {

    private final AccountMabRequirementRepository requirements;
    private final LedgerReader ledger;
    private final Clock clock;

    public MabService(AccountMabRequirementRepository requirements, LedgerReader ledger, Clock clock) {
        this.requirements = requirements;
        this.ledger = ledger;
        this.clock = clock;
    }

    public record RequirementView(UUID accountId, Money requiredMab, long version) {
    }

    public record MabView(UUID accountId, String accountName, MabResult result) {
    }

    /** Creates or replaces the account's requirement. Only bank accounts carry an MAB. */
    @Transactional
    public RequirementView setRequirement(UUID userId, UUID accountId, Money requiredMab) {
        AccountView account = ledger.requireAccount(userId, accountId);
        if (account.type() != AccountType.BANK) {
            throw new DomainValidationException("Only bank accounts have a minimum average balance.");
        }
        if (requiredMab == null || requiredMab.isNegative()) {
            throw new DomainValidationException("Required MAB must be zero or positive.");
        }
        if (!requiredMab.currency().equals(account.currency())) {
            throw new DomainValidationException("Required MAB must be in the account's currency.");
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        AccountMabRequirement requirement = requirements.findByAccountIdAndUserId(accountId, userId)
                .map(existing -> {
                    existing.change(requiredMab, now);
                    return existing;
                })
                .orElseGet(() -> new AccountMabRequirement(accountId, userId, requiredMab, now));
        requirement = requirements.saveAndFlush(requirement);
        return new RequirementView(accountId, requirement.getRequiredMab(), requirement.getVersion());
    }

    /** The account's requirement. Another user's account, or no requirement set, is not found. */
    @Transactional(readOnly = true)
    public RequirementView getRequirement(UUID userId, UUID accountId) {
        ledger.requireAccount(userId, accountId);
        AccountMabRequirement requirement = requirements.findByAccountIdAndUserId(accountId, userId)
                .orElseThrow(() -> new NotFoundException("MAB requirement"));
        return new RequirementView(accountId, requirement.getRequiredMab(), requirement.getVersion());
    }

    /**
     * Removes the account's requirement. It is configuration, not ledger data, so the row is deleted; the account's
     * balances and entries are untouched. Removing a requirement that is not set does nothing. Another user's
     * account is not found.
     *
     * @return whether a requirement was removed
     */
    @Transactional
    public boolean removeRequirement(UUID userId, UUID accountId) {
        ledger.requireAccount(userId, accountId);
        return requirements.findByAccountIdAndUserId(accountId, userId)
                .map(requirement -> {
                    requirements.delete(requirement);
                    requirements.flush();
                    return true;
                })
                .orElse(false);
    }

    /** The MAB status of {@code month} as of today (India); {@code month} defaults to the current month. */
    @Transactional(readOnly = true)
    public MabView status(UUID userId, UUID accountId, YearMonth month) {
        AccountView account = ledger.requireAccount(userId, accountId);
        AccountMabRequirement requirement = requirements.findByAccountIdAndUserId(accountId, userId)
                .orElseThrow(() -> new NotFoundException("MAB requirement"));
        LocalDate today = TimeZones.todayInIndia(clock);
        return new MabView(accountId, account.name(), compute(userId, requirement, month == null
                ? YearMonth.from(today) : month, today));
    }

    /** Current-month status of every account with a requirement, as of {@code today}; used by safe-to-spend. */
    @Transactional(readOnly = true)
    public List<MabView> currentStatuses(UUID userId, LocalDate today) {
        Objects.requireNonNull(today, "today");
        return requirements.findByUserId(userId).stream()
                .map(requirement -> {
                    AccountView account = ledger.requireAccount(userId, requirement.getAccountId());
                    return new MabView(account.id(), account.name(),
                            compute(userId, requirement, YearMonth.from(today), today));
                })
                .toList();
    }

    private MabResult compute(UUID userId, AccountMabRequirement requirement, YearMonth month, LocalDate today) {
        if (today.isBefore(month.atDay(1))) {
            throw new DomainValidationException("MAB cannot be computed for a month that has not started.");
        }
        LocalDate lastDay = today.isAfter(month.atEndOfMonth()) ? month.atEndOfMonth() : today;
        AccountActivity activity = ledger.accountActivity(userId, requirement.getAccountId(), month.atDay(1), lastDay);
        return MabCalculator.compute(month, today, activity.openingBalance(), activity.netChangeByDay(),
                requirement.getRequiredMab());
    }
}
