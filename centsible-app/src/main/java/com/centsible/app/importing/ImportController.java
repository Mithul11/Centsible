package com.centsible.app.importing;

import com.centsible.app.importing.ImportDtos.ChatPreviewRequest;
import com.centsible.app.importing.ImportDtos.ConfirmResponse;
import com.centsible.app.importing.ImportDtos.EntriesConfirmRequest;
import com.centsible.app.importing.ImportDtos.FormatResponse;
import com.centsible.app.importing.ImportDtos.ManualPreviewRequest;
import com.centsible.app.importing.ImportDtos.PreviewResponse;
import com.centsible.app.importing.ImportDtos.StatementConfirmRequest;
import com.centsible.app.security.CurrentUser;
import com.centsible.app.web.InvalidRequestException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.importing.ImportLimits;
import com.centsible.core.importing.ImportService;
import com.centsible.core.importing.ImportService.ConfirmCommand;
import com.centsible.core.importing.StatementFile;
import com.centsible.core.importing.StatementParsers;
import com.centsible.core.ledger.AccountService;
import com.centsible.core.ledger.TransactionSource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Preview-then-confirm import. Previews never write anything. Confirms are money-moving and need an
 * {@code Idempotency-Key}; retrying a confirm returns the same transactions and never duplicates them.
 *
 * <ul>
 *   <li>Statements (CSV files) need {@code import:run}.</li>
 *   <li>Manual and chat entries need {@code txn:write}, the same as recording a transaction directly.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/import")
@Validated
public class ImportController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    /** Browsers and OSes label CSV files inconsistently; anything else (images, PDFs, archives) is refused. */
    private static final Set<String> CSV_CONTENT_TYPES = Set.of("text/csv", "application/csv", "text/plain",
            "application/vnd.ms-excel", "text/comma-separated-values");

    private final ImportService imports;
    private final StatementParsers parsers;
    private final AccountService accounts;

    public ImportController(ImportService imports, StatementParsers parsers, AccountService accounts) {
        this.imports = imports;
        this.parsers = parsers;
        this.accounts = accounts;
    }

    @GetMapping("/formats")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public List<FormatResponse> formats() {
        return parsers.all().stream().map(FormatResponse::from).toList();
    }

    /** Multipart upload: {@code file} (CSV, at most 1 MiB), {@code accountId}, optional {@code format}. */
    @PostMapping(path = "/statements/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public PreviewResponse previewStatement(@RequestPart("file") MultipartFile file,
                                            @RequestParam UUID accountId,
                                            @RequestParam(required = false) @Size(max = 40) String format,
                                            Authentication authentication) throws IOException {
        requireCsvUpload(file);
        StatementFile statement = StatementFile.of(file.getOriginalFilename(), file.getBytes());
        return PreviewResponse.from(imports.previewStatement(CurrentUser.id(authentication), accountId, statement,
                format));
    }

    @PostMapping("/statements/confirm")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public ResponseEntity<ConfirmResponse> confirmStatement(@RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
                                                            @Valid @RequestBody StatementConfirmRequest request,
                                                            Authentication authentication) {
        UUID userId = CurrentUser.id(authentication);
        Currency currency = accounts.getAccount(userId, request.accountId()).currency();
        ConfirmCommand command = new ConfirmCommand(request.accountId(), TransactionSource.CSV,
                request.rows().stream().map(row -> ImportDtos.confirmRow(row, currency)).toList());
        return respond(ConfirmResponse.from(imports.confirmStatement(userId, IdempotencyKey.of(idempotencyKey),
                command)));
    }

    @PostMapping("/chat/preview")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public PreviewResponse previewChat(@Valid @RequestBody ChatPreviewRequest request, Authentication authentication) {
        return PreviewResponse.from(imports.previewChat(CurrentUser.id(authentication), request.accountId(),
                request.text()));
    }

    @PostMapping("/manual/preview")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public PreviewResponse previewManual(@Valid @RequestBody ManualPreviewRequest request,
                                         Authentication authentication) {
        UUID userId = CurrentUser.id(authentication);
        Currency currency = accounts.getAccount(userId, request.accountId()).currency();
        return PreviewResponse.from(imports.previewManual(userId, request.accountId(),
                request.rows().stream().map(row -> ImportDtos.manualRow(row, currency)).toList()));
    }

    /** Confirms manual or chat rows ({@code source} MANUAL or CHAT). */
    @PostMapping("/entries/confirm")
    @PreAuthorize("hasAuthority('SCOPE_txn:write')")
    public ResponseEntity<ConfirmResponse> confirmEntries(@RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
                                                          @Valid @RequestBody EntriesConfirmRequest request,
                                                          Authentication authentication) {
        UUID userId = CurrentUser.id(authentication);
        Currency currency = accounts.getAccount(userId, request.accountId()).currency();
        ConfirmCommand command = new ConfirmCommand(request.accountId(), request.source(),
                request.rows().stream().map(row -> ImportDtos.confirmRow(row, currency)).toList());
        return respond(ConfirmResponse.from(imports.confirmEntries(userId, IdempotencyKey.of(idempotencyKey),
                command)));
    }

    private static ResponseEntity<ConfirmResponse> respond(ConfirmResponse response) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
        if (response.isReplay()) {
            builder.header(REPLAYED, "true");
        }
        return builder.body(response);
    }

    private static void requireCsvUpload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("Upload a non-empty statement file.");
        }
        if (file.getSize() > ImportLimits.MAX_FILE_BYTES) {
            throw new InvalidRequestException("The statement file is larger than "
                    + (ImportLimits.MAX_FILE_BYTES / 1024) + " KiB.");
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType();
        String baseType = contentType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (!CSV_CONTENT_TYPES.contains(baseType)) {
            throw new InvalidRequestException("Only CSV statements are supported.");
        }
    }
}
