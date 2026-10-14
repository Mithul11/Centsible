package com.centsible.mcp;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.tools.DealsTools;
import com.centsible.tools.FinanceTools;
import com.centsible.tools.ToolScopes;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.WebMvcStreamableServerTransportProvider;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.server.autoconfigure.McpServerSseWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.autoconfigure.McpServerStatelessWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.autoconfigure.McpServerStreamableHttpWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerObjectMapperAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStatelessAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.StatelessToolCallbackConverterAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.ToolCallbackConverterAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.annotations.McpServerAnnotationScannerAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.annotations.McpServerSpecificationFactoryAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.annotations.StatelessServerSpecificationFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.web.servlet.function.RouterFunction;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Every Spring AI MCP server auto-configuration plus ours, with {@link McpEnvironmentPostProcessor} applied as in
 * a real application: off unless {@code centsible.mcp.enabled=true}, whatever the starter's own properties say.
 */
class McpAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withInitializer(context -> new McpEnvironmentPostProcessor()
                    .postProcessEnvironment(context.getEnvironment(), null))
            .withBean(FinanceTools.class, () -> mock(FinanceTools.class))
            .withBean(DealsTools.class, () -> mock(DealsTools.class))
            .withBean(ToolAuditLog.class, () -> mock(ToolAuditLog.class))
            .withConfiguration(AutoConfigurations.of(McpAutoConfiguration.class,
                    McpServerObjectMapperAutoConfiguration.class, McpServerAutoConfiguration.class,
                    ToolCallbackConverterAutoConfiguration.class, McpServerStatelessAutoConfiguration.class,
                    StatelessToolCallbackConverterAutoConfiguration.class,
                    McpServerSpecificationFactoryAutoConfiguration.class,
                    StatelessServerSpecificationFactoryAutoConfiguration.class,
                    McpServerAnnotationScannerAutoConfiguration.class, McpServerSseWebMvcAutoConfiguration.class,
                    McpServerStreamableHttpWebMvcAutoConfiguration.class,
                    McpServerStatelessWebMvcAutoConfiguration.class));

    @Test
    void isOffByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(McpAutoConfiguration.class);
            assertThat(mcpBeanNames(context.getBeanDefinitionNames())).isEmpty();
            assertThat(context.getBeansOfType(RouterFunction.class)).isEmpty();
        });
    }

    @Test
    void staysOffWhenExplicitlyDisabled() {
        contextRunner.withPropertyValues("centsible.mcp.enabled=false")
                .run(context -> assertThat(mcpBeanNames(context.getBeanDefinitionNames())).isEmpty());
    }

    @Test
    void starterCannotBeSwitchedOnBehindCentsiblesBack() {
        contextRunner.withPropertyValues("spring.ai.mcp.server.enabled=true",
                        "spring.ai.mcp.server.annotation-scanner.enabled=true", "spring.ai.mcp.server.stdio=true")
                .run(context -> {
                    assertThat(mcpBeanNames(context.getBeanDefinitionNames())).isEmpty();
                    assertThat(context).doesNotHaveBean(McpSyncServer.class);
                });
    }

    @Test
    void loadsStreamableHttpServerWithScopedToolsWhenEnabled() {
        contextRunner.withPropertyValues("centsible.mcp.enabled=true", "spring.ai.mcp.server.protocol=SSE")
                .run(context -> {
                    assertThat(context).hasNotFailed()
                            .hasSingleBean(McpAutoConfiguration.class)
                            .hasSingleBean(McpSyncServer.class)
                            .hasSingleBean(WebMvcStreamableServerTransportProvider.class)
                            .doesNotHaveBean(McpServerAnnotationScannerAutoConfiguration.class)
                            .doesNotHaveBean(ToolCallbackConverterAutoConfiguration.class);
                    assertThat(context.getBean(McpProperties.class).rateLimit().capacity()).isEqualTo(60);
                    @SuppressWarnings("unchecked")
                    List<SyncToolSpecification> tools = context.getBean("centsibleMcpTools", List.class);
                    assertThat(tools).extracting(spec -> spec.tool().name())
                            .containsExactlyInAnyOrderElementsOf(ToolScopes.required().keySet());
                });
    }

    private static List<String> mcpBeanNames(String[] names) {
        return Arrays.stream(names).filter(name -> name.toLowerCase(Locale.ROOT).contains("mcp")).toList();
    }
}
