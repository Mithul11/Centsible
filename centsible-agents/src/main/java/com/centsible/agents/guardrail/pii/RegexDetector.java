package com.centsible.agents.guardrail.pii;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A detector whose findings are exactly the regex matches (or one capture group of them). */
abstract class RegexDetector implements PiiDetector {

    private final PiiType type;
    private final Pattern pattern;
    private final int group;

    RegexDetector(PiiType type, Pattern pattern, int group) {
        this.type = type;
        this.pattern = pattern;
        this.group = group;
    }

    @Override
    public final PiiType type() {
        return type;
    }

    @Override
    public List<PiiFinding> find(String text) {
        List<PiiFinding> findings = new ArrayList<>();
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            int start = m.start(group);
            int end = m.end(group);
            if (start >= 0 && end > start && accept(text, start, end)) {
                findings.add(new PiiFinding(type, start, end));
            }
        }
        return findings;
    }

    /** Extra validation hook; defaults to accepting every match. */
    boolean accept(String text, int start, int end) {
        return true;
    }
}
