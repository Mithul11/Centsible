package com.centsible.app.planning;

import com.centsible.app.planning.PlanningDtos.BudgetResponse;
import com.centsible.app.planning.PlanningDtos.CreateBudgetRequest;
import com.centsible.app.planning.PlanningDtos.UpdateBudgetRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.budget.BudgetService;
import com.centsible.core.budget.BudgetService.BudgetView;
import com.centsible.core.budget.BudgetService.CreateBudget;
import com.centsible.core.budget.BudgetService.UpdateBudget;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.List;
import java.util.UUID;

/** Monthly category budgets with progress and 80% / 100% alerts. Budgets are INR. */
@RestController
@RequestMapping("/api/budgets")
public class BudgetController {

    private final BudgetService budgets;

    public BudgetController(BudgetService budgets) {
        this.budgets = budgets;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public ResponseEntity<BudgetResponse> create(@Valid @RequestBody CreateBudgetRequest request,
                                                 Authentication authentication) {
        BudgetView view = budgets.create(CurrentUser.id(authentication), new CreateBudget(request.category(),
                PlanningDtos.month(request.month(), null), PlanningDtos.inr(request.amount()), request.fixedCost()));
        return ResponseEntity.created(ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(view.id()).toUri()).body(BudgetResponse.from(view));
    }

    /** {@code month} is {@code yyyy-MM}; defaults to the current month in India. */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_budget:read')")
    public List<BudgetResponse> list(@RequestParam(required = false) String month, Authentication authentication) {
        return budgets.list(CurrentUser.id(authentication), PlanningDtos.month(month, null)).stream()
                .map(BudgetResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_budget:read')")
    public BudgetResponse get(@PathVariable UUID id, Authentication authentication) {
        return BudgetResponse.from(budgets.get(CurrentUser.id(authentication), id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public BudgetResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateBudgetRequest request,
                                 Authentication authentication) {
        return BudgetResponse.from(budgets.update(CurrentUser.id(authentication), id,
                new UpdateBudget(request.expectedVersion(), PlanningDtos.inr(request.amount()), request.fixedCost())));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_budget:write')")
    public ResponseEntity<Void> delete(@PathVariable UUID id, Authentication authentication) {
        budgets.delete(CurrentUser.id(authentication), id);
        return ResponseEntity.noContent().build();
    }
}
