package com.centsible.agents.guardrail.amount;

import com.centsible.tools.result.AmountExtractor;
import com.centsible.tools.result.ToolResultLedger;

import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class AmountVerifierTest {

    private final AmountVerifier verifier = new AmountVerifier();

    @Test
    void extractsCurrencyMarkedAmountsOnlyWithIndianGrouping() {
        assertThat(AmountExtractor.moneyAmounts(
                "You spent ₹1,20,000 in 3 months of 2025, Rs. 450.50 on food, INR 2,500 on fuel and 999 rupees on apps"))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("120000"), new BigDecimal("450.50"), new BigDecimal("2500"),
                        new BigDecimal("999"));
    }

    @Test
    void expandsLakhCroreAndK() {
        assertThat(AmountExtractor.moneyAmounts("₹1.2 lakh, Rs 2 crore, ₹15k, 3 lakh rupees"))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("120000"), new BigDecimal("20000000"), new BigDecimal("15000"),
                        new BigDecimal("300000"));
    }

    @Test
    void extractsAllNumbersFromToolJson() {
        assertThat(AmountExtractor.allNumbers("{\"total\":120000.0000,\"count\":3,\"delta\":-450.5,\"label\":\"1,234\"}"))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("120000"), new BigDecimal("3"), new BigDecimal("-450.5"),
                        new BigDecimal("1234"));
    }

    @Test
    void passesWhenEveryAmountCameFromATool() {
        ToolResultLedger ledger = new ToolResultLedger();
        ledger.recordToolResult("monthlySpend", "{\"total\":\"120000.0000\",\"food\":\"1234.5678\",\"refund\":-500}");
        ledger.recordAmount("budget", Money.inr("2500.00"));

        AmountVerification result = verifier.verify(
                "You spent ₹1,20,000, of which Rs. 1,234.57 on food; ₹500 came back. Budget left: INR 2,500.", ledger);

        assertThat(result.passed()).isTrue();
        assertThat(result.checked()).isEqualTo(4);
    }

    @Test
    void failsOnAnAmountTheModelComputedItself() {
        ToolResultLedger ledger = new ToolResultLedger();
        ledger.recordToolResult("monthlySpend", "{\"food\":1200.00,\"fuel\":800.00}");

        AmountVerification result = verifier.verify("Food ₹1,200 plus fuel ₹800 makes ₹2,000 in total.", ledger);

        assertThat(result.passed()).isFalse();
        assertThat(result.unverified()).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("2000"));
    }

    @Test
    void lakhShorthandMustMatchExactly() {
        ToolResultLedger ledger = new ToolResultLedger();
        ledger.recordToolResult("t", "123456");
        assertThat(verifier.verify("about ₹1.2 lakh", ledger).passed()).isFalse();
        ledger.recordToolResult("t2", "120000");
        assertThat(verifier.verify("about ₹1.2 lakh", ledger).passed()).isTrue();
    }

    @Test
    void userAmountsMayBeEchoed() {
        ToolResultLedger ledger = new ToolResultLedger();
        ledger.recordUserInput("Can I afford a ₹50,000 phone?");
        assertThat(verifier.verify("A ₹50,000 phone ...", ledger).passed()).isTrue();
    }

    @Test
    void replyWithoutAmountsPassesAndEmptyLedgerFailsAnyAmount() {
        ToolResultLedger ledger = new ToolResultLedger();
        assertThat(verifier.verify("You have 3 budgets this month.", ledger).passed()).isTrue();
        assertThat(verifier.verify("You have ₹10 left.", ledger).passed()).isFalse();
    }

    @Test
    void ledgerIgnoresRepeatedToolCallIdsAndHidesValuesInToString() {
        ToolResultLedger ledger = new ToolResultLedger();
        ledger.recordToolResult("call-1", "spend", "{\"a\":1,\"b\":2}");
        ledger.recordToolResult("call-1", "spend", "{\"a\":1,\"b\":2}");
        assertThat(ledger.entries()).hasSize(2);
        assertThat(ledger.toString()).isEqualTo("ToolResultLedger[2 values]");
    }
}
