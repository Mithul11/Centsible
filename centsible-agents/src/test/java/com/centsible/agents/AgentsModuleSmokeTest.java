package com.centsible.agents;

import com.centsible.core.auth.Scope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentsModuleSmokeTest {

    @Test
    void seesToolsAndCoreOnTheClasspath() throws ClassNotFoundException {
        assertThat(Class.forName("com.centsible.tools.package-info")).isNotNull();
        assertThat(Scope.parse("deals:search")).containsExactly(Scope.DEALS_SEARCH);
    }
}
