package com.centsible.app.planning;

import com.centsible.app.planning.PlanningDtos.RecurringExpenseResponse;
import com.centsible.app.planning.PlanningDtos.SafeToSpendResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.recurring.RecurringService;
import com.centsible.core.safespend.SafeToSpendService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read-only computed views over the ledger: recurring expenses and safe-to-spend. */
@RestController
@RequestMapping("/api")
public class InsightsController {

    private final RecurringService recurring;
    private final SafeToSpendService safeToSpend;

    public InsightsController(RecurringService recurring, SafeToSpendService safeToSpend) {
        this.recurring = recurring;
        this.safeToSpend = safeToSpend;
    }

    /** {@code lookbackDays}: 60 to 730, default 180. */
    @GetMapping("/recurring-expenses")
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public List<RecurringExpenseResponse> recurringExpenses(@RequestParam(required = false) Integer lookbackDays,
                                                            Authentication authentication) {
        return recurring.detect(CurrentUser.id(authentication), lookbackDays).stream()
                .map(RecurringExpenseResponse::from)
                .toList();
    }

    /** Safe to spend per day for the rest of this month (India time). A negative value is flagged, not hidden. */
    @GetMapping("/safe-to-spend")
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public SafeToSpendResponse safeToSpend(Authentication authentication) {
        return SafeToSpendResponse.from(safeToSpend.today(CurrentUser.id(authentication)));
    }
}
