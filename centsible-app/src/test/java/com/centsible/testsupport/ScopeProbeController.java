package com.centsible.testsupport;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only endpoint that requires a business scope. No production endpoint needs one yet (Step 1),
 * so scope enforcement is exercised through this probe.
 *
 * <p>It lives outside {@code com.centsible.app} so the application's component scan never picks it
 * up; tests register it explicitly with {@code @Import}.
 */
@RestController
public class ScopeProbeController {

    public static final String TXN_READ_PATH = "/api/test/scope-probe/txn-read";

    @GetMapping(TXN_READ_PATH)
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public String txnRead(Authentication authentication) {
        return authentication.getName();
    }
}
