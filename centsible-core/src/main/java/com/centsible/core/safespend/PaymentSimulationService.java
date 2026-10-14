package com.centsible.core.safespend;

import com.centsible.core.common.TimeZones;
import com.centsible.core.ledger.LedgerReader;
import com.centsible.core.mab.MabCalculator;
import com.centsible.core.mab.MabService;
import com.centsible.core.mab.MabService.MabView;
import com.centsible.core.money.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Simulates a hypothetical payment made today: its effect on safe-to-spend ({@link Affordability}) and, when it is
 * paid from an account with an MAB requirement, on that account's MAB:
 *
 * <pre>
 *   balanceAfter       = currentBalance - payment
 *   staysAboveRequired = requiredDailyBalance is null or balanceAfter >= requiredDailyBalance
 * </pre>
 *
 * Read-only: nothing is paid, recorded or reserved. Scoped to the requesting user.
 */
@Service
public class PaymentSimulationService {

    private final SafeToSpendService safeToSpend;
    private final MabService mab;
    private final LedgerReader ledger;
    private final Clock clock;

    public PaymentSimulationService(SafeToSpendService safeToSpend, MabService mab, LedgerReader ledger, Clock clock) {
        this.safeToSpend = safeToSpend;
        this.mab = mab;
        this.ledger = ledger;
        this.clock = clock;
    }

    /** @param requiredDailyBalance null when the month is over (cannot happen for today's month) */
    public record MabImpact(UUID accountId, Money balanceBefore, Money balanceAfter, Money requiredDailyBalance,
                            MabCalculator.Status statusBefore, boolean staysAboveRequired) {
    }

    /** @param mab null when no account was given or the account has no MAB requirement */
    public record PaymentSimulation(Affordability affordability, MabImpact mab) {
    }

    /** Affordability against this month's safe-to-spend only. */
    @Transactional(readOnly = true)
    public Affordability affordability(UUID userId, Money payment) {
        Objects.requireNonNull(userId, "userId");
        return Affordability.of(safeToSpend.today(userId).result(), payment);
    }

    /**
     * @param accountId optional: the user's account the payment would come from
     * @throws com.centsible.core.common.NotFoundException when the account is not the user's
     */
    @Transactional(readOnly = true)
    public PaymentSimulation simulate(UUID userId, Money payment, UUID accountId) {
        Objects.requireNonNull(userId, "userId");
        if (accountId != null) {
            ledger.requireAccount(userId, accountId);
        }
        Affordability affordability = affordability(userId, payment);
        MabImpact impact = null;
        if (accountId != null) {
            LocalDate today = TimeZones.todayInIndia(clock);
            for (MabView view : mab.currentStatuses(userId, today)) {
                if (view.accountId().equals(accountId)
                        && view.result().currentBalance().currency().equals(payment.currency())) {
                    impact = impact(view, payment);
                }
            }
        }
        return new PaymentSimulation(affordability, impact);
    }

    static MabImpact impact(MabView view, Money payment) {
        MabCalculator.MabResult result = view.result();
        Money before = result.currentBalance();
        Money after = before.minus(payment);
        Money required = result.requiredDailyBalance();
        boolean stays = required == null || after.isGreaterThanOrEqualTo(required);
        return new MabImpact(view.accountId(), before, after, required, result.status(), stays);
    }
}
