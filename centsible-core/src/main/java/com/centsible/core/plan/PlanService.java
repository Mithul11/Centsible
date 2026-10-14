package com.centsible.core.plan;

import com.centsible.core.common.ConflictException;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.common.NotFoundException;
import com.centsible.core.ledger.TransactionLabels;
import com.centsible.core.money.Money;
import com.centsible.core.money.SupportedCurrencies;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Planned events and monthly plans. Plans are always created as drafts; {@link #approve} is the only way to approve
 * one and is meant to be called from an explicit user action. Every method is scoped to the requesting user.
 */
@Service
public class PlanService {

    public static final int MAX_TITLE_LENGTH = 100;
    public static final int MAX_NOTE_LENGTH = 200;
    public static final int MAX_PLAN_NOTE_LENGTH = 500;
    public static final int MAX_PLAN_LINES = 100;
    public static final int MAX_RANGE_DAYS = 3660;

    private final PlannedEventRepository events;
    private final MonthlyPlanRepository plans;
    private final Clock clock;

    public PlanService(PlannedEventRepository events, MonthlyPlanRepository plans, Clock clock) {
        this.events = events;
        this.plans = plans;
        this.clock = clock;
    }

    public record EventDetails(String title, PlannedEvent.Kind kind, Money amount, LocalDate date, String category,
                               String note) {
    }

    public record EventView(UUID id, String title, PlannedEvent.Kind kind, Money amount, LocalDate date,
                            String category, String note, PlannedEvent.Status status, Instant createdAt,
                            Instant updatedAt, long version) {
    }

    public record PlanView(UUID id, YearMonth month, MonthlyPlan.Status status, String note, Currency currency,
                           List<PlanLine> lines, PlanLine.Totals totals, Instant createdAt, Instant updatedAt,
                           Instant approvedAt, long version) {
    }

    // ------------------------------------------------------------------ planned events

    @Transactional
    public EventView createEvent(UUID userId, EventDetails details) {
        Objects.requireNonNull(userId, "userId");
        PlannedEvent event = new PlannedEvent(UUID.randomUUID(), userId, now());
        apply(event, details, null);
        return toView(events.saveAndFlush(event));
    }

    @Transactional
    public EventView updateEvent(UUID userId, UUID eventId, long expectedVersion, EventDetails details) {
        PlannedEvent event = requireEvent(userId, eventId, expectedVersion);
        if (event.getStatus() == PlannedEvent.Status.CANCELLED) {
            throw new ConflictException("A cancelled planned event cannot be changed.");
        }
        apply(event, details, event.getCurrency());
        return toView(events.saveAndFlush(event));
    }

    @Transactional
    public EventView cancelEvent(UUID userId, UUID eventId, long expectedVersion) {
        PlannedEvent event = requireEvent(userId, eventId, expectedVersion);
        if (event.getStatus() != PlannedEvent.Status.CANCELLED) {
            event.cancel(now());
            events.saveAndFlush(event);
        }
        return toView(event);
    }

    @Transactional(readOnly = true)
    public EventView getEvent(UUID userId, UUID eventId) {
        return toView(events.findByIdAndUserId(eventId, userId)
                .orElseThrow(() -> new NotFoundException("Planned event")));
    }

    @Transactional(readOnly = true)
    public List<EventView> listEvents(UUID userId, LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to)) {
            throw new DomainValidationException("from and to are required and from must not be after to.");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw new DomainValidationException("The date range must be at most " + MAX_RANGE_DAYS + " days.");
        }
        return events.findByUserIdAndPlannedDateBetweenOrderByPlannedDateAscCreatedAtAsc(userId, from, to).stream()
                .map(PlanService::toView)
                .toList();
    }

    // ------------------------------------------------------------------ monthly plans

    @Transactional
    public PlanView createDraft(UUID userId, YearMonth month, String note, List<PlanLine> lines) {
        Objects.requireNonNull(userId, "userId");
        if (month == null) {
            throw new DomainValidationException("Month is required.");
        }
        MonthlyPlan plan = new MonthlyPlan(UUID.randomUUID(), userId, month, Money.INR, now());
        plan.replace(planNote(note), requireLines(lines, plan.getCurrency()), now());
        return toView(plans.saveAndFlush(plan));
    }

    @Transactional
    public PlanView updateDraft(UUID userId, UUID planId, long expectedVersion, String note, List<PlanLine> lines) {
        MonthlyPlan plan = requirePlan(userId, planId, expectedVersion);
        if (plan.getStatus() == MonthlyPlan.Status.APPROVED) {
            throw new ConflictException("An approved plan cannot be changed.");
        }
        if (plan.getStatus() == MonthlyPlan.Status.DISCARDED) {
            throw new ConflictException("A discarded plan cannot be changed.");
        }
        plan.replace(planNote(note), requireLines(lines, plan.getCurrency()), now());
        return toView(plans.saveAndFlush(plan));
    }

    /** The explicit user approval. At most one approved plan per month. */
    @Transactional
    public PlanView approve(UUID userId, UUID planId, long expectedVersion) {
        MonthlyPlan plan = requirePlan(userId, planId, expectedVersion);
        if (plan.getStatus() == MonthlyPlan.Status.APPROVED) {
            throw new ConflictException("The plan is already approved.");
        }
        if (plan.getStatus() == MonthlyPlan.Status.DISCARDED) {
            throw new ConflictException("A discarded plan cannot be approved.");
        }
        if (plans.existsByUserIdAndMonthStartAndStatus(userId, plan.getMonth().atDay(1), MonthlyPlan.Status.APPROVED)) {
            throw new ConflictException("Another plan for this month is already approved.");
        }
        plan.approve(now());
        return toView(plans.saveAndFlush(plan));
    }

    /**
     * Discards a draft. The plan is kept with status {@code DISCARDED} (plans are never deleted) and can no longer be
     * edited or approved. Discarding an already discarded plan returns it unchanged; an approved plan cannot be
     * discarded (409).
     *
     * @param expectedVersion optional; when present it must match the current version
     */
    @Transactional
    public PlanView discard(UUID userId, UUID planId, Long expectedVersion) {
        Objects.requireNonNull(userId, "userId");
        MonthlyPlan plan = plans.findByIdAndUserId(planId, userId).orElseThrow(() -> new NotFoundException("Plan"));
        if (expectedVersion != null && plan.getVersion() != expectedVersion) {
            throw new ObjectOptimisticLockingFailureException(MonthlyPlan.class, planId);
        }
        switch (plan.getStatus()) {
            case APPROVED -> throw new ConflictException("An approved plan cannot be discarded.");
            case DISCARDED -> {
                return toView(plan);
            }
            case DRAFT -> plan.discard(now());
        }
        return toView(plans.saveAndFlush(plan));
    }

    @Transactional(readOnly = true)
    public PlanView getPlan(UUID userId, UUID planId) {
        return toView(plans.findByIdAndUserId(planId, userId).orElseThrow(() -> new NotFoundException("Plan")));
    }

    /** Drafts and approved plans; discarded plans are left out. */
    @Transactional(readOnly = true)
    public List<PlanView> listPlans(UUID userId, YearMonth month) {
        return listPlans(userId, month, false);
    }

    /** As {@link #listPlans(UUID, YearMonth)}, including discarded plans when {@code includeDiscarded}. */
    @Transactional(readOnly = true)
    public List<PlanView> listPlans(UUID userId, YearMonth month, boolean includeDiscarded) {
        List<MonthlyPlan> found = month == null
                ? plans.findByUserIdOrderByMonthStartDescCreatedAtAsc(userId)
                : plans.findByUserIdAndMonthStartOrderByCreatedAtAsc(userId, month.atDay(1));
        return found.stream()
                .filter(plan -> includeDiscarded || plan.getStatus() != MonthlyPlan.Status.DISCARDED)
                .map(PlanService::toView)
                .toList();
    }

    // ------------------------------------------------------------------ helpers

    private void apply(PlannedEvent event, EventDetails details, Currency requiredCurrency) {
        String title = details.title() == null ? "" : details.title().strip();
        if (title.isEmpty() || title.length() > MAX_TITLE_LENGTH) {
            throw new DomainValidationException("Title must be 1 to " + MAX_TITLE_LENGTH + " characters.");
        }
        if (details.kind() == null) {
            throw new DomainValidationException("Kind must be EXPENSE or INCOME.");
        }
        Money amount = details.amount();
        if (amount == null || !amount.isPositive()) {
            throw new DomainValidationException("Amount must be positive.");
        }
        if (!SupportedCurrencies.isSupported(amount.currency())) {
            throw new DomainValidationException("Unsupported currency: " + amount.currency().getCurrencyCode() + ".");
        }
        if (requiredCurrency != null && !requiredCurrency.equals(amount.currency())) {
            throw new DomainValidationException("Amount must stay in " + requiredCurrency.getCurrencyCode() + ".");
        }
        if (details.date() == null) {
            throw new DomainValidationException("Date is required.");
        }
        com.centsible.core.common.SupportedDates.require(details.date(), "Date");
        String note = details.note() == null || details.note().isBlank() ? null : details.note().strip();
        if (note != null && note.length() > MAX_NOTE_LENGTH) {
            throw new DomainValidationException("Note must be at most " + MAX_NOTE_LENGTH + " characters.");
        }
        event.apply(title, details.kind(), amount, details.date(), TransactionLabels.category(details.category()),
                note, now());
    }

    private static List<PlanLine> requireLines(List<PlanLine> lines, Currency currency) {
        List<PlanLine> input = lines == null ? List.of() : lines;
        if (input.size() > MAX_PLAN_LINES) {
            throw new DomainValidationException("A plan has at most " + MAX_PLAN_LINES + " lines.");
        }
        List<PlanLine> normalized = new ArrayList<>(input.size());
        for (PlanLine line : input) {
            if (line == null || line.kind() == null) {
                throw new DomainValidationException("Each plan line needs a kind: INCOME, EXPENSE or SAVING.");
            }
            String category = TransactionLabels.category(line.category());
            if (category == null) {
                throw new DomainValidationException("Each plan line needs a category.");
            }
            if (line.amount() == null || !line.amount().isPositive()) {
                throw new DomainValidationException("Plan amounts must be positive.");
            }
            if (!line.amount().currency().equals(currency)) {
                throw new DomainValidationException("Plan amounts must be in " + currency.getCurrencyCode() + ".");
            }
            normalized.add(new PlanLine(line.kind(), category, line.amount()));
        }
        return normalized;
    }

    private static String planNote(String note) {
        String trimmed = note == null || note.isBlank() ? null : note.strip();
        if (trimmed != null && trimmed.length() > MAX_PLAN_NOTE_LENGTH) {
            throw new DomainValidationException("Note must be at most " + MAX_PLAN_NOTE_LENGTH + " characters.");
        }
        return trimmed;
    }

    private PlannedEvent requireEvent(UUID userId, UUID eventId, long expectedVersion) {
        Objects.requireNonNull(userId, "userId");
        PlannedEvent event = events.findByIdAndUserId(eventId, userId)
                .orElseThrow(() -> new NotFoundException("Planned event"));
        if (event.getVersion() != expectedVersion) {
            throw new ObjectOptimisticLockingFailureException(PlannedEvent.class, eventId);
        }
        return event;
    }

    private MonthlyPlan requirePlan(UUID userId, UUID planId, long expectedVersion) {
        Objects.requireNonNull(userId, "userId");
        MonthlyPlan plan = plans.findByIdAndUserId(planId, userId).orElseThrow(() -> new NotFoundException("Plan"));
        if (plan.getVersion() != expectedVersion) {
            throw new ObjectOptimisticLockingFailureException(MonthlyPlan.class, planId);
        }
        return plan;
    }

    private static EventView toView(PlannedEvent event) {
        return new EventView(event.getId(), event.getTitle(), event.getKind(), event.getAmount(),
                event.getPlannedDate(), event.getCategory(), event.getNote(), event.getStatus(), event.getCreatedAt(),
                event.getUpdatedAt(), event.getVersion());
    }

    private static PlanView toView(MonthlyPlan plan) {
        List<PlanLine> lines = plan.getLines();
        return new PlanView(plan.getId(), plan.getMonth(), plan.getStatus(), plan.getNote(), plan.getCurrency(), lines,
                PlanLine.Totals.of(lines, plan.getCurrency()), plan.getCreatedAt(), plan.getUpdatedAt(),
                plan.getApprovedAt(), plan.getVersion());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
