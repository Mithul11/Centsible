package com.centsible.app.importing;

import com.centsible.app.importing.ImportDtos.CategoryCorrectionRequest;
import com.centsible.app.importing.ImportDtos.CorrectionResponse;
import com.centsible.app.importing.ImportDtos.CreateRuleRequest;
import com.centsible.app.importing.ImportDtos.RuleResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.categorization.CategoryCorrectionService;
import com.centsible.core.categorization.CategoryRuleService;
import com.centsible.core.categorization.CategoryRuleService.CreateRule;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The current user's categorization rules, and category corrections that teach new rules. */
@RestController
public class CategorizationController {

    private final CategoryRuleService rules;
    private final CategoryCorrectionService corrections;

    public CategorizationController(CategoryRuleService rules, CategoryCorrectionService corrections) {
        this.rules = rules;
        this.corrections = corrections;
    }

    @GetMapping("/api/categorization/rules")
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public List<RuleResponse> list(Authentication authentication) {
        return rules.list(CurrentUser.id(authentication)).stream().map(RuleResponse::from).toList();
    }

    @PostMapping("/api/categorization/rules")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<RuleResponse> create(@Valid @RequestBody CreateRuleRequest request,
                                               Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(RuleResponse.from(rules.create(
                CurrentUser.id(authentication),
                new CreateRule(request.matchType(), request.pattern(), request.category(), request.priority()))));
    }

    @DeleteMapping("/api/categorization/rules/{id}")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<Void> delete(@PathVariable UUID id, Authentication authentication) {
        rules.delete(CurrentUser.id(authentication), id);
        return ResponseEntity.noContent().build();
    }

    /** Sets the transaction's category and, unless {@code createRule} is false, creates a rule for its merchant. */
    @PostMapping("/api/transactions/{id}/category")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public CorrectionResponse correct(@PathVariable UUID id, @Valid @RequestBody CategoryCorrectionRequest request,
                                      Authentication authentication) {
        boolean createRule = request.createRule() == null || request.createRule();
        return CorrectionResponse.from(corrections.correct(CurrentUser.id(authentication), id, request.version(),
                request.category(), createRule));
    }
}
