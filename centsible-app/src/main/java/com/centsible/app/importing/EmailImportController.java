package com.centsible.app.importing;

import com.centsible.app.importing.ImportDtos.PreviewResponse;
import com.centsible.app.security.CurrentUser;
import com.centsible.core.importing.ImportLimits;
import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.importing.email.BankAlert;
import com.centsible.core.importing.email.BankAlert.AlertKind;
import com.centsible.core.importing.email.EmailImportService;
import com.centsible.core.importing.email.EmailImportService.EmailPreview;
import com.centsible.core.importing.email.PendingEmailImport;
import com.centsible.core.safety.InjectionFlag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pending bank-alert imports (from Gmail). Listing and previewing never write; the user confirms the preview's rows
 * through {@code POST /api/import/statements/confirm} with {@code "source":"EMAIL"}. All need {@code import:run}.
 */
@RestController
@RequestMapping("/api/import/email")
public class EmailImportController {

    private final EmailImportService emails;

    public EmailImportController(EmailImportService emails) {
        this.emails = emails;
    }

    public record PendingEmailResponse(UUID id, String bank, AlertKind kind, String accountLast4, LocalDate date,
                                       String amount, String currency, TransactionDirection direction,
                                       String description, String reference, Set<InjectionFlag> flags,
                                       Instant receivedAt) {
        static PendingEmailResponse from(PendingEmailImport item) {
            BankAlert alert = item.toAlert();
            return new PendingEmailResponse(item.getId(), alert.bankId(), alert.kind(), alert.accountLast4(),
                    alert.date(), alert.amount().toPlainString(), alert.amount().currency().getCurrencyCode(),
                    alert.kind().direction(), alert.description(), alert.reference(), alert.flags(),
                    item.getReceivedAt());
        }
    }

    /** Without {@code ids}, every pending transaction alert is previewed. */
    public record EmailPreviewRequest(@NotNull UUID accountId,
                                      @Size(max = ImportLimits.MAX_CONFIRM_ROWS) List<@NotNull UUID> ids) {
    }

    public record EmailPreviewResponse(PreviewResponse preview, List<UUID> pendingIds) {
    }

    public record DismissRequest(@NotEmpty @Size(max = ImportLimits.MAX_CONFIRM_ROWS) List<@NotNull UUID> ids) {
    }

    public record DismissResponse(int dismissed) {
    }

    @GetMapping("/pending")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public List<PendingEmailResponse> pending(Authentication authentication) {
        return emails.pending(CurrentUser.id(authentication)).stream().map(PendingEmailResponse::from).toList();
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public EmailPreviewResponse preview(@Valid @RequestBody EmailPreviewRequest request, Authentication authentication) {
        EmailPreview preview = emails.preview(CurrentUser.id(authentication), request.accountId(), request.ids());
        return new EmailPreviewResponse(PreviewResponse.from(preview.preview()), preview.pendingIds());
    }

    @PostMapping("/dismiss")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public DismissResponse dismiss(@Valid @RequestBody DismissRequest request, Authentication authentication) {
        return new DismissResponse(emails.dismiss(CurrentUser.id(authentication), request.ids()));
    }
}
