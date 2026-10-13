package com.centsible.agents.guardrail;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves there is no code path to the model that skips the guardrails: scans the main sources of
 * every module and fails if anything other than {@link GuardedChatClientFactory} builds a
 * {@code ChatClient}, injects Spring AI's auto-configured {@code ChatClient.Builder}, or calls a
 * {@code ChatModel} directly. Together with {@code GuardedChatClientTest} (the factory always
 * installs every guardrail, in order) this covers both "how a client is built" and "what it does".
 */
class NoUnguardedModelAccessTest {

    private static final String FACTORY_FILE = "GuardedChatClientFactory.java";

    private static final List<Pattern> FORBIDDEN_OUTSIDE_FACTORY = List.of(
            Pattern.compile("ChatClient\\s*\\.\\s*builder\\s*\\("),
            Pattern.compile("ChatClient\\s*\\.\\s*create\\s*\\("),
            Pattern.compile("ChatClient\\s*\\.\\s*Builder\\b"));

    private static final List<Pattern> FORBIDDEN_EVERYWHERE = List.of(
            Pattern.compile("\\bDefaultChatClient\\w*\\b"),
            Pattern.compile("\\bChatModelCallAdvisor\\b"),
            Pattern.compile("\\bChatModelStreamAdvisor\\b"),
            Pattern.compile("\\w*[Mm]odel\\s*\\.\\s*(?:call|stream)\\s*\\("));

    @Test
    void onlyTheFactoryBuildsChatClientsAndNothingCallsAModelDirectly() throws IOException {
        Path repoRoot = Path.of("").toAbsolutePath().getParent();
        List<Path> sources = mainSources(repoRoot);
        assertThat(sources).as("sanity: the scan must see the factory")
                .anyMatch(p -> p.getFileName().toString().equals(FACTORY_FILE));

        List<String> violations = new ArrayList<>();
        for (Path file : sources) {
            String code = stripComments(Files.readString(file));
            boolean isFactory = file.getFileName().toString().equals(FACTORY_FILE);
            for (Pattern p : FORBIDDEN_EVERYWHERE) {
                if (p.matcher(code).find()) {
                    violations.add(repoRoot.relativize(file) + " uses " + p.pattern());
                }
            }
            if (!isFactory) {
                for (Pattern p : FORBIDDEN_OUTSIDE_FACTORY) {
                    if (p.matcher(code).find()) {
                        violations.add(repoRoot.relativize(file) + " uses " + p.pattern());
                    }
                }
            }
        }
        assertThat(violations).as("unguarded model access").isEmpty();
    }

    @Test
    void factoryInstallsTheGuardrailsAsDefaultAdvisors() throws IOException {
        Path factory = mainSources(Path.of("").toAbsolutePath().getParent()).stream()
                .filter(p -> p.getFileName().toString().equals(FACTORY_FILE))
                .findFirst().orElseThrow();
        String code = stripComments(Files.readString(factory));

        assertThat(code).contains(".defaultAdvisors(advisors)")
                .contains("new OutputGuardrailAdvisor(", "ToolCallAdvisor.builder()",
                        "new ToolScopeGuardrailAdvisor(", "new InputGuardrailAdvisor(");
    }

    private static List<Path> mainSources(Path repoRoot) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> modules = Files.list(repoRoot)) {
            for (Path module : modules.filter(m -> Files.isRegularFile(m.resolve("pom.xml"))).toList()) {
                Path main = module.resolve("src/main/java");
                if (Files.isDirectory(main)) {
                    try (Stream<Path> walk = Files.walk(main)) {
                        walk.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
                    }
                }
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return files;
    }

    private static String stripComments(String code) {
        return code.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
    }
}
