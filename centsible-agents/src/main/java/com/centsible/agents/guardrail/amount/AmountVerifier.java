package com.centsible.agents.guardrail.amount;

import com.centsible.tools.result.AmountExtractor;
import com.centsible.tools.result.ToolResultLedger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks that every money amount in a model reply was supplied by a tool result (or by the user).
 * The model must present tool numbers, never compute its own.
 *
 * <p>Matching rules (all via {@link BigDecimal#compareTo}, never {@code equals}):
 * <ul>
 *   <li>Signs are ignored: a tool may report a debit as {@code -500} and the reply say "₹500 spent".</li>
 *   <li>Display rounding is allowed: a reply amount written with {@code s} decimals (after dropping
 *       trailing zeros) matches a known value rounded to {@code s} decimals with HALF_EVEN or HALF_UP,
 *       so {@code ₹1,234.57} matches {@code 1234.5678} and {@code ₹1,20,000} matches
 *       {@code 120000.0000}.</li>
 *   <li>Lakh/crore/k multipliers are expanded first, so {@code ₹1.2 lakh} must match {@code 120000}.</li>
 * </ul>
 */
public final class AmountVerifier {

    public AmountVerification verify(String reply, ToolResultLedger ledger) {
        List<BigDecimal> amounts = AmountExtractor.moneyAmounts(reply);
        List<BigDecimal> known = ledger.entries().stream().map(ToolResultLedger.Entry::value).toList();
        List<BigDecimal> unverified = new ArrayList<>();
        for (BigDecimal amount : amounts) {
            if (known.stream().noneMatch(k -> matches(amount, k))) {
                unverified.add(amount);
            }
        }
        return new AmountVerification(amounts.size(), unverified);
    }

    static boolean matches(BigDecimal replyAmount, BigDecimal knownValue) {
        BigDecimal shown = replyAmount.abs().stripTrailingZeros();
        BigDecimal source = knownValue.abs();
        if (shown.compareTo(source) == 0) {
            return true;
        }
        int scale = Math.max(shown.scale(), 0);
        return source.setScale(scale, RoundingMode.HALF_EVEN).compareTo(shown) == 0
                || source.setScale(scale, RoundingMode.HALF_UP).compareTo(shown) == 0;
    }
}
