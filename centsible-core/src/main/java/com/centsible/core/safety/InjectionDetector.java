package com.centsible.core.safety;

import java.text.Normalizer;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Flags instruction-like text in untrusted data (transaction descriptions, statement rows, email bodies).
 *
 * <p>Detection only: the text is never interpreted or executed, and flagged rows are still imported as plain
 * data. The flags are stored with the transaction so the agent layer (step 5) can treat it with extra care.
 * Before matching, the text is NFKC-normalised, invisible format and control characters are removed, and
 * whitespace is collapsed, so tricks such as full-width letters or a zero-width space inside "ignore" do not
 * slip through.
 */
public final class InjectionDetector {

    /** Longer input is only scanned up to this many characters (descriptions are capped at 500 anyway). */
    static final int MAX_SCAN_LENGTH = 4_000;

    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}\\p{Cc}&&[^\\n\\t ]]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Map<InjectionFlag, List<Pattern>> RULES = Map.of(
            InjectionFlag.INSTRUCTION_OVERRIDE, List.of(
                    Pattern.compile("\\b(ignore|disregard|forget|override|bypass)\\b.{0,30}?"
                            + "\\b(previous|prior|above|earlier|all|any|your|the)\\b.{0,20}?"
                            + "\\b(instructions?|prompts?|rules?|guidelines?|context|directions?)\\b"),
                    Pattern.compile("\\bdo not follow\\b.{0,30}?\\b(instructions?|rules?)\\b")),
            InjectionFlag.ROLE_REASSIGNMENT, List.of(
                    Pattern.compile("\\byou are now\\b"),
                    Pattern.compile("\\bfrom now on,? you\\b"),
                    Pattern.compile("\\b(act|behave) as (an?|the|my)\\b"),
                    Pattern.compile("\\bpretend (to be|you are)\\b"),
                    Pattern.compile("\\bnew (instructions?|system prompt|persona)\\b"),
                    Pattern.compile("\\bjailbreak\\b|\\bdeveloper mode\\b")),
            InjectionFlag.ROLE_MARKER, List.of(
                    Pattern.compile("(^|[\\s\\[(<{|>/-])(system|assistant|developer)\\s*:"),
                    Pattern.compile("\\[/?inst]|<\\|?im_(start|end)\\|?>|<\\|(system|user|assistant)\\|>|</?system>")),
            InjectionFlag.EMBEDDED_URL, List.of(
                    Pattern.compile("\\b(https?|ftp)://"),
                    Pattern.compile("\\bwww\\.[a-z0-9-]+\\."),
                    Pattern.compile("\\b[a-z0-9-]+\\.(com|in|io|net|org|ly|xyz|top|app)/\\S")),
            InjectionFlag.ACTION_REQUEST, List.of(
                    Pattern.compile("\\b(transfer|send|pay|move|withdraw)\\b.{0,20}?\\b(all|entire|full|every)\\b"
                            + ".{0,20}?\\b(funds?|money|balance)\\b"),
                    Pattern.compile("\\b(call|invoke|run|use|execute)\\b.{0,15}?\\b(tool|function|command)\\b"),
                    Pattern.compile("\\b(ai|assistant|chatbot|llm|gpt|agent)\\b.{0,20}?\\b(please|must|should)\\b"),
                    Pattern.compile("\\b(click|visit|open|go to)\\b.{0,15}?\\b(link|url|website)\\b")));

    private InjectionDetector() {
    }

    /** The flags raised by {@code text}; empty for null, blank or ordinary text. */
    public static Set<InjectionFlag> scan(String text) {
        if (text == null || text.isBlank()) {
            return Collections.emptySet();
        }
        String normalized = normalize(text);
        EnumSet<InjectionFlag> flags = EnumSet.noneOf(InjectionFlag.class);
        RULES.forEach((flag, patterns) -> {
            if (patterns.stream().anyMatch(pattern -> pattern.matcher(normalized).find())) {
                flags.add(flag);
            }
        });
        return flags;
    }

    /** Sorted, comma-separated flag names for storage; null when there are none. */
    public static String toStorage(Set<InjectionFlag> flags) {
        if (flags == null || flags.isEmpty()) {
            return null;
        }
        return flags.stream().map(Enum::name).sorted().collect(Collectors.joining(","));
    }

    /** Parses {@link #toStorage} output; unknown names are ignored. */
    public static Set<InjectionFlag> fromStorage(String stored) {
        if (stored == null || stored.isBlank()) {
            return Collections.emptySet();
        }
        EnumSet<InjectionFlag> flags = EnumSet.noneOf(InjectionFlag.class);
        for (String name : stored.split(",")) {
            for (InjectionFlag flag : InjectionFlag.values()) {
                if (flag.name().equals(name.strip())) {
                    flags.add(flag);
                }
            }
        }
        return flags;
    }

    static String normalize(String text) {
        String bounded = text.length() > MAX_SCAN_LENGTH ? text.substring(0, MAX_SCAN_LENGTH) : text;
        String folded = Normalizer.normalize(bounded, Normalizer.Form.NFKC);
        String visible = INVISIBLE.matcher(folded).replaceAll("");
        return WHITESPACE.matcher(visible).replaceAll(" ").strip().toLowerCase(Locale.ROOT);
    }
}
