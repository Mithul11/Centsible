package com.centsible.agents.routing;

import com.centsible.agents.AgentKind;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Deterministic first-pass routing: plain keyword rules, no model. Each rule that matches adds its weight to
 * one intent; the highest score wins. A tie or no match is {@link Intent#AMBIGUOUS}, which the supervisor
 * resolves with a small guarded LLM classification.
 *
 * <p>Deals questions go to the deals agent (or get a clear "not configured" reply when no search provider is set).
 */
public final class IntentRouter {

    public enum Intent { CATEGORIZER, INSIGHTS, PLANNER, DEALS, AMBIGUOUS }

    /** One keyword rule. Patterns are matched against the lower-cased message. */
    public record Rule(Intent intent, Pattern pattern, int weight) {
        static Rule of(Intent intent, String regex, int weight) {
            return new Rule(intent, Pattern.compile(regex), weight);
        }
    }

    public static final List<Rule> RULES = List.of(
            Rule.of(Intent.CATEGORIZER, "\\b(re-?)?categori[sz](e|es|ed|ing|ation)\\b", 3),
            Rule.of(Intent.CATEGORIZER, "\\buncategori[sz]ed\\b", 3),
            Rule.of(Intent.CATEGORIZER, "\\b(classify|tag|label)\\b", 2),
            Rule.of(Intent.CATEGORIZER, "\\bwrong category\\b|\\bwhich category\\b", 2),

            Rule.of(Intent.PLANNER, "\\bplan(s|ned|ning)?\\b", 3),
            Rule.of(Intent.PLANNER, "\\bnext (month|year|quarter)\\b|\\bupcoming months?\\b", 2),
            Rule.of(Intent.PLANNER, "\\b(save|saving) (up )?for\\b|\\bset aside\\b", 2),
            Rule.of(Intent.PLANNER, "\\b(add|schedule|remember) (an? )?(event|expense|premium|payment)\\b", 3),
            Rule.of(Intent.PLANNER, "\\b(in|on|by) (jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)\\w* 20\\d\\d\\b"
                    + ".*\\b(pay|due|expect)", 1),

            Rule.of(Intent.INSIGHTS, "\\b(spend|spent|spending|expenses?)\\b", 2),
            Rule.of(Intent.INSIGHTS, "\\bbalances?\\b|\\bhow much\\b", 2),
            Rule.of(Intent.INSIGHTS, "\\bbudgets?\\b", 2),
            Rule.of(Intent.INSIGHTS, "\\bemis?\\b|\\bloans?\\b|\\binterest\\b|\\boutstanding\\b", 2),
            Rule.of(Intent.INSIGHTS, "\\bmab\\b|\\bminimum (average )?balance\\b", 3),
            Rule.of(Intent.INSIGHTS, "\\bafford\\b|\\bsafe to spend\\b", 3),
            Rule.of(Intent.INSIGHTS, "\\b(transactions?|payments?)\\b", 1),

            Rule.of(Intent.DEALS, "\\b(deals?|discounts?|coupons?|cheapest|best price|lowest price)\\b", 4),
            Rule.of(Intent.DEALS, "\\bwhere (can|should|to) (i )?buy\\b", 4),
            Rule.of(Intent.DEALS, "\\boffers? (on|for)\\b|\\bon sale\\b|\\bprice (of|for)\\b", 4));

    public Intent route(String message) {
        if (message == null || message.isBlank()) {
            return Intent.AMBIGUOUS;
        }
        String text = message.toLowerCase(Locale.ROOT);
        Map<Intent, Integer> scores = new EnumMap<>(Intent.class);
        for (Rule rule : RULES) {
            if (rule.pattern().matcher(text).find()) {
                scores.merge(rule.intent(), rule.weight(), Integer::sum);
            }
        }
        Intent best = Intent.AMBIGUOUS;
        int bestScore = 0;
        boolean tie = false;
        for (Map.Entry<Intent, Integer> e : scores.entrySet()) {
            if (e.getValue() > bestScore) {
                best = e.getKey();
                bestScore = e.getValue();
                tie = false;
            } else if (e.getValue() == bestScore) {
                tie = true;
            }
        }
        return tie ? Intent.AMBIGUOUS : best;
    }

    /** The agent for an intent, or null for AMBIGUOUS. */
    public static AgentKind agentFor(Intent intent) {
        return switch (intent) {
            case CATEGORIZER -> AgentKind.CATEGORIZER;
            case INSIGHTS -> AgentKind.INSIGHTS;
            case PLANNER -> AgentKind.PLANNER;
            case DEALS -> AgentKind.DEALS;
            case AMBIGUOUS -> null;
        };
    }
}
