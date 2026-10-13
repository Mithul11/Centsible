package com.centsible.core.ledger;

import com.centsible.core.money.Money;

import java.util.Objects;

/** One category share of a transaction. All split amounts are positive and sum to the parent amount. */
public record SplitLine(Money amount, String category, String note) {

    public SplitLine {
        Objects.requireNonNull(amount, "amount");
    }
}
