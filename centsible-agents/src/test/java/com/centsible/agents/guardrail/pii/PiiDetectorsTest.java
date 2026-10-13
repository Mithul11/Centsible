package com.centsible.agents.guardrail.pii;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Each detector on its own, with exact matched spans. All identifiers are fake. */
class PiiDetectorsTest {

    private static List<String> found(PiiDetector detector, String text) {
        return detector.find(text).stream().map(f -> f.value(text)).toList();
    }

    @Nested
    class Cards {
        private final CardNumberDetector detector = new CardNumberDetector();

        @Test
        void findsLuhnValidCardsContiguousSpacedAndDashed() {
            String card = FakePii.card16();
            assertThat(found(detector, "card " + card + " used")).containsExactly(card);
            assertThat(found(detector, "card " + FakePii.grouped(card, " ") + " used"))
                    .containsExactly(FakePii.grouped(card, " "));
            assertThat(found(detector, "card " + FakePii.grouped(card, "-") + ".")
            ).containsExactly(FakePii.grouped(card, "-"));
        }

        @Test
        void findsAmexStyleAndNineteenDigitCards() {
            String amex = FakePii.luhnValid("37828224631000");
            String amexGrouped = amex.substring(0, 4) + " " + amex.substring(4, 10) + " " + amex.substring(10);
            assertThat(found(detector, "amex " + amexGrouped)).containsExactly(amexGrouped);
            String nineteen = FakePii.luhnValid("622126000000000000");
            assertThat(found(detector, nineteen)).containsExactly(nineteen);
        }

        @Test
        void ignoresLuhnInvalidSixteenDigits() {
            String invalid = FakePii.luhnInvalid("400000123456789");
            assertThat(found(detector, "card " + invalid)).isEmpty();
            assertThat(found(detector, "card " + FakePii.grouped(invalid, " "))).isEmpty();
        }

        @Test
        void ignoresTooShortTooLongAndAmounts() {
            assertThat(found(detector, FakePii.luhnValid("40000012345"))).isEmpty(); // 12 digits
            assertThat(found(detector, FakePii.luhnValid("40000012345678901234"))).isEmpty(); // 21 digits
            assertThat(found(detector, "₹" + FakePii.card16())).isEmpty();
            assertThat(found(detector, FakePii.card16() + ".50")).isEmpty();
        }
    }

    @Nested
    class Aadhaar {
        private final AadhaarDetector detector = new AadhaarDetector();

        @Test
        void findsVerhoeffValidPlainAndGrouped() {
            String aadhaar = FakePii.aadhaar();
            assertThat(found(detector, "UID " + aadhaar)).containsExactly(aadhaar);
            String spaced = FakePii.grouped(aadhaar, " ");
            assertThat(found(detector, "UID " + spaced + ".")).containsExactly(spaced);
            String dashed = FakePii.grouped(aadhaar, "-");
            assertThat(found(detector, dashed)).containsExactly(dashed);
        }

        @Test
        void ignoresVerhoeffInvalidAndLeadingZeroOrOne() {
            assertThat(found(detector, FakePii.verhoeffInvalid("23456789012"))).isEmpty();
            assertThat(found(detector, FakePii.verhoeffValid("13456789012"))).isEmpty();
            assertThat(found(detector, FakePii.verhoeffValid("03456789012"))).isEmpty();
        }

        @Test
        void ignoresMixedSeparatorsAndLongerRuns() {
            String a = FakePii.aadhaar();
            String mixed = a.substring(0, 4) + " " + a.substring(4, 8) + "-" + a.substring(8);
            assertThat(found(detector, mixed)).isEmpty();
            assertThat(found(detector, a + "7")).isEmpty();
        }
    }

    @Nested
    class Pan {
        private final PanDetector detector = new PanDetector();

        @Test
        void findsPanWithValidHolderCodeInAnyCase() {
            assertThat(found(detector, "PAN ABCPE1234F, thanks")).containsExactly("ABCPE1234F");
            assertThat(found(detector, "pan abcce1234f")).containsExactly("abcce1234f");
            assertThat(found(detector, "trust AAATR9999Z")).containsExactly("AAATR9999Z");
        }

        @Test
        void rejectsInvalidHolderCodeAndWrongShape() {
            assertThat(found(detector, "ABCXE1234F")).isEmpty(); // X is not a holder code
            assertThat(found(detector, "ABCPE12345")).isEmpty();
            assertThat(found(detector, "XABCPE1234F")).isEmpty();
        }
    }

    @Nested
    class Ifsc {
        private final IfscDetector detector = new IfscDetector();

        @Test
        void findsIfsc() {
            assertThat(found(detector, "IFSC: ABCD0123456.")).containsExactly("ABCD0123456");
            assertThat(found(detector, "ifsc wxyz0a1b2c3")).containsExactly("wxyz0a1b2c3");
        }

        @Test
        void requiresZeroFifthCharAndExactLength() {
            assertThat(found(detector, "ABCD1123456")).isEmpty();
            assertThat(found(detector, "ABCD01234567")).isEmpty();
        }
    }

    @Nested
    class Email {
        private final EmailDetector detector = new EmailDetector();

        @Test
        void findsEmails() {
            assertThat(found(detector, "mail ravi.k+bank@example.co.in.")).containsExactly("ravi.k+bank@example.co.in");
        }

        @Test
        void ignoresUpiIdsWithoutDottedDomain() {
            assertThat(found(detector, "pay ravi@okaxis")).isEmpty();
        }
    }

    @Nested
    class Upi {
        private final UpiIdDetector detector = new UpiIdDetector();

        @Test
        void findsUpiIds() {
            assertThat(found(detector, "pay ravi.k@okaxis now")).containsExactly("ravi.k@okaxis");
            assertThat(found(detector, "to 9876543210@ybl.")).containsExactly("9876543210@ybl");
        }

        @Test
        void ignoresEmails() {
            assertThat(found(detector, "ravi@example.com")).isEmpty();
        }
    }

    @Nested
    class Phone {
        private final PhoneNumberDetector detector = new PhoneNumberDetector();

        @Test
        void findsIndianMobileFormats() {
            assertThat(found(detector, "call +91 98765 43210")).containsExactly("+91 98765 43210");
            assertThat(found(detector, "call +91-9876543210")).containsExactly("+91-9876543210");
            assertThat(found(detector, "call 09876543210")).containsExactly("09876543210");
            assertThat(found(detector, "call 9876543210.")).containsExactly("9876543210");
            assertThat(found(detector, "call 7012345678")).containsExactly("7012345678");
        }

        @Test
        void ignoresLandlineStartsLongerRunsAndAmounts() {
            assertThat(found(detector, "5876543210")).isEmpty();
            assertThat(found(detector, "98765432101234")).isEmpty();
            assertThat(found(detector, "₹9876543210")).isEmpty();
            assertThat(found(detector, "Rs. 9876543210")).isEmpty();
            assertThat(found(detector, "9876543210.75")).isEmpty();
        }
    }

    @Nested
    class Account {
        private final BankAccountDetector detector = new BankAccountDetector();

        @Test
        void findsNumbersInAccountContext() {
            assertThat(found(detector, "Credited to a/c 123456789012 on 12-01-2025")).containsExactly("123456789012");
            assertThat(found(detector, "Account No. 50100123456789")).containsExactly("50100123456789");
            assertThat(found(detector, "acct #: 000123456")).containsExactly("000123456");
            assertThat(found(detector, "A/C XX ending in 123456789")).containsExactly("123456789");
        }

        @Test
        void ignoresNumbersWithoutAccountContext() {
            assertThat(found(detector, "Order 123456789012 shipped")).isEmpty();
            assertThat(found(detector, "account\n123456789012")).isEmpty();
        }

        @Test
        void ignoresTooShortTooLongAndAmounts() {
            assertThat(found(detector, "a/c 12345678")).isEmpty();
            assertThat(found(detector, "a/c 1234567890123456789")).isEmpty();
            assertThat(found(detector, "account balance ₹123456789")).isEmpty();
            assertThat(found(detector, "account balance 123456789.50")).isEmpty();
        }
    }

    @Nested
    class Otp {
        private final OtpDetector detector = new OtpDetector();

        @Test
        void spansKeywordThroughCode() {
            assertThat(found(detector, "Your OTP is 482913. Do not share.")).containsExactly("OTP is 482913");
            assertThat(found(detector, "One-time password: 1234")).containsExactly("One-time password: 1234");
            assertThat(found(detector, "verification code 12345678")).containsExactly("verification code 12345678");
        }

        @Test
        void removesEveryCodeInTheWindow() {
            assertThat(found(detector, "OTP for card ending 1234 is 567890"))
                    .containsExactly("OTP for card ending 1234 is 567890");
        }

        @Test
        void findsReverseForm() {
            assertThat(found(detector, "482913 is your OTP for login")).containsExactly("482913 is your OTP");
        }

        @Test
        void ignoresWithoutKeywordOrDigitsOrOnNextLine() {
            assertThat(found(detector, "PIN code 560001")).isEmpty();
            assertThat(found(detector, "OTP sent to your phone")).isEmpty();
            assertThat(found(detector, "OTP\n482913")).isEmpty();
            assertThat(found(detector, "OTP is 123")).isEmpty();
            assertThat(found(detector, "OTP ref ABCD1234")).isEmpty();
        }
    }

    @Nested
    class Cvv {
        private final CvvDetector detector = new CvvDetector();

        @Test
        void spansKeywordThroughCode() {
            assertThat(found(detector, "CVV: 123 ok")).containsExactly("CVV: 123");
            assertThat(found(detector, "cvv2 is 4567")).containsExactly("cvv2 is 4567");
            assertThat(found(detector, "card verification value 987")).containsExactly("card verification value 987");
        }

        @Test
        void ignoresWithoutCode() {
            assertThat(found(detector, "the CVV field is mandatory")).isEmpty();
            assertThat(found(detector, "CVV 12")).isEmpty();
        }
    }

    @Nested
    class Password {
        private final PasswordDetector detector = new PasswordDetector();

        @Test
        void spansKeywordSeparatorAndValue() {
            assertThat(found(detector, "statement password: ABCD1234.")).containsExactly("password: ABCD1234");
            assertThat(found(detector, "pwd=hunter2 thanks")).containsExactly("pwd=hunter2");
            assertThat(found(detector, "UPI PIN is 4321")).containsExactly("PIN is 4321");
        }

        @Test
        void requiresSeparator() {
            assertThat(found(detector, "password reset link sent")).isEmpty();
            assertThat(found(detector, "passwords are hard")).isEmpty();
        }
    }
}
