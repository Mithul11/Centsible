package com.centsible.core.goal;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.common.TimeZones;
import com.centsible.core.goal.GoalCalculator.GoalProgress;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentExecutor;
import com.centsible.core.idempotency.IdempotentOperation;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.idempotency.RequestFingerprint;
import com.centsible.core.money.Money;
import com.centsible.core.money.SupportedCurrencies;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Savings goals and their contributions. Every method is scoped to the requesting user. */
@Service
public class GoalService {

    public static final int MAX_NAME_LENGTH = 100;
    public static final int MAX_NOTE_LENGTH = 200;
    /** Caps the work of every goal list and safe-to-spend read. */
    public static final int MAX_GOALS_PER_USER = 100;

    private final SavingsGoalRepository goals;
    private final GoalContributionRepository contributions;
    private final IdempotentExecutor idempotent;
    private final Clock clock;

    public GoalService(SavingsGoalRepository goals, GoalContributionRepository contributions,
                       IdempotentExecutor idempotent, Clock clock) {
        this.goals = goals;
        this.contributions = contributions;
        this.idempotent = idempotent;
        this.clock = clock;
    }

    public record CreateGoal(String name, Money target, LocalDate targetDate) {
    }

    public record UpdateGoal(long expectedVersion, String name, Money target, LocalDate targetDate) {
    }

    /** @param date the contribution date; today (India) when null. Never in the future. */
    public record AddContribution(Money amount, LocalDate date, String note) {
    }

    /** @param archivedAt when the goal was archived; null for an active goal */
    public record GoalView(UUID id, String name, Instant createdAt, long version, GoalProgress progress,
                           Instant archivedAt) {

        /** An active (not archived) goal. */
        public GoalView(UUID id, String name, Instant createdAt, long version, GoalProgress progress) {
            this(id, name, createdAt, version, progress, null);
        }

        public boolean archived() {
            return archivedAt != null;
        }
    }

    public record ContributionView(UUID id, UUID goalId, Money amount, LocalDate date, String note, Instant createdAt) {
    }

    @Transactional
    public GoalView create(UUID userId, CreateGoal command) {
        Objects.requireNonNull(userId, "userId");
        String name = requireName(command.name());
        requireTarget(command.target(), command.targetDate());
        if (goals.countByUserId(userId) >= MAX_GOALS_PER_USER) {
            throw new DomainValidationException("A user can have at most " + MAX_GOALS_PER_USER + " savings goals.");
        }
        SavingsGoal goal = new SavingsGoal(UUID.randomUUID(), userId, name, command.target(), command.targetDate(), now());
        goals.saveAndFlush(goal);
        return view(userId, goal, today());
    }

    @Transactional
    public GoalView update(UUID userId, UUID goalId, UpdateGoal command) {
        SavingsGoal goal = require(userId, goalId);
        if (goal.getVersion() != command.expectedVersion()) {
            throw new ObjectOptimisticLockingFailureException(SavingsGoal.class, goalId);
        }
        if (goal.isArchived()) {
            throw new ConflictException("An archived goal cannot be changed.");
        }
        requireTarget(command.target(), command.targetDate());
        if (!command.target().currency().equals(goal.getCurrency())) {
            throw new DomainValidationException("Goal target must stay in " + goal.getCurrency() + ".");
        }
        goal.change(requireName(command.name()), command.target(), command.targetDate(), now());
        goals.saveAndFlush(goal);
        return view(userId, goal, today());
    }

    @Transactional(readOnly = true)
    public GoalView get(UUID userId, UUID goalId) {
        return view(userId, require(userId, goalId), today());
    }

    /**
     * Archives a goal. It keeps its contributions and stays readable by ID, but is left out of safe-to-spend and of
     * the default list, and can no longer be edited. Archiving an archived goal returns it unchanged.
     *
     * @param expectedVersion optional; when present it must match the current version
     */
    @Transactional
    public GoalView archive(UUID userId, UUID goalId, Long expectedVersion) {
        SavingsGoal goal = require(userId, goalId);
        if (expectedVersion != null && goal.getVersion() != expectedVersion) {
            throw new ObjectOptimisticLockingFailureException(SavingsGoal.class, goalId);
        }
        if (!goal.isArchived()) {
            goal.archive(now());
            goals.saveAndFlush(goal);
        }
        return view(userId, goal, today());
    }

    /** Active goals only. */
    @Transactional(readOnly = true)
    public List<GoalView> list(UUID userId) {
        return list(userId, false);
    }

    /** Active goals, plus archived ones when {@code includeArchived}. */
    @Transactional(readOnly = true)
    public List<GoalView> list(UUID userId, boolean includeArchived) {
        LocalDate today = today();
        List<SavingsGoal> found = includeArchived
                ? goals.findByUserIdOrderByTargetDateAscCreatedAtAsc(userId)
                : goals.findByUserIdAndArchivedAtIsNullOrderByTargetDateAscCreatedAtAsc(userId);
        return found.stream()
                .map(goal -> view(userId, goal, today))
                .toList();
    }

    /** Progress of every active (not archived) goal as of {@code today}; used by safe-to-spend. */
    @Transactional(readOnly = true)
    public List<GoalProgress> progressAsOf(UUID userId, LocalDate today) {
        return goals.findByUserIdAndArchivedAtIsNullOrderByTargetDateAscCreatedAtAsc(userId).stream()
                .map(goal -> progress(userId, goal, today))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ContributionView> contributions(UUID userId, UUID goalId) {
        require(userId, goalId);
        return contributions.findByUserIdAndGoalIdOrderByContributionDateAscCreatedAtAsc(userId, goalId).stream()
                .map(GoalService::toView)
                .toList();
    }

    /**
     * Records a contribution (negative for a withdrawal). Retrying with the same key and request returns the
     * original contribution and writes nothing; the database also has a unique index on the key.
     */
    public IdempotentResult<ContributionView> addContribution(UUID userId, UUID goalId, IdempotencyKey key,
                                                              AddContribution command) {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(key, "key");
        Money amount = command.amount();
        if (amount == null || amount.isZero()) {
            throw new DomainValidationException("Contribution amount must not be zero.");
        }
        LocalDate today = today();
        com.centsible.core.common.SupportedDates.require(command.date(), "Contribution date");
        if (command.date() != null && command.date().isAfter(today)) {
            throw new DomainValidationException("Contribution date must not be in the future.");
        }
        String note = command.note() == null || command.note().isBlank() ? null : command.note().strip();
        if (note != null && note.length() > MAX_NOTE_LENGTH) {
            throw new DomainValidationException("Note must be at most " + MAX_NOTE_LENGTH + " characters.");
        }
        String fingerprint = RequestFingerprint.of(goalId, amount.toPlainString(),
                amount.currency().getCurrencyCode(), command.date(), note);
        return idempotent.execute(userId, key, IdempotentOperation.ADD_GOAL_CONTRIBUTION, fingerprint, id -> {
            SavingsGoal goal = require(userId, goalId);
            if (!goal.getCurrency().equals(amount.currency())) {
                throw new DomainValidationException("Contribution must be in the goal's currency.");
            }
            LocalDate date = command.date() == null ? today : command.date();
            contributions.saveAndFlush(new GoalContribution(id, userId, goalId, amount, date, note, key.value(), now()));
        }, (owner, id) -> contributions.findByIdAndUserId(id, owner).map(GoalService::toView)
                .orElseThrow(() -> new NotFoundException("Contribution")));
    }

    private GoalView view(UUID userId, SavingsGoal goal, LocalDate today) {
        return new GoalView(goal.getId(), goal.getName(), goal.getCreatedAt(), goal.getVersion(),
                progress(userId, goal, today), goal.getArchivedAt());
    }

    private GoalProgress progress(UUID userId, SavingsGoal goal, LocalDate today) {
        LocalDate monthStart = today.withDayOfMonth(1);
        Money before = Money.zero(goal.getCurrency());
        Money thisMonth = Money.zero(goal.getCurrency());
        for (GoalContribution contribution
                : contributions.findByUserIdAndGoalIdOrderByContributionDateAscCreatedAtAsc(userId, goal.getId())) {
            LocalDate date = contribution.getContributionDate();
            if (date.isBefore(monthStart)) {
                before = before.plus(contribution.getAmount());
            } else if (!date.isAfter(today)) {
                thisMonth = thisMonth.plus(contribution.getAmount());
            }
        }
        return GoalCalculator.compute(goal.getTarget(), goal.getTargetDate(), before, thisMonth, today);
    }

    private SavingsGoal require(UUID userId, UUID goalId) {
        Objects.requireNonNull(userId, "userId");
        return goals.findByIdAndUserId(goalId, userId).orElseThrow(() -> new NotFoundException("Savings goal"));
    }

    private static ContributionView toView(GoalContribution contribution) {
        return new ContributionView(contribution.getId(), contribution.getGoalId(), contribution.getAmount(),
                contribution.getContributionDate(), contribution.getNote(), contribution.getCreatedAt());
    }

    private static String requireName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw new DomainValidationException("Goal name must be 1 to " + MAX_NAME_LENGTH + " characters.");
        }
        return trimmed;
    }

    private static void requireTarget(Money target, LocalDate targetDate) {
        if (target == null || !target.isPositive()) {
            throw new DomainValidationException("Goal target must be positive.");
        }
        if (!SupportedCurrencies.isSupported(target.currency())) {
            throw new DomainValidationException("Unsupported currency: " + target.currency().getCurrencyCode() + ".");
        }
        if (targetDate == null) {
            throw new DomainValidationException("Target date is required.");
        }
        com.centsible.core.common.SupportedDates.require(targetDate, "Target date");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private LocalDate today() {
        return TimeZones.todayInIndia(clock);
    }
}
