package com.centsible.core.importing;

import com.centsible.core.importing.ChatEntryParser.ChatEntry;
import com.centsible.core.importing.ChatEntryParser.UnparseableEntryException;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Chat phrases at the edges: relative dates across month, year and leap-day boundaries, absolute dates that do not
 * exist, rupee spellings, length limits, and phrases that are ambiguous and must be refused rather than guessed.
 */
class ChatEntryParserEdgeCaseTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 15);

    @ParameterizedTest(name = "{1}: {0}")
    @CsvSource(delimiter = '|', textBlock = """
            spent 60 on auto yesterday               | 2026-03-01 | 2026-02-28
            spent 60 on auto day before yesterday    | 2026-03-01 | 2026-02-27
            spent 60 on auto yesterday               | 2024-03-01 | 2024-02-29
            spent 60 on auto day before yesterday    | 2024-03-01 | 2024-02-28
            spent 60 on auto yesterday               | 2026-01-01 | 2025-12-31
            today, spent 60 on auto                  | 2026-01-01 | 2026-01-01
            spent 60 on auto on 29/02/2024           | 2024-03-01 | 2024-02-29
            spent 60 on auto on 1/3/2026             | 2026-03-15 | 2026-03-01
            spent 60 on auto on 2025-12-31           | 2026-01-01 | 2025-12-31
            spent 60 on auto on 15/03/2026           | 2026-03-15 | 2026-03-15
            """)
    void relative_and_absolute_dates_cross_month_year_and_leap_boundaries(String text, LocalDate today,
                                                                         LocalDate expected) {
        assertThat(ChatEntryParser.parse(text, today).date()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"spent 60 on auto on 29/02/2026", "spent 60 on auto on 2026-02-29",
            "spent 60 on auto on 31/04/2026", "spent 60 on auto on 32/01/2026", "spent 60 on auto on 2026-13-01",
            "spent 60 on auto on 00/03/2026"})
    void dates_that_do_not_exist_are_refused(String text) {
        assertThatThrownBy(() -> ChatEntryParser.parse(text, TODAY))
                .isInstanceOf(UnparseableEntryException.class)
                .hasMessage("The date is not valid. Use yyyy-mm-dd or dd/mm/yyyy.");
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"spent 60 on auto on 03/03/26", "spent 60 on auto on 2026-3-1", "spent 60 on auto on 3 march"})
    void two_digit_years_and_other_date_spellings_are_refused_not_guessed(String text) {
        assertThatThrownBy(() -> ChatEntryParser.parse(text, TODAY)).isInstanceOf(UnparseableEntryException.class);
    }

    @Test
    void a_date_after_today_is_refused_even_across_a_year_boundary() {
        assertThatThrownBy(() -> ChatEntryParser.parse("spent 60 on auto on 2026-01-01", LocalDate.of(2025, 12, 31)))
                .isInstanceOf(UnparseableEntryException.class).hasMessage("The date is in the future.");
    }

    /**
     * BUG: "tomorrow" is not a recognised date word, so it silently becomes part of the description and the entry is
     * dated today. An explicit future date is refused ({@link #a_date_after_today_is_refused_even_across_a_year_boundary}),
     * so the word form should be refused too instead of being recorded on the wrong day.
     */
    @Test
    void an_unsupported_relative_date_word_is_refused_rather_than_dated_today() {
        assertThatThrownBy(() -> ChatEntryParser.parse("spent 60 on auto tomorrow", TODAY))
                .isInstanceOf(UnparseableEntryException.class);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            paid ₹1,00,000.50 for laptop          | 100000.50
            spent ₹ 60 on auto                    | 60.00
            spent Rs.60 on auto                   | 60.00
            spent 60.5 on tea                     | 60.50
            spent 60.00 rupees on auto            | 60.00
            paid INR 999999999999.99 for house    | 999999999999.99
            paid 1,00,00,000 for flat             | 10000000.00
            '  SPENT   60   ON   AUTO!!  '        | 60.00
            """)
    void rupee_spellings_give_exact_amounts(String text, String expected) {
        ChatEntry entry = ChatEntryParser.parse(text, TODAY);

        assertThat(entry.amount().toBigDecimal()).isEqualByComparingTo(new BigDecimal(expected));
        assertThat(entry.amount().currency()).isEqualTo(Money.INR);
        assertThat(entry.direction()).isEqualTo(TransactionDirection.DEBIT);
    }

    @ParameterizedTest(name = "[{0}] -> {1}")
    @CsvSource(delimiter = '|', textBlock = """
            spent 60.001 on tea                 | Could not read the amount
            spent 0.00 on tea                   | Could not read the amount
            spent 10,00,00,00,00,000 on yacht   | Could not read the amount
            spent 60 or 70 on auto              | more than one number
            spent 60 on auto and 40 on chai     | more than one number
            paid 60 to 7eleven                  | more than one number
            spent 60 on auto and rs 40 on chai  | one transaction at a time
            got 500                             | Say what it was for
            transferred 500 to savings          | Start with what happened
            spent sixty on auto                 | Include the amount
            """)
    void ambiguous_or_malformed_phrases_are_refused_with_a_hint(String text, String expectedMessage) {
        assertThatThrownBy(() -> ChatEntryParser.parse(text, TODAY))
                .isInstanceOf(UnparseableEntryException.class)
                .hasMessageContaining(expectedMessage);
    }

    @Test
    void description_length_limit_is_exact() {
        String hundred = "a".repeat(ChatEntryParser.MAX_DESCRIPTION_LENGTH);

        assertThat(ChatEntryParser.parse("spent 60 on " + hundred, TODAY).description()).isEqualTo(hundred);
        assertThatThrownBy(() -> ChatEntryParser.parse("spent 60 on " + hundred + "a", TODAY))
                .isInstanceOf(UnparseableEntryException.class).hasMessageContaining("description");
    }

    @Test
    void input_length_limit_is_exact() {
        String phrase = "spent 60 on auto";
        String atLimit = phrase + " ".repeat(ImportLimits.MAX_CHAT_LENGTH - phrase.length());

        assertThat(ChatEntryParser.parse(atLimit, TODAY).description()).isEqualTo("auto");
        assertThatThrownBy(() -> ChatEntryParser.parse(atLimit + " ", TODAY))
                .isInstanceOf(UnparseableEntryException.class)
                .hasMessageContaining("under " + ImportLimits.MAX_CHAT_LENGTH + " characters");
    }
}
