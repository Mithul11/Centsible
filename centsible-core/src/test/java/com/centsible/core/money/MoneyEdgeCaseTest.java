package com.centsible.core.money;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Edge cases for {@link Money} that {@link MoneyTest} does not already cover: HALF_EVEN tie-breaking at
 * the fourth decimal place, hash-based collections, allocation with extreme ratios, the NUMERIC(19,4)
 * range on every operation, and currency checks on every comparison.
 */
class MoneyEdgeCaseTest {

    private static final Currency USD = Currency.getInstance("USD");
    private static final Currency JPY = Currency.getInstance("JPY");
    private static final Currency KWD = Currency.getInstance("KWD");

    @Nested
    class HalfEvenBoundaries {

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource({
                // exact ties go to the even neighbour
                "2.00025, 2.0002",
                "2.00035, 2.0004",
                "0.00005, 0.0000",
                "0.00015, 0.0002",
                "-2.00025, -2.0002",
                "-2.00035, -2.0004",
                // anything off the tie rounds to the nearer neighbour
                "2.000250001, 2.0003",
                "2.000249999, 2.0002",
                "-2.000250001, -2.0003",
                // only the first dropped digit decides when it is not 5
                "9.99994, 9.9999",
                "9.99996, 10.0000"})
        void rounds_to_four_places_half_even(String input, String expected) {
            assertThat(Money.of(new BigDecimal(input), Money.INR, Money.CALCULATION_ROUNDING).toBigDecimal())
                    .hasToString(expected);
        }

        @Test
        void the_largest_amount_that_rounds_into_range_is_accepted_and_the_next_tie_is_not() {
            // ...9999.99994 rounds down to the maximum; ...9999.99995 is a tie with an odd last digit, so it
            // rounds up to 10^15, which no longer fits NUMERIC(19,4).
            assertThat(Money.of(new BigDecimal("999999999999999.99994"), Money.INR, RoundingMode.HALF_EVEN)
                    .toBigDecimal()).hasToString("999999999999999.9999");
            assertThatThrownBy(() -> Money.of(new BigDecimal("999999999999999.99995"), Money.INR,
                    RoundingMode.HALF_EVEN)).isInstanceOf(ArithmeticException.class);
            assertThat(Money.of(new BigDecimal("999999999999999.99995"), Money.INR, RoundingMode.DOWN)
                    .toBigDecimal()).hasToString("999999999999999.9999");
        }

        @Test
        void multiplication_ties_round_half_even() {
            // 0.0005 * 0.5 = 0.00025 -> 0.0002; 0.0007 * 0.5 = 0.00035 -> 0.0004
            assertThat(Money.inr("0.0005").times(new BigDecimal("0.5"), RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("0.0002");
            assertThat(Money.inr("0.0007").times(new BigDecimal("0.5"), RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("0.0004");
            assertThat(Money.inr("-0.0007").times(new BigDecimal("0.5"), RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("-0.0004");
        }

        @Test
        void division_ties_round_half_even() {
            // 0.0010 / 4 = 0.00025 -> 0.0002; 0.0014 / 4 = 0.00035 -> 0.0004; 0.0001 / 3 = 0.0000333.. -> 0.0000
            assertThat(Money.inr("0.0010").dividedBy(4, RoundingMode.HALF_EVEN).toBigDecimal()).hasToString("0.0002");
            assertThat(Money.inr("0.0014").dividedBy(4, RoundingMode.HALF_EVEN).toBigDecimal()).hasToString("0.0004");
            assertThat(Money.inr("0.0001").dividedBy(3, RoundingMode.HALF_EVEN).toBigDecimal()).hasToString("0.0000");
            assertThat(Money.inr("1").dividedBy(8, RoundingMode.HALF_EVEN).toBigDecimal()).hasToString("0.1250");
        }

        @Test
        void paise_rounding_ties_go_to_the_even_paisa_for_negative_amounts_too() {
            assertThat(Money.inr("0.125").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("0.12"));
            assertThat(Money.inr("0.135").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("0.14"));
            assertThat(Money.inr("-0.125").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("-0.12"));
            assertThat(Money.inr("-0.135").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("-0.14"));
            assertThat(Money.inr("0.1251").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("0.13"));
            // The result keeps four-decimal storage scale.
            assertThat(Money.inr("0.125").roundedToMinorUnit(RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("0.1200");
        }

        @Test
        void half_even_does_not_drift_when_many_ties_are_summed() {
            // Exact total: 0.005 + 0.015 + 0.025 + 0.035 = 0.080.
            // HALF_EVEN: 0.00 + 0.02 + 0.02 + 0.04 = 0.08 (no drift). HALF_UP: 0.01 + 0.02 + 0.03 + 0.04 = 0.10.
            List<Money> ties = List.of(Money.inr("0.005"), Money.inr("0.015"), Money.inr("0.025"), Money.inr("0.035"));
            Money halfEven = Money.sum(ties.stream()
                    .map(m -> m.roundedToMinorUnit(RoundingMode.HALF_EVEN)).toList(), Money.INR);
            Money halfUp = Money.sum(ties.stream()
                    .map(m -> m.roundedToMinorUnit(RoundingMode.HALF_UP)).toList(), Money.INR);

            assertThat(halfEven).isEqualTo(Money.inr("0.08"));
            assertThat(halfEven).isEqualTo(Money.sum(ties, Money.INR));
            assertThat(halfUp).isEqualTo(Money.inr("0.10"));
        }
    }

    @Nested
    class HashBasedCollections {

        @Test
        void hash_map_lookups_ignore_scale() {
            Map<Money, String> byAmount = new HashMap<>();
            byAmount.put(Money.of(new BigDecimal("1500.5"), Money.INR), "rent share");

            assertThat(byAmount.get(Money.of(new BigDecimal("1500.5000"), Money.INR))).isEqualTo("rent share");
            assertThat(byAmount.get(Money.inr("1500.50"))).isEqualTo("rent share");
            assertThat(byAmount.get(Money.of("1500.50", USD))).isNull();
            assertThat(byAmount.get(Money.inr("1500.51"))).isNull();
        }

        @Test
        void exponent_and_plain_forms_are_one_set_element() {
            Money exponent = Money.of(new BigDecimal("1.5E+3"), Money.INR);
            Money plain = Money.inr("1500.0000");

            assertThat(exponent).isEqualTo(plain);
            assertThat(exponent.hashCode()).isEqualTo(plain.hashCode());
            assertThat(new HashSet<>(List.of(exponent, plain, Money.inr("1500")))).hasSize(1);
            assertThat(exponent.toPlainString()).isEqualTo("1500.00");
        }

        @Test
        void every_representation_of_zero_has_one_hash() {
            Set<Money> zeros = new HashSet<>(List.of(
                    Money.zeroInr(),
                    Money.inr("0"),
                    Money.inr("-0.00"),
                    Money.of(new BigDecimal("0E-10"), Money.INR),
                    Money.of(new BigDecimal("0E+5"), Money.INR),
                    Money.inr("0.0001").minus(Money.inr("0.0001"))));

            assertThat(zeros).containsExactly(Money.zeroInr());
        }

        @Test
        void same_amount_in_two_currencies_is_two_set_elements() {
            assertThat(new HashSet<>(List.of(Money.inr("10"), Money.of("10.00", USD), Money.inr("10.0"))))
                    .hasSize(2);
        }

        @Test
        void sorted_sets_agree_with_equals() {
            TreeSet<Money> sorted = new TreeSet<>(List.of(Money.inr("10"), Money.inr("10.0"), Money.inr("10.0000"),
                    Money.inr("-0.0001"), Money.inr("9.9999")));

            assertThat(sorted).containsExactly(Money.inr("-0.0001"), Money.inr("9.9999"), Money.inr("10"));
        }
    }

    @Nested
    class Allocation {

        @Test
        void the_largest_whole_paise_amount_splits_exactly() {
            // 99,999,999,999,999,999 paise / 3 = 33,333,333,333,333,333 each, no remainder.
            List<Money> shares = Money.inr("999999999999999.99").allocate(3);

            assertThat(shares).containsExactly(Money.inr("333333333333333.33"), Money.inr("333333333333333.33"),
                    Money.inr("333333333333333.33"));
            assertThat(Money.sum(shares, Money.INR)).isEqualTo(Money.inr("999999999999999.99"));
        }

        @Test
        void huge_ratios_do_not_overflow() {
            // 3 paise in Long.MAX_VALUE : Long.MAX_VALUE -> floor(1.5) = 1 each, remainder 1 to the first share.
            assertThat(Money.inr("0.03").allocate(Long.MAX_VALUE, Long.MAX_VALUE))
                    .containsExactly(Money.inr("0.02"), Money.inr("0.01"));
            // 100 paise in Long.MAX_VALUE : 1 -> 99 and 0, remainder 1 to the first non-zero ratio.
            assertThat(Money.inr("1.00").allocate(Long.MAX_VALUE, 1L))
                    .containsExactly(Money.inr("1.00"), Money.inr("0.00"));
        }

        @Test
        void zero_ratios_get_nothing_even_when_they_come_first() {
            assertThat(Money.inr("1.00").allocate(0, 0, 5))
                    .containsExactly(Money.inr("0.00"), Money.inr("0.00"), Money.inr("1.00"));
            // 5 paise in 0:1:1 -> 0, 2, 2, remainder 1 skips the zero ratio and goes to the second share.
            assertThat(Money.inr("0.05").allocate(0, 1, 1))
                    .containsExactly(Money.inr("0.00"), Money.inr("0.03"), Money.inr("0.02"));
        }

        @Test
        void negative_amounts_with_zero_ratios_mirror_the_positive_split() {
            List<Money> shares = Money.inr("-0.05").allocate(0, 1, 1);

            assertThat(shares).containsExactly(Money.inr("0.00"), Money.inr("-0.03"), Money.inr("-0.02"));
            assertThat(Money.sum(shares, Money.INR)).isEqualTo(Money.inr("-0.05"));
        }

        @Test
        void more_parts_than_paise_gives_zero_shares_at_the_end() {
            assertThat(Money.inr("0.02").allocate(5)).containsExactly(Money.inr("0.01"), Money.inr("0.01"),
                    Money.zeroInr(), Money.zeroInr(), Money.zeroInr());
        }

        @Test
        void zero_splits_into_zeros() {
            assertThat(Money.zeroInr().allocate(3)).containsExactly(Money.zeroInr(), Money.zeroInr(), Money.zeroInr());
        }

        @Test
        void allocation_uses_the_currencys_minor_unit() {
            // JPY has no minor unit: 100 yen / 3 = 34, 33, 33.
            assertThat(Money.of("100", JPY).allocate(3))
                    .containsExactly(Money.of("34", JPY), Money.of("33", JPY), Money.of("33", JPY));
            assertThatThrownBy(() -> Money.of("100.5", JPY).allocate(2)).isInstanceOf(IllegalArgumentException.class);
            // KWD has three: 1.000 / 3 = 0.334, 0.333, 0.333.
            assertThat(Money.of("1.000", KWD).allocate(3))
                    .containsExactly(Money.of("0.334", KWD), Money.of("0.333", KWD), Money.of("0.333", KWD));
        }

        @Test
        void sub_paisa_amounts_can_be_allocated_after_explicit_rounding() {
            Money odd = Money.inr("10.005");
            assertThatThrownBy(() -> odd.allocate(2)).isInstanceOf(IllegalArgumentException.class);
            // HALF_EVEN: 10.005 -> 10.00 -> 5.00 + 5.00
            assertThat(odd.roundedToMinorUnit(RoundingMode.HALF_EVEN).allocate(2))
                    .containsExactly(Money.inr("5.00"), Money.inr("5.00"));
        }

        @Test
        void missing_or_empty_ratios_are_rejected() {
            assertThatThrownBy(() -> Money.inr("1").allocate((long[]) null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> Money.inr("1").allocate(new long[0])).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("1").allocate(-3)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void allocation_results_are_unmodifiable() {
            List<Money> shares = Money.inr("1.00").allocate(2);
            assertThatThrownBy(() -> shares.add(Money.inr("1"))).isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Nested
    class Numeric19x4Range {

        @Test
        void integer_multiplication_past_the_limit_fails() {
            assertThat(Money.inr("499999999999999.9999").times(2)).isEqualTo(Money.inr("999999999999999.9998"));
            assertThatThrownBy(() -> Money.inr("500000000000000").times(2)).isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.inr("500000000000000").times(-2)).isInstanceOf(ArithmeticException.class);
        }

        @Test
        void subtraction_past_the_negative_limit_fails() {
            Money mostNegative = Money.inr("-999999999999999.9999");
            assertThat(mostNegative.negate()).isEqualTo(Money.inr("999999999999999.9999"));
            assertThat(mostNegative.abs()).isEqualTo(Money.inr("999999999999999.9999"));
            assertThatThrownBy(() -> mostNegative.minus(Money.inr("0.0001"))).isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.inr("-1000000000000000")).isInstanceOf(ArithmeticException.class);
        }

        @Test
        void fractional_multiplication_and_division_past_the_limit_fail() {
            assertThatThrownBy(() -> Money.inr("999999999999999.9999")
                    .times(new BigDecimal("1.0000001"), RoundingMode.HALF_EVEN)).isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.inr("600000000000000")
                    .dividedBy(new BigDecimal("0.5"), RoundingMode.HALF_EVEN)).isInstanceOf(ArithmeticException.class);
        }

        @Test
        void minor_unit_factory_respects_the_limit() {
            assertThat(Money.ofMinor(99_999_999_999_999_999L, Money.INR)).isEqualTo(Money.inr("999999999999999.99"));
            // Long.MAX_VALUE paise is 92,233,720,368,547,758.07 rupees.
            assertThatThrownBy(() -> Money.ofMinor(Long.MAX_VALUE, Money.INR)).isInstanceOf(ArithmeticException.class);
        }

        @Test
        void summing_past_the_limit_fails() {
            assertThatThrownBy(() -> Money.sum(List.of(Money.inr("600000000000000"), Money.inr("400000000000000")),
                    Money.INR)).isInstanceOf(ArithmeticException.class);
            assertThat(Money.sum(List.of(Money.inr("600000000000000"), Money.inr("399999999999999.9999")), Money.INR))
                    .isEqualTo(Money.inr("999999999999999.9999"));
        }

        @Test
        void extremes_print_losslessly() {
            assertThat(Money.inr("999999999999999.9999").toPlainString()).isEqualTo("999999999999999.9999");
            assertThat(Money.inr("-0.0001").toPlainString()).isEqualTo("-0.0001");
        }
    }

    @Nested
    class CurrencyChecks {

        private final Money inr = Money.inr("10.00");
        private final Money usd = Money.of("10.00", USD);

        @Test
        void every_arithmetic_and_comparison_operation_rejects_another_currency() {
            assertThatThrownBy(() -> inr.plus(usd)).isInstanceOf(CurrencyMismatchException.class)
                    .hasMessage("Currency mismatch: INR vs USD.");
            assertThatThrownBy(() -> inr.minus(usd)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> inr.compareTo(usd)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> inr.isGreaterThan(usd)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> inr.isGreaterThanOrEqualTo(usd)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> inr.isLessThan(usd)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> inr.isLessThanOrEqualTo(usd)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> usd.plus(inr)).hasMessage("Currency mismatch: USD vs INR.");
        }

        @Test
        void sum_rejects_items_in_another_currency_than_requested() {
            assertThatThrownBy(() -> Money.sum(List.of(usd), Money.INR)).isInstanceOf(CurrencyMismatchException.class);
            assertThatThrownBy(() -> Money.sum(List.of(inr, usd), Money.INR))
                    .isInstanceOf(CurrencyMismatchException.class);
        }

        @Test
        void equals_never_throws_across_currencies() {
            assertThat(inr.equals(usd)).isFalse();
            assertThat(inr.equals("10.00")).isFalse();
            assertThat(inr.equals(null)).isFalse();
        }

        @Test
        void single_currency_operations_keep_the_currency() {
            assertThat(usd.times(3).currency()).isEqualTo(USD);
            assertThat(usd.negate().currency()).isEqualTo(USD);
            assertThat(usd.dividedBy(3, RoundingMode.HALF_EVEN)).isEqualTo(Money.of("3.3333", USD));
            assertThat(usd.times(new BigDecimal("0.18"), RoundingMode.HALF_EVEN)).isEqualTo(Money.of("1.80", USD));
            assertThat(Money.zero(USD).currency()).isEqualTo(USD);
        }

        @Test
        void null_operands_are_rejected() {
            assertThatThrownBy(() -> inr.plus(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> inr.compareTo(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> Money.of((String) null, Money.INR)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> Money.of("1", null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> Money.zero(null)).isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    class Parsing {

        @Test
        void surrounding_whitespace_is_ignored_but_other_text_is_not() {
            assertThat(Money.inr(" 10.50 ")).isEqualTo(Money.inr("10.50"));
            assertThatThrownBy(() -> Money.inr("")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("1,000.00")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("NaN")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("Rs 10")).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void exactly_four_significant_decimals_parse_and_a_fifth_non_zero_one_does_not() {
            assertThat(Money.inr("0.0001").toBigDecimal()).hasToString("0.0001");
            assertThat(Money.inr("0.00010").toBigDecimal()).hasToString("0.0001");
            assertThatThrownBy(() -> Money.inr("0.00001")).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
