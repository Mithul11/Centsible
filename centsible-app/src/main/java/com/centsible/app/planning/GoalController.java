package com.centsible.app.planning;

import com.centsible.app.ledger.IdempotentResponses;
import com.centsible.app.planning.PlanningDtos.ContributionRequest;
import com.centsible.app.planning.PlanningDtos.ContributionResponse;
import com.centsible.app.planning.PlanningDtos.CreateGoalRequest;
import com.centsible.app.planning.PlanningDtos.GoalResponse;
import com.centsible.app.planning.PlanningDtos.OptionalVersionRequest;
import com.centsible.app.planning.PlanningDtos.UpdateGoalRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.goal.GoalService;
import com.centsible.core.goal.GoalService.AddContribution;
import com.centsible.core.goal.GoalService.ContributionView;
import com.centsible.core.goal.GoalService.CreateGoal;
import com.centsible.core.goal.GoalService.GoalView;
import com.centsible.core.goal.GoalService.UpdateGoal;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.money.Money;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.UUID;

/** Savings goals. Saved amounts are the sum of append-only contributions. */
@RestController
@RequestMapping("/api/goals")
public class GoalController {

    private final GoalService goals;

    public GoalController(GoalService goals) {
        this.goals = goals;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public ResponseEntity<GoalResponse> create(@Valid @RequestBody CreateGoalRequest request,
                                               Authentication authentication) {
        GoalView view = goals.create(CurrentUser.id(authentication), new CreateGoal(request.name(),
                PlanningDtos.money(request.targetAmount(), request.currency()), request.targetDate()));
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(view.id()).toUri()).body(GoalResponse.from(view));
    }

    /** Active goals; archived goals too when {@code includeArchived=true}. */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_budget:read')")
    public List<GoalResponse> list(@RequestParam(defaultValue = "false") boolean includeArchived,
                                   Authentication authentication) {
        return goals.list(CurrentUser.id(authentication), includeArchived).stream().map(GoalResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_budget:read')")
    public GoalResponse get(@PathVariable UUID id, Authentication authentication) {
        return GoalResponse.from(goals.get(CurrentUser.id(authentication), id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public GoalResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateGoalRequest request,
                               Authentication authentication) {
        GoalView current = goals.get(CurrentUser.id(authentication), id);
        Money target = PlanningDtos.money(request.targetAmount(),
                current.progress().target().currency().getCurrencyCode());
        return GoalResponse.from(goals.update(CurrentUser.id(authentication), id,
                new UpdateGoal(request.expectedVersion(), request.name(), target, request.targetDate())));
    }

    /**
     * Archives the goal: it keeps its contributions but is left out of safe-to-spend and the default list, and can no
     * longer be edited. Archiving again returns it unchanged. The body is optional ({@code expectedVersion}).
     */
    @PostMapping("/{id}/archive")
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public GoalResponse archive(@PathVariable UUID id,
                                @Valid @RequestBody(required = false) OptionalVersionRequest request,
                                Authentication authentication) {
        return GoalResponse.from(goals.archive(CurrentUser.id(authentication), id, OptionalVersionRequest.of(request)));
    }

    /** Moves money towards (or, negative, away from) the goal; needs an Idempotency-Key. */
    @PostMapping("/{id}/contributions")
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public ResponseEntity<ContributionResponse> contribute(
            @PathVariable UUID id,
            @RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody ContributionRequest request,
            Authentication authentication) {
        java.util.UUID userId = CurrentUser.id(authentication);
        String currency = goals.get(userId, id).progress().target().currency().getCurrencyCode();
        IdempotentResult<ContributionView> result = goals.addContribution(userId, id,
                IdempotencyKey.of(idempotencyKey),
                new AddContribution(PlanningDtos.money(request.amount(), currency), request.date(), request.note()));
        return IdempotentResponses.created(result, ContributionResponse::from, ServletUriComponentsBuilder
                .fromCurrentRequest().path("/{cid}").buildAndExpand(result.value().id()).toUri());
    }

    @GetMapping("/{id}/contributions")
    @PreAuthorize("hasAuthority('SCOPE_budget:read')")
    public List<ContributionResponse> contributions(@PathVariable UUID id, Authentication authentication) {
        return goals.contributions(CurrentUser.id(authentication), id).stream()
                .map(ContributionResponse::from)
                .toList();
    }
}
