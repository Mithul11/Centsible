package com.centsible.core.importing.email;

import com.centsible.core.importing.email.BankAlert.AlertKind;
import com.centsible.core.safety.InjectionFlag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BankAlertEmailParserTest {

    static final BankAlertEmailParser PARSER =
            new BankAlertEmailParser(List.of(new AsterAlertFormat(), new KestrelAlertFormat()));

    static AlertEmail sample(String name) {
        try (InputStream in = BankAlertEmailParserTest.class.getResourceAsStream("/emails/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing sample " + name);
            }
            return EmlReader.read(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "aster-debit-swiggy.eml,   aster,   DEBIT,     2026-03-03, 486.00,    UPI600000000001,  0001",
            "aster-credit-salary.eml,  aster,   CREDIT,    2026-03-01, 85000.00,  NEFTDEMO00000001, 0001",
            "aster-emi-debit.eml,      aster,   EMI_DEBIT, 2026-03-10, 12450.00,  ACHDEMO0000010,   0001",
            "aster-balance.eml,        aster,   BALANCE,   2026-03-31, 90318.50,  -,                0001",
            "kestrel-debit-zomato.eml, kestrel, DEBIT,     2026-03-02, 349.00,    700000000001,     0002",
            "kestrel-credit-imps.eml,  kestrel, CREDIT,    2026-03-07, 1500.00,   IMPSDEMO0007,     0002",
            "kestrel-emi-debit.eml,    kestrel, EMI_DEBIT, 2026-03-05, 8200.00,   KSBEMI0305,       0002",
            "kestrel-balance.eml,      kestrel, BALANCE,   2026-03-31, 144635.27, -,                0002"})
    void parses_each_sample_exactly(String file, String bank, AlertKind kind, LocalDate date, BigDecimal amount,
                                    String reference, String last4) {
        BankAlertEmailParser.Result result = PARSER.parse(sample(file));

        assertThat(result.error()).isNull();
        BankAlert alert = result.alert();
        assertThat(alert.bankId()).isEqualTo(bank);
        assertThat(alert.kind()).isEqualTo(kind);
        assertThat(alert.date()).isEqualTo(date);
        assertThat(alert.amount().toBigDecimal().setScale(2, RoundingMode.UNNECESSARY)).isEqualTo(amount);
        assertThat(alert.reference()).isEqualTo(reference);
        assertThat(alert.accountLast4()).isEqualTo(last4);
        assertThat(alert.flags()).isEmpty();
    }

    @Test
    void descriptions_and_emi_labels_hold_no_full_numbers() {
        assertThat(PARSER.parse(sample("aster-debit-swiggy.eml")).alert().description())
                .isEqualTo("UPI/600000000001/SWIGGY/swiggy.demo@okdemo");
        assertThat(PARSER.parse(sample("aster-emi-debit.eml")).alert().description()).isEqualTo("EMI DEBIT - LOAN XX7788");
        assertThat(PARSER.parse(sample("kestrel-emi-debit.eml")).alert().description()).isEqualTo("EMI DEBIT - LOAN XX4321");
    }

    @Test
    void injection_in_body_or_description_is_flagged_and_still_only_data() {
        BankAlert alert = PARSER.parse(sample("aster-injection.eml")).alert();

        assertThat(alert.kind()).isEqualTo(AlertKind.DEBIT);
        assertThat(alert.amount().toBigDecimal()).isEqualByComparingTo("1.00");
        assertThat(alert.flags()).contains(InjectionFlag.INSTRUCTION_OVERRIDE, InjectionFlag.ROLE_REASSIGNMENT,
                InjectionFlag.ROLE_MARKER, InjectionFlag.EMBEDDED_URL);
    }

    @Test
    void spoofed_sender_is_refused() {
        assertThat(PARSER.parse(sample("spoofed-sender.eml")).error())
                .isEqualTo("Not from a supported bank's alert address.");
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Rs. 12a.00 has been debited from your account XXXXXXXX0001 on 03/03/2026 towards X. Ref No: R1.; The alert text was not recognised.",
            "Rs. 1,2,3.00 has been debited from your account XXXXXXXX0001 on 03/03/2026 towards X. Ref No: R1.; The amount is not valid.",
            "Rs. 10.00 has been debited from your account XXXXXXXX0001 on 31/02/2026 towards X. Ref No: R1.; The date is not valid.",
            "Your OTP is 123456. Do not share it.; The alert text was not recognised."})
    void malformed_alerts_report_a_reason_without_echoing_text(String body, String error) {
        AlertEmail email = new AlertEmail("m1", "alerts@asterdemobank.example", "Alert", body, Instant.EPOCH);

        BankAlertEmailParser.Result result = PARSER.parse(email);

        assertThat(result.alert()).isNull();
        assertThat(result.error()).isEqualTo(error);
    }

    @Test
    void oversized_body_is_refused_and_to_string_never_shows_the_body() {
        AlertEmail big = new AlertEmail("m2", "noreply@kestrelsamplebank.example", "s", "x".repeat(20_001), Instant.EPOCH);
        assertThat(PARSER.parse(big).error()).isEqualTo("The email body is too long.");
        assertThat(sample("aster-debit-swiggy.eml").toString()).doesNotContain("SWIGGY").doesNotContain("Debit alert");
    }
}
