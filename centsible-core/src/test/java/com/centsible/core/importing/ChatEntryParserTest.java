package com.centsible.core.importing;

import com.centsible.core.importing.ChatEntryParser.ChatEntry;
import com.centsible.core.importing.ChatEntryParser.UnparseableEntryException;
import com.centsible.core.money.Money;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatEntryParserTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 3, 15);

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            spent 60 on auto                              | DEBIT  | 60.00      | auto              | 2026-03-15
            paid 1,200 for groceries yesterday            | DEBIT  | 1200.00    | groceries         | 2026-03-14
            got salary 85000                              | CREDIT | 85000.00   | salary            | 2026-03-15
            received ₹500 from rahul on 03/03/2026        | CREDIT | 500.00     | rahul             | 2026-03-03
            Spent Rs. 250.50 at Starbucks today.          | DEBIT  | 250.50     | starbucks         | 2026-03-15
            spent rs60 on chai                            | DEBIT  | 60.00      | chai              | 2026-03-15
            paid INR 1,00,000 for laptop                  | DEBIT  | 100000.00  | laptop            | 2026-03-15
            paid 100,000 for sofa                         | DEBIT  | 100000.00  | sofa              | 2026-03-15
            spent 60 rs on auto day before yesterday      | DEBIT  | 60.00      | auto              | 2026-03-13
            yesterday paid 99 for spotify                 | DEBIT  | 99.00      | spotify           | 2026-03-14
            paid rent 22,000 on 2026-03-05                | DEBIT  | 22000.00   | rent              | 2026-03-05
            got refund 120 from swiggy                    | CREDIT | 120.00     | refund from swiggy| 2026-03-15
            earned 1500/- for freelance work              | CREDIT | 1500.00    | freelance work    | 2026-03-15
            """)
    void understands_supported_phrases(String text, TransactionDirection direction, String amount,
                                       String description, LocalDate date) {
        ChatEntry entry = ChatEntryParser.parse(text, TODAY);

        assertThat(entry).isEqualTo(new ChatEntry(direction, Money.inr(amount), description.strip(), date));
    }

    @ParameterizedTest(name = "[{0}]")
    @CsvSource(delimiter = '|', textBlock = """
            ''                                   | Type something
            hello there                            | Start with what happened
            spent on auto                          | Include the amount
            spent 60                               | Say what it was for
            spent 1,2,3 on auto                    | Could not read the amount
            spent 0 on auto                        | Could not read the amount
            spent 12.345 on auto                   | Could not read the amount
            spent -5 on auto                       | Could not understand
            spent 1000000000000 on yacht           | Could not read the amount
            spent 60 on auto and ₹40 on chai       | one transaction at a time
            spent 60 on auto on 31/02/2026         | date is not valid
            spent 60 on auto on 2026-03-16         | in the future
            yesterday spent 60 on auto today       | date only once
            bought 2 samosas 40 rupees             | more than one number
            """)
    void rejects_unclear_input_with_a_clear_message(String text, String expectedMessage) {
        assertThatThrownBy(() -> ChatEntryParser.parse(text, TODAY))
                .isInstanceOf(UnparseableEntryException.class)
                .hasMessageContaining(expectedMessage);
    }

    @org.junit.jupiter.api.Test
    void rejects_overlong_input() {
        assertThatThrownBy(() -> ChatEntryParser.parse("spent 60 on " + "a".repeat(250), TODAY))
                .isInstanceOf(UnparseableEntryException.class);
        assertThatThrownBy(() -> ChatEntryParser.parse("spent 60 on " + "a".repeat(120), TODAY))
                .isInstanceOf(UnparseableEntryException.class).hasMessageContaining("description");
    }
}
