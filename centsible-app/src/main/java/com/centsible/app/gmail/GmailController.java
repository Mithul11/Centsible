package com.centsible.app.gmail;

import com.centsible.app.security.CurrentUser;
import com.centsible.app.security.SessionOnly;
import com.centsible.core.importing.email.EmailImportService.IngestSummary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Gmail connection (read-only scope). Connecting and disconnecting manage a credential, so they are session-only:
 * a personal access token can never link or unlink a mailbox. Status and a manual fetch need {@code import:run}.
 * A fetch only queues pending email imports; nothing is recorded until the user confirms a preview.
 */
@RestController
@RequestMapping("/api/gmail")
public class GmailController {

    private final GmailConnectionService gmail;

    public GmailController(GmailConnectionService gmail) {
        this.gmail = gmail;
    }

    public record ConnectResponse(String authorizationUrl) {
    }

    public record CallbackRequest(@NotBlank @Size(max = 2048) String code, @NotBlank @Size(max = 200) String state) {
    }

    public record StatusResponse(boolean enabled, boolean connected, Instant connectedAt, Instant lastFetchedAt) {
        static StatusResponse from(GmailConnectionService.Status status) {
            return new StatusResponse(status.enabled(), status.connected(), status.connectedAt(), status.lastFetchedAt());
        }
    }

    public record SyncResponse(int queued, int alreadyQueued, int unreadable) {
        static SyncResponse from(IngestSummary summary) {
            return new SyncResponse(summary.queued(), summary.alreadyQueued(), summary.unreadable());
        }
    }

    @GetMapping("/status")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public StatusResponse status(Authentication authentication) {
        return StatusResponse.from(gmail.status(CurrentUser.id(authentication)));
    }

    @PostMapping("/connect")
    @SessionOnly
    public ConnectResponse connect(Authentication authentication) {
        return new ConnectResponse(gmail.startConnect(CurrentUser.id(authentication)));
    }

    @PostMapping("/connect/callback")
    @SessionOnly
    public StatusResponse callback(@Valid @RequestBody CallbackRequest request, Authentication authentication) {
        return StatusResponse.from(gmail.completeConnect(CurrentUser.id(authentication), request.code(),
                request.state()));
    }

    @DeleteMapping("/connection")
    @SessionOnly
    public ResponseEntity<Void> disconnect(Authentication authentication) {
        gmail.disconnect(CurrentUser.id(authentication));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sync")
    @PreAuthorize("hasAuthority('SCOPE_import:run')")
    public SyncResponse sync(Authentication authentication) {
        return SyncResponse.from(gmail.sync(CurrentUser.id(authentication)));
    }
}
