package com.centsible.core.loan;

import com.centsible.core.money.Money;

import java.time.LocalDate;

/**
 * One row of an amortization schedule. {@code payment = principal + interest};
 * {@code closingBalance = openingBalance - principal}.
 */
public record ScheduledInstalment(int number, LocalDate dueDate, Money openingBalance, Money payment, Money principal,
                                  Money interest, Money closingBalance) {
}
