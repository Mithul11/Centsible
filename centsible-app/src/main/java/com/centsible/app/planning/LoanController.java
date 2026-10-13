package com.centsible.app.planning;

import com.centsible.app.ledger.IdempotentResponses;
import com.centsible.app.planning.PlanningDtos.CreateLoanRequest;
import com.centsible.app.planning.PlanningDtos.InstalmentResponse;
import com.centsible.app.planning.PlanningDtos.LoanResponse;
import com.centsible.app.planning.PlanningDtos.LoanStatusResponse;
import com.centsible.app.planning.PlanningDtos.PrepaymentRequest;
import com.centsible.app.planning.PlanningDtos.PrepaymentResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.loan.LoanService;
import com.centsible.core.loan.LoanService.CreateLoan;
import com.centsible.core.loan.LoanService.LoanView;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Loans with stored reducing-balance schedules, EMI debit matching and prepayment simulation (facts only). */
@RestController
@RequestMapping("/api/loans")
public class LoanController {

    private final LoanService loans;

    public LoanController(LoanService loans) {
        this.loans = loans;
    }

    /** Stores the loan and its full schedule; needs an Idempotency-Key. */
    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<LoanResponse> create(@RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
                                               @Valid @RequestBody CreateLoanRequest request,
                                               Authentication authentication) {
        IdempotentResult<LoanView> result = loans.create(CurrentUser.id(authentication),
                IdempotencyKey.of(idempotencyKey),
                new CreateLoan(request.name(), PlanningDtos.money(request.principal(), request.currency()),
                        new BigDecimal(request.annualRatePercent()), request.tenureMonths(), request.firstDueDate(),
                        request.accountId()));
        return IdempotentResponses.created(result, LoanResponse::from, ServletUriComponentsBuilder
                .fromCurrentRequest().path("/{id}").buildAndExpand(result.value().id()).toUri());
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public List<LoanResponse> list(Authentication authentication) {
        return loans.list(CurrentUser.id(authentication)).stream().map(LoanResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public LoanResponse get(@PathVariable UUID id, Authentication authentication) {
        return LoanResponse.from(loans.get(CurrentUser.id(authentication), id));
    }

    @GetMapping("/{id}/schedule")
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public List<InstalmentResponse> schedule(@PathVariable UUID id, Authentication authentication) {
        return loans.scheduleOf(CurrentUser.id(authentication), id).stream().map(InstalmentResponse::from).toList();
    }

    /** Each instalment as PAID / UPCOMING / DUE / MISSED as of today, with missed-EMI warnings. */
    @GetMapping("/{id}/status")
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public LoanStatusResponse status(@PathVariable UUID id, Authentication authentication) {
        return LoanStatusResponse.from(loans.status(CurrentUser.id(authentication), id));
    }

    /** A what-if calculation: nothing is stored. */
    @PostMapping("/{id}/prepayment-simulations")
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public PrepaymentResponse simulatePrepayment(@PathVariable UUID id, @Valid @RequestBody PrepaymentRequest request,
                                                 Authentication authentication) {
        UUID userId = CurrentUser.id(authentication);
        String currency = loans.get(userId, id).principal().currency().getCurrencyCode();
        return PrepaymentResponse.from(loans.simulatePrepayment(userId, id,
                PlanningDtos.money(request.amount(), currency), request.afterInstalment()));
    }
}
