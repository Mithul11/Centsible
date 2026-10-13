package com.centsible.core.categorization;

/** How a rule's pattern is matched against a description. Both are case-insensitive. */
public enum RuleMatchType {
    /** The description contains the pattern as plain text. */
    CONTAINS,
    /** The pattern is a Java regular expression found anywhere in the description; evaluation is time-bounded. */
    REGEX
}
