package com.centsible.app.ledger;

import com.centsible.app.ledger.LedgerDtos.PageResponse;
import com.centsible.app.ledger.LedgerDtos.RecordTransactionRequest;
import com.centsible.app.ledger.LedgerDtos.ReverseTransactionRequest;
import com.centsible.app.ledger.LedgerDtos.TransactionResponse;
import com.centsible.app.ledger.LedgerDtos.UpdateTransactionDetailsRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.idempotency.IdempotentResult;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.LedgerCommands.Reverse;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.ledger.LedgerCommands.UpdateDetails;
import com.centsible.core.ledger.TransactionService;
import com.centsible.core.ledger.TransactionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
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

import java.net.URI;
import java.time.LocalDate;
import java.util.Currency;
import java.util.UUID;

/** The current user's transactions. Another user's transaction is always 404. */
@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

    private final TransactionService transactionService;

    public TransactionController(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<TransactionResponse> record(
            @RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody RecordTransactionRequest request,
            Authentication authentication) {
        Currency currency = LedgerDtos.currency(request.currency());
        IdempotentResult<TransactionView> result = transactionService.record(CurrentUser.id(authentication),
                IdempotencyKey.of(idempotencyKey),
                new RecordTransaction(request.kind(), request.accountId(), request.toAccountId(),
                        LedgerDtos.money(request.amount(), currency), request.date(), request.description(),
                        request.category(), request.tags(), LedgerDtos.splits(request.splits(), currency)));
        return IdempotentResponses.created(result, TransactionResponse::from, locationOf(result.value().id()));
    }

    /**
     * Paginated, newest first. All filters are optional; amount bounds are inclusive. {@code uncategorized=true} keeps
     * expenses and incomes with no category and no categorised split (not combinable with {@code category}).
     * {@code q} is a case-insensitive, literal substring of the description (at most 100 characters).
     */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public PageResponse<TransactionResponse> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Size(max = 64) String category,
            @RequestParam(required = false) UUID accountId,
            @RequestParam(required = false) @Pattern(regexp = LedgerDtos.AMOUNT_PATTERN) String minAmount,
            @RequestParam(required = false) @Pattern(regexp = LedgerDtos.AMOUNT_PATTERN) String maxAmount,
            @RequestParam(required = false) @Pattern(regexp = LedgerDtos.CURRENCY_PATTERN) String currency,
            @RequestParam(defaultValue = "false") boolean uncategorized,
            @RequestParam(required = false) @Size(max = TransactionService.MAX_TEXT_QUERY_LENGTH) String q,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(TransactionService.MAX_PAGE_SIZE) int size,
            Authentication authentication) {
        Currency amountCurrency = LedgerDtos.currency(currency);
        TransactionFilter filter = new TransactionFilter(from, to, category, accountId,
                LedgerDtos.money(minAmount, amountCurrency), LedgerDtos.money(maxAmount, amountCurrency),
                uncategorized, q);
        return PageResponse.from(transactionService.search(CurrentUser.id(authentication), filter, page, size),
                TransactionResponse::from);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public TransactionResponse get(@PathVariable UUID id, Authentication authentication) {
        return TransactionResponse.from(transactionService.get(CurrentUser.id(authentication), id));
    }

    /** Edits description, category, tags and splits only. Not money-moving; guarded by {@code version}. */
    @PutMapping("/{id}/details")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public TransactionResponse updateDetails(@PathVariable UUID id,
                                             @Valid @RequestBody UpdateTransactionDetailsRequest request,
                                             Authentication authentication) {
        Currency currency = LedgerDtos.currency(request.currency());
        return TransactionResponse.from(transactionService.updateDetails(CurrentUser.id(authentication), id,
                new UpdateDetails(request.version(), request.description(), request.category(), request.tags(),
                        LedgerDtos.splits(request.splits(), currency))));
    }

    /** Posts the reversing entries as a new transaction. Money-moving, so it needs an Idempotency-Key. */
    @PostMapping("/{id}/reversal")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<TransactionResponse> reverse(
            @PathVariable UUID id,
            @RequestHeader(IdempotentResponses.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody(required = false) ReverseTransactionRequest request,
            Authentication authentication) {
        ReverseTransactionRequest body = request == null ? new ReverseTransactionRequest(null, null) : request;
        IdempotentResult<TransactionView> result = transactionService.reverse(CurrentUser.id(authentication), id,
                IdempotencyKey.of(idempotencyKey), new Reverse(body.date(), body.reason()));
        return IdempotentResponses.created(result, TransactionResponse::from, locationOf(result.value().id()));
    }

    private static URI locationOf(UUID transactionId) {
        return ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/transactions/{id}").buildAndExpand(transactionId).toUri();
    }
}
