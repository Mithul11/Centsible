package com.centsible.core.auth;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScopeTest {

    @Test
    void parsesSpaceSeparatedScopes() {
        assertThat(Scope.parse(" txn:read   budget:write "))
                .containsExactlyInAnyOrder(Scope.TXN_READ, Scope.BUDGET_WRITE);
    }

    @Test
    void parsesBlankAsEmpty() {
        assertThat(Scope.parse("")).isEmpty();
        assertThat(Scope.parse(null)).isEmpty();
    }

    @Test
    void rejectsUnknownScope() {
        assertThatThrownBy(() -> Scope.parse("txn:read admin"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown scope: admin");
    }

    @Test
    void formatsInDeclarationOrder() {
        assertThat(Scope.format(List.of(Scope.DEALS_SEARCH, Scope.TXN_READ)))
                .isEqualTo("txn:read deals:search");
    }

    @Test
    void formatThenParseRoundTrips() {
        EnumSet<Scope> all = EnumSet.allOf(Scope.class);
        assertThat(Scope.parse(Scope.format(all))).isEqualTo(all);
    }
}
