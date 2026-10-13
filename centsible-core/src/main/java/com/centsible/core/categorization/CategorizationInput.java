package com.centsible.core.categorization;

import com.centsible.core.importing.TransactionDirection;
import com.centsible.core.money.Money;

/** What a categorizer may look at for one row. The description is untrusted text. */
public record CategorizationInput(String description, TransactionDirection direction, Money amount) {
}
