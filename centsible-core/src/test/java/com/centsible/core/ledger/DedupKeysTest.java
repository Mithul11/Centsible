package com.centsible.core.ledger;

import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DedupKeysTest {

    private static final UUID ACCOUNT = UUID.fromString("00000000-0000-0000-0000-00000000a001");
    private static final LocalDate DATE = LocalDate.of(2026, 3, 3);

    @Test
    void amount_scale_and_reference_whitespace_and_case_do_not_matter() {
        String base = DedupKeys.hash(ACCOUNT, DATE, Money.inr("-486"), "UPI600000000001");
        assertThat(DedupKeys.hash(ACCOUNT, DATE, Money.inr(new BigDecimal("-486.0000")), "  upi600000000001 "))
                .isEqualTo(base)
                .hasSize(64);
    }

    @Test
    void each_component_changes_the_key() {
        String base = DedupKeys.hash(ACCOUNT, DATE, Money.inr("-486"), "REF1");
        assertThat(DedupKeys.hash(UUID.randomUUID(), DATE, Money.inr("-486"), "REF1")).isNotEqualTo(base);
        assertThat(DedupKeys.hash(ACCOUNT, DATE.plusDays(1), Money.inr("-486"), "REF1")).isNotEqualTo(base);
        assertThat(DedupKeys.hash(ACCOUNT, DATE, Money.inr("-486.01"), "REF1")).isNotEqualTo(base);
        assertThat(DedupKeys.hash(ACCOUNT, DATE, Money.inr("486"), "REF1")).as("refund, same ref").isNotEqualTo(base);
        assertThat(DedupKeys.hash(ACCOUNT, DATE, Money.inr("-486"), "REF2")).isNotEqualTo(base);
    }

    @Test
    void no_reference_means_no_key() {
        assertThat(DedupKeys.hash(ACCOUNT, DATE, Money.inr("-60"), null)).isNull();
        assertThat(DedupKeys.hash(ACCOUNT, DATE, Money.inr("-60"), "   ")).isNull();
        assertThat(DedupKeys.normalizeReference(" ab-1 ")).isEqualTo("AB-1");
    }
}
