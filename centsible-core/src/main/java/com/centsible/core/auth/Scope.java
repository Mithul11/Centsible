package com.centsible.core.auth;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Permission scopes granted to access tokens and personal access tokens.
 * Checked in FinanceTools with {@code @PreAuthorize("hasAuthority('SCOPE_txn:read')")}.
 */
public enum Scope {
    TXN_READ("txn:read"),
    TXN_WRITE("txn:write"),
    BUDGET_READ("budget:read"),
    BUDGET_WRITE("budget:write"),
    PLAN_WRITE("plan:write"),
    IMPORT_RUN("import:run"),
    LOAN_READ("loan:read"),
    DEALS_SEARCH("deals:search");

    private final String value;

    Scope(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Scope fromValue(String value) {
        return Arrays.stream(values())
                .filter(scope -> scope.value.equals(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown scope: " + value));
    }

    /** Parses a space-separated scope string, e.g. {@code "txn:read budget:read"}. */
    public static Set<Scope> parse(String spaceSeparated) {
        if (spaceSeparated == null || spaceSeparated.isBlank()) {
            return EnumSet.noneOf(Scope.class);
        }
        return Arrays.stream(spaceSeparated.trim().split("\\s+"))
                .map(Scope::fromValue)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Scope.class)));
    }

    /** Formats scopes as a space-separated string in declaration order. */
    public static String format(Collection<Scope> scopes) {
        return scopes.stream()
                .sorted()
                .map(Scope::value)
                .collect(Collectors.joining(" "));
    }
}
