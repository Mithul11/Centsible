package com.centsible.app.ledger;

import com.centsible.app.ledger.LedgerDtos.AccountResponse;
import com.centsible.app.ledger.LedgerDtos.CreateAccountRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.ledger.LedgerCommands.CreateAccount;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

/** The current user's accounts. Balances are derived from the ledger on every read. */
@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    /** May post an opening balance, so it is money-moving and needs an Idempotency-Key. */
    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<AccountResponse> create(@RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
                                                  @Valid @RequestBody CreateAccountRequest request,
                                                  Authentication authentication) {
        Currency currency = LedgerDtos.currency(request.currency());
        IdempotentResult<AccountView> result = accountService.createAccount(CurrentUser.id(authentication),
                IdempotencyKey.of(idempotencyKey),
                new CreateAccount(request.name(), request.type(), currency,
                        LedgerDtos.money(request.openingBalance(), currency), request.openingDate()));
        return IdempotentResponses.created(result, AccountResponse::from, ServletUriComponentsBuilder
                .fromCurrentRequest().path("/{id}").buildAndExpand(result.value().id()).toUri());
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public List<AccountResponse> list(Authentication authentication) {
        return accountService.listAccounts(CurrentUser.id(authentication)).stream()
                .map(AccountResponse::from)
                .toList();
    }

    /** {@code asOf} (optional) gives the balance at the end of that day. */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public AccountResponse get(@PathVariable UUID id,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
                               Authentication authentication) {
        UUID userId = CurrentUser.id(authentication);
        AccountView view = asOf == null
                ? accountService.getAccount(userId, id)
                : accountService.getAccountAsOf(userId, id, asOf);
        return AccountResponse.from(view);
    }
}
