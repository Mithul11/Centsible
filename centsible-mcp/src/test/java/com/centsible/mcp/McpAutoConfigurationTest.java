package com.centsible.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class McpAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(McpAutoConfiguration.class));

    @Test
    void isOffByDefault() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(McpAutoConfiguration.class));
    }

    @Test
    void staysOffWhenExplicitlyDisabled() {
        contextRunner.withPropertyValues("centsible.mcp.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(McpAutoConfiguration.class));
    }

    @Test
    void loadsWhenEnabled() {
        contextRunner.withPropertyValues("centsible.mcp.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(McpAutoConfiguration.class));
    }
}
