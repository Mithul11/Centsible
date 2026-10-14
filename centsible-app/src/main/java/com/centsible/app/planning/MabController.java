package com.centsible.app.planning;

import com.centsible.app.planning.PlanningDtos.MabRequirementRequest;
import com.centsible.app.planning.PlanningDtos.MabRequirementResponse;
import com.centsible.app.planning.PlanningDtos.MabResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.mab.MabService;
import com.centsible.core.money.Money;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Minimum average balance per bank account, computed from daily closing balances in the ledger. */
@RestController
@RequestMapping("/api/accounts/{accountId}")
public class MabController {

    private final MabService mab;

    public MabController(MabService mab) {
        this.mab = mab;
    }

    @PutMapping("/mab-requirement")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public MabRequirementResponse setRequirement(@PathVariable UUID accountId,
                                                 @Valid @RequestBody MabRequirementRequest request,
                                                 Authentication authentication) {
        // INR unless the account says otherwise; the service rejects a currency mismatch.
        Money required = PlanningDtos.inr(request.requiredMab());
        return MabRequirementResponse.from(mab.setRequirement(CurrentUser.id(authentication), accountId, required));
    }

    /** The account's requirement; 404 when none is set or the account is not the caller's. */
    @GetMapping("/mab-requirement")
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public MabRequirementResponse getRequirement(@PathVariable UUID accountId, Authentication authentication) {
        return MabRequirementResponse.from(mab.getRequirement(CurrentUser.id(authentication), accountId));
    }

    /**
     * Removes the requirement (configuration, not ledger data). 204 whether or not one was set; 404 when the account
     * is not the caller's.
     */
    @DeleteMapping("/mab-requirement")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<Void> removeRequirement(@PathVariable UUID accountId, Authentication authentication) {
        mab.removeRequirement(CurrentUser.id(authentication), accountId);
        return ResponseEntity.noContent().build();
    }

    /** {@code month} is {@code yyyy-MM}; defaults to the current month in India. */
    @GetMapping("/mab")
    @PreAuthorize("hasAuthority('SCOPE_loan:read')")
    public MabResponse status(@PathVariable UUID accountId, @RequestParam(required = false) String month,
                              Authentication authentication) {
        return MabResponse.from(mab.status(CurrentUser.id(authentication), accountId, PlanningDtos.month(month, null)));
    }
}
