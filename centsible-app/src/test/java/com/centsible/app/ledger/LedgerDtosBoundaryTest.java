package com.centsible.app.ledger;

import com.centsible.app.web.ApiExceptionHandler;
import com.centsible.app.web.InvalidRequestException;
import com.centsible.core.ledger.AccountType;
import com.centsible.core.ledger.AccountView;
import com.centsible.core.money.InvalidAmountException;
import com.centsible.core.money.Money;
import com.centsible.core.money.MoneyOutOfRangeException;
import com.centsible.core.money.UnsupportedCurrencyException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.Currency;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The API boundary: the 10^12 amount cap, the supported-currency whitelist and 400s for money errors. */
class LedgerDtosBoundaryTest {

    @Test
    void amount_patterns_allow_twelve_integer_digits_and_no_more() {
        assertThat("999999999999.9999").matches(LedgerDtos.AMOUNT_PATTERN);
        assertThat("1000000000000").doesNotMatch(LedgerDtos.AMOUNT_PATTERN);
        assertThat("-999999999999.9999").matches(LedgerDtos.SIGNED_AMOUNT_PATTERN);
        assertThat("-1000000000000").doesNotMatch(LedgerDtos.SIGNED_AMOUNT_PATTERN);
        assertThat("10.0").matches(LedgerDtos.AMOUNT_PATTERN);
        assertThat("10.00001").doesNotMatch(LedgerDtos.AMOUNT_PATTERN);
    }

    @Test
    void money_rechecks_the_cap_even_without_bean_validation() {
        assertThat(LedgerDtos.money("999999999999.9999", Money.INR)).isEqualTo(Money.inr("999999999999.9999"));
        assertThatThrownBy(() -> LedgerDtos.money("1000000000000.0000", Money.INR))
                .isInstanceOf(InvalidRequestException.class).hasMessage("Amounts must be below 10^12.");
        assertThatThrownBy(() -> LedgerDtos.money("-1000000000000", Money.INR))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void known_but_unsupported_currencies_are_rejected_at_the_boundary() {
        assertThat(LedgerDtos.currency(null)).isEqualTo(Money.INR);
        assertThat(LedgerDtos.currency("USD")).isEqualTo(Currency.getInstance("USD"));
        assertThatThrownBy(() -> LedgerDtos.currency("XAU")).isInstanceOf(InvalidRequestException.class)
                .hasMessage("Unsupported currency: XAU. Supported: INR, USD.");
        assertThatThrownBy(() -> LedgerDtos.currency("XYZ")).isInstanceOf(InvalidRequestException.class)
                .hasMessage("Unknown currency: XYZ");
    }

    @Test
    void an_unavailable_balance_is_returned_as_null_with_a_flag() {
        AccountView view = new AccountView(UUID.randomUUID(), "Bank", AccountType.BANK, Money.INR, null,
                Instant.parse("2026-03-15T06:30:00Z"), 0);

        LedgerDtos.AccountResponse response = LedgerDtos.AccountResponse.from(view);

        assertThat(response.balance()).isNull();
        assertThat(response.balanceAvailable()).isFalse();
    }

    @Test
    void money_value_object_errors_map_to_400() {
        ApiExceptionHandler handler = new ApiExceptionHandler();

        assertThat(handler.handleDomainValidation(new MoneyOutOfRangeException("out")).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(handler.handleDomainValidation(new InvalidAmountException("bad")).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(handler.handleDomainValidation(new UnsupportedCurrencyException(Currency.getInstance("XAU")))
                .getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
    }
}
