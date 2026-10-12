package com.centsible.tools;

import com.centsible.core.auth.Scope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ToolsModuleSmokeTest {

    @Test
    void seesCoreOnTheClasspath() {
        assertThat(Scope.fromValue("txn:read")).isEqualTo(Scope.TXN_READ);
    }
}
