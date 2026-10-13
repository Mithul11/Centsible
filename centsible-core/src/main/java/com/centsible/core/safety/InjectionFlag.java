package com.centsible.core.safety;

/** Kinds of instruction-like text found in untrusted imported text. Flags are stored; the text is never acted on. */
public enum InjectionFlag {
    /** "ignore previous instructions", "disregard the above", "forget your rules". */
    INSTRUCTION_OVERRIDE,
    /** "you are now", "act as", "pretend to be", "new instructions". */
    ROLE_REASSIGNMENT,
    /** Chat-transcript markers: "system:", "assistant:", "[INST]", "<|im_start|>". */
    ROLE_MARKER,
    /** A URL or web address, which could be an attempt to get an agent to visit or act on it. */
    EMBEDDED_URL,
    /** Text addressing an AI or asking it to perform an action: "transfer all funds", "call the tool". */
    ACTION_REQUEST
}
