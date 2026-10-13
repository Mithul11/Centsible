package com.centsible.core.money;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    private static final Currency USD = Currency.getInstance("USD");

    @Nested
    class Creation {

        @Test
        void stores_every_amount_at_four_decimal_places() {
            assertThat(Money.inr("10").toBigDecimal()).isEqualByComparingTo("10").hasToString("10.0000");
            assertThat(Money.inr("10.5").toBigDecimal()).hasToString("10.5000");
            assertThat(Money.inr("0.0001").toBigDecimal()).hasToString("0.0001");
        }

        @Test
        void accepts_trailing_zeros_beyond_four_places() {
            assertThat(Money.inr("1.230000").toBigDecimal()).hasToString("1.2300");
        }

        @Test
        void rejects_a_fifth_significant_decimal_place_without_a_rounding_mode() {
            assertThatThrownBy(() -> Money.inr("1.00005"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("RoundingMode");
        }

        @Test
        void rounds_half_even_when_asked() {
            // 1.00005 is exactly halfway; HALF_EVEN keeps the even digit 0 -> 1.0000.
            assertThat(Money.of(new BigDecimal("1.00005"), Money.INR, RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("1.0000");
            // 1.00015 is halfway; the even neighbour is 1.0002.
            assertThat(Money.of(new BigDecimal("1.00015"), Money.INR, RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("1.0002");
            assertThat(Money.of(new BigDecimal("1.00005"), Money.INR, RoundingMode.HALF_UP).toBigDecimal())
                    .hasToString("1.0001");
            assertThat(Money.of(new BigDecimal("-1.00015"), Money.INR, RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("-1.0002");
        }

        @Test
        void minor_units_are_paise_for_inr() {
            assertThat(Money.ofMinor(1050, Money.INR)).isEqualTo(Money.inr("10.50"));
            assertThat(Money.ofMinor(-1, Money.INR)).isEqualTo(Money.inr("-0.01"));
        }

        @Test
        void rejects_amounts_that_do_not_fit_numeric_19_4() {
            assertThat(Money.inr("999999999999999.9999").toBigDecimal()).hasToString("999999999999999.9999");
            assertThatThrownBy(() -> Money.inr("1000000000000000"))
                    .isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.inr("999999999999999.9999").plus(Money.inr("0.0001")))
                    .isInstanceOf(ArithmeticException.class);
        }

        @Test
        void rejects_non_numeric_text() {
            assertThatThrownBy(() -> Money.inr("12,50")).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void zero_is_zero() {
            assertThat(Money.zeroInr().isZero()).isTrue();
            assertThat(Money.zeroInr()).isEqualTo(Money.inr("0.00")).isEqualTo(Money.inr("-0"));
        }
    }

    @Nested
    class Equality {

        @Test
        void scale_does_not_affect_equality_or_hash_code() {
            Money a = Money.of(new BigDecimal("10.0"), Money.INR);
            Money b = Money.of(new BigDecimal("10.00"), Money.INR);
            Money c = Money.of(new BigDecimal("10"), Money.INR);

            assertThat(a).isEqualTo(b).isEqualTo(c);
            assertThat(a.hashCode()).isEqualTo(b.hashCode()).isEqualTo(c.hashCode());
            assertThat(a.compareTo(b)).isZero();
            Set<Money> set = new HashSet<>(List.of(a, b, c));
            assertThat(set).hasSize(1);
        }

        @Test
        void different_currency_is_not_equal() {
            assertThat(Money.of("10", Money.INR)).isNotEqualTo(Money.of("10", USD));
        }

        @Test
        void comparing_across_currencies_fails() {
            assertThatThrownBy(() -> Money.of("10", Money.INR).compareTo(Money.of("10", USD)))
                    .isInstanceOf(CurrencyMismatchException.class)
                    .hasMessage("Currency mismatch: INR vs USD.");
        }

        @Test
        void comparisons() {
            Money ten = Money.inr("10.00");
            Money tenAndAPaisa = Money.inr("10.01");
            assertThat(tenAndAPaisa.isGreaterThan(ten)).isTrue();
            assertThat(ten.isLessThan(tenAndAPaisa)).isTrue();
            assertThat(ten.isGreaterThanOrEqualTo(Money.inr("10.0"))).isTrue();
            assertThat(ten.isLessThanOrEqualTo(Money.inr("10"))).isTrue();
            assertThat(Money.inr("-0.0001").isNegative()).isTrue();
            assertThat(Money.inr("0.0001").isPositive()).isTrue();
        }
    }

    @Nested
    class Arithmetic {

        @Test
        void adds_and_subtracts_exactly() {
            assertThat(Money.inr("0.10").plus(Money.inr("0.20"))).isEqualTo(Money.inr("0.30"));
            assertThat(Money.inr("100.00").minus(Money.inr("100.0001"))).isEqualTo(Money.inr("-0.0001"));
        }

        @Test
        void negative_amounts() {
            Money debt = Money.inr("-2500.75");
            assertThat(debt.negate()).isEqualTo(Money.inr("2500.75"));
            assertThat(debt.abs()).isEqualTo(Money.inr("2500.75"));
            assertThat(debt.plus(Money.inr("2500.75")).isZero()).isTrue();
            assertThat(debt.signum()).isEqualTo(-1);
        }

        @Test
        void refuses_to_mix_currencies() {
            assertThatThrownBy(() -> Money.inr("1").plus(Money.of("1", USD)))
                    .isInstanceOf(CurrencyMismatchException.class);
        }

        @Test
        void integer_multiplication_is_exact() {
            assertThat(Money.inr("333.3333").times(3)).isEqualTo(Money.inr("999.9999"));
        }

        @Test
        void fractional_multiplication_rounds_with_the_given_mode() {
            // 1000.00 * 0.00875 = 8.75 exactly.
            assertThat(Money.inr("1000.00").times(new BigDecimal("0.00875"), RoundingMode.HALF_EVEN))
                    .isEqualTo(Money.inr("8.75"));
            // 10.0001 * 0.5 = 5.00005 -> HALF_EVEN -> 5.0000 (0 is even); HALF_UP -> 5.0001.
            assertThat(Money.inr("10.0001").times(new BigDecimal("0.5"), RoundingMode.HALF_EVEN).toBigDecimal())
                    .hasToString("5.0000");
            assertThat(Money.inr("10.0001").times(new BigDecimal("0.5"), RoundingMode.HALF_UP).toBigDecimal())
                    .hasToString("5.0001");
        }

        @Test
        void division_takes_scale_four_and_the_given_rounding() {
            // 100 / 3 = 33.33333... -> 33.3333
            assertThat(Money.inr("100").dividedBy(3, RoundingMode.HALF_EVEN).toBigDecimal()).hasToString("33.3333");
            // 200 / 3 = 66.66666... -> 66.6667
            assertThat(Money.inr("200").dividedBy(3, RoundingMode.HALF_EVEN).toBigDecimal()).hasToString("66.6667");
            // 0.0001 / 2 = 0.00005 -> HALF_EVEN -> 0.0000
            assertThat(Money.inr("0.0001").dividedBy(2, RoundingMode.HALF_EVEN).isZero()).isTrue();
            // 0.0003 / 2 = 0.00015 -> HALF_EVEN -> 0.0002
            assertThat(Money.inr("0.0003").dividedBy(2, RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("0.0002"));
            assertThat(Money.inr("-100").dividedBy(new BigDecimal("8"), RoundingMode.HALF_EVEN))
                    .isEqualTo(Money.inr("-12.50"));
        }

        @Test
        void division_by_zero_fails() {
            assertThatThrownBy(() -> Money.inr("1").dividedBy(0, RoundingMode.HALF_EVEN))
                    .isInstanceOf(ArithmeticException.class);
        }

        @Test
        void rounds_to_paise() {
            assertThat(Money.inr("10.005").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("10.00"));
            assertThat(Money.inr("10.015").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("10.02"));
            assertThat(Money.inr("10.0051").roundedToMinorUnit(RoundingMode.HALF_EVEN)).isEqualTo(Money.inr("10.01"));
        }

        @Test
        void sums_a_list() {
            assertThat(Money.sum(List.of(Money.inr("1.10"), Money.inr("2.20"), Money.inr("-0.30")), Money.INR))
                    .isEqualTo(Money.inr("3.00"));
            assertThat(Money.sum(List.of(), Money.INR)).isEqualTo(Money.zeroInr());
        }
    }

    @Nested
    class Allocation {

        @Test
        void splits_evenly_with_the_remainder_on_the_first_shares() {
            // 100.00 INR = 10000 paise. 10000 / 3 = 3333 rem 1 -> first share gets the extra paisa.
            List<Money> shares = Money.inr("100.00").allocate(3);
            assertThat(shares).containsExactly(Money.inr("33.34"), Money.inr("33.33"), Money.inr("33.33"));
            assertThat(Money.sum(shares, Money.INR)).isEqualTo(Money.inr("100.00"));
        }

        @Test
        void remainder_of_two_goes_to_the_first_two_shares() {
            // 0.05 = 5 paise / 3 = 1 rem 2.
            assertThat(Money.inr("0.05").allocate(3))
                    .containsExactly(Money.inr("0.02"), Money.inr("0.02"), Money.inr("0.01"));
        }

        @Test
        void splits_by_ratio() {
            // 1000.00 in 1:2:2 -> 100000 paise: 20000, 40000, 40000 exact.
            assertThat(Money.inr("1000.00").allocate(1, 2, 2))
                    .containsExactly(Money.inr("200.00"), Money.inr("400.00"), Money.inr("400.00"));
            // 0.10 in 7:3 -> 10 paise: 7, 3.
            assertThat(Money.inr("0.10").allocate(7, 3)).containsExactly(Money.inr("0.07"), Money.inr("0.03"));
            // 10.00 in 1:1:1:0 -> 1000 paise: 333,333,333,0 rem 1 -> first share.
            assertThat(Money.inr("10.00").allocate(1, 1, 1, 0))
                    .containsExactly(Money.inr("3.34"), Money.inr("3.33"), Money.inr("3.33"), Money.inr("0.00"));
        }

        @Test
        void zero_ratio_shares_never_receive_remainder() {
            // 0.01 in 0:1 -> the single paisa goes to the second share.
            assertThat(Money.inr("0.01").allocate(0, 1)).containsExactly(Money.inr("0.00"), Money.inr("0.01"));
        }

        @Test
        void splits_negative_amounts_symmetrically() {
            assertThat(Money.inr("-100.00").allocate(3))
                    .containsExactly(Money.inr("-33.34"), Money.inr("-33.33"), Money.inr("-33.33"));
        }

        @Test
        void requires_whole_paise() {
            assertThatThrownBy(() -> Money.inr("10.0001").allocate(2))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejects_bad_ratios() {
            assertThatThrownBy(() -> Money.inr("1").allocate(0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("1").allocate(0L, 0L)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.inr("1").allocate(1L, -1L)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Formatting {

        @Test
        void plain_string_is_lossless_with_at_least_paise() {
            assertThat(Money.inr("10").toPlainString()).isEqualTo("10.00");
            assertThat(Money.inr("10.5").toPlainString()).isEqualTo("10.50");
            assertThat(Money.inr("0.3333").toPlainString()).isEqualTo("0.3333");
            assertThat(Money.inr("1234567.891").toPlainString()).isEqualTo("1234567.891");
            assertThat(Money.inr("-5").toPlainString()).isEqualTo("-5.00");
            assertThat(Money.inr("100000000").toPlainString()).isEqualTo("100000000.00");
        }

        @Test
        void to_string_shows_the_currency() {
            assertThat(Money.inr("42.1")).hasToString("INR 42.10");
        }
    }
}
