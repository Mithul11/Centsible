package com.centsible.core.ledger;

import com.centsible.core.common.DomainValidationException;
import com.centsible.core.idempotency.IdempotencyKey;
import com.centsible.core.ledger.LedgerCommands.Origin;
import com.centsible.core.ledger.LedgerCommands.RecordTransaction;
import com.centsible.core.ledger.LedgerCommands.Reverse;
import com.centsible.core.ledger.LedgerCommands.TransactionFilter;
import com.centsible.core.money.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The transaction's recorded source in views, and the validation of the uncategorized and text filters. The SQL of
 * the filters (LIKE escaping included) runs against Postgres in {@code LedgerIT}.
 */
class TransactionSourceAndFilterTest {

    private static final LocalDate MARCH_10 = LocalDate.of(2026, 3, 10);

    private InMemoryLedger ledger;
    private TransactionService service;
    private final UUID userId = UUID.randomUUID();
    private Account bank;

    @BeforeEach
    void setUp() {
        ledger = new InMemoryLedger();
        service = ledger.transactionService;
        bank = ledger.givenAccount(userId, AccountType.BANK);
    }

    private RecordTransaction expense(String amount, String description) {
        return new RecordTransaction(TransactionKind.EXPENSE, bank.getId(), null, Money.inr(amount), MARCH_10,
                description, null, null, null);
    }

    @Test
    void the_recorded_source_is_part_of_the_view() {
        TransactionView manual = service.record(userId, IdempotencyKey.of("m1"), expense("100", "Tea")).value();
        TransactionView csv = service.record(userId, IdempotencyKey.of("c1"), expense("200", "Groceries"),
                new Origin(TransactionSource.CSV, "REF-1")).value();

        assertThat(manual.source()).isEqualTo(TransactionSource.MANUAL);
        assertThat(csv.source()).isEqualTo(TransactionSource.CSV);
        assertThat(service.get(userId, csv.id()).source()).isEqualTo(TransactionSource.CSV);
    }

    @Test
    void a_reversal_has_no_recorded_source() {
        TransactionView original = service.record(userId, IdempotencyKey.of("m1"), expense("100", "Tea")).value();
        TransactionView reversal = service.reverse(userId, original.id(), IdempotencyKey.of("r1"),
                new Reverse(null, null)).value();
        assertThat(reversal.source()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_loads_the_sources_of_a_page_in_one_query() {
        for (int i = 0; i < 5; i++) {
            service.record(userId, IdempotencyKey.of("k" + i), expense("10" + i, "Item " + i),
                    new Origin(i % 2 == 0 ? TransactionSource.CSV : TransactionSource.CHAT, "R" + i));
        }
        List<LedgerTransaction> rows = List.copyOf(ledger.transactionRows.values());
        when(ledger.transactions.findAll(any(Specification.class), any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(rows, invocation.getArgument(1), rows.size()));
        clearInvocations(ledger.origins);

        Page<TransactionView> page = service.search(userId, TransactionFilter.none(), 0, 20);

        assertThat(page.getContent()).extracting(TransactionView::source).containsExactly(TransactionSource.CSV,
                TransactionSource.CHAT, TransactionSource.CSV, TransactionSource.CHAT, TransactionSource.CSV);
        verify(ledger.origins, times(1)).findSources(any(), anyCollection());
        verify(ledger.origins, never()).findByTransactionIdAndUserId(any(), any());
    }

    @Test
    void category_and_uncategorized_cannot_be_combined() {
        TransactionFilter filter = new TransactionFilter(null, null, "Food", null, null, null, true, null);
        assertThatThrownBy(() -> service.search(userId, filter, 0, 20))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("uncategorized");
    }

    @Test
    void text_is_trimmed_blank_means_no_filter_and_it_is_bounded() {
        assertThat(TransactionService.textQuery(null)).isNull();
        assertThat(TransactionService.textQuery("   ")).isNull();
        assertThat(TransactionService.textQuery("  swiggy ")).isEqualTo("swiggy");
        String hundred = "x".repeat(TransactionService.MAX_TEXT_QUERY_LENGTH);
        assertThat(TransactionService.textQuery("  " + hundred + "  ")).isEqualTo(hundred);
        assertThatThrownBy(() -> TransactionService.textQuery(hundred + "y"))
                .isInstanceOf(DomainValidationException.class);
        TransactionFilter tooLong = new TransactionFilter(null, null, null, null, null, null, false, hundred + "y");
        assertThatThrownBy(() -> service.search(userId, tooLong, 0, 20)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void like_wildcards_and_the_escape_character_are_escaped() {
        assertThat(TransactionSpecifications.containsPattern("Swiggy")).isEqualTo("%swiggy%");
        assertThat(TransactionSpecifications.containsPattern("50%")).isEqualTo("%50\\%%");
        assertThat(TransactionSpecifications.containsPattern("a_b")).isEqualTo("%a\\_b%");
        assertThat(TransactionSpecifications.containsPattern("c:\\x")).isEqualTo("%c:\\\\x%");
        assertThat(TransactionSpecifications.containsPattern("%_%")).isEqualTo("%\\%\\_\\%%");
        assertThat(TransactionSpecifications.containsPattern("'; drop table x;--"))
                .isEqualTo("%'; drop table x;--%");
    }

    @Test
    void the_short_filter_constructor_leaves_the_new_filters_off() {
        TransactionFilter filter = new TransactionFilter(null, null, "Food", null, null, null);
        assertThat(filter.uncategorized()).isFalse();
        assertThat(filter.text()).isNull();
        assertThat(TransactionFilter.none()).isEqualTo(new TransactionFilter(null, null, null, null, null, null));
    }
}
