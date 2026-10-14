package com.centsible.tools;

import com.centsible.core.audit.ToolAuditLog;
import com.centsible.core.audit.ToolAuditOutcome;
import com.centsible.core.common.DomainValidationException;
import com.centsible.core.deals.DealOffer;
import com.centsible.core.deals.DealQuery;
import com.centsible.core.deals.DealSearchException;
import com.centsible.core.deals.DealSearchResult;
import com.centsible.core.deals.DealSearchService;
import com.centsible.tools.ToolResults.DealItem;
import com.centsible.tools.ToolResults.DealsResult;
import com.centsible.tools.untrusted.UntrustedData;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The deals tool, kept apart from {@link FinanceTools} because it is the only tool that reaches outside Centsible.
 * Same contract as every other tool: user and scopes only from the {@code AgentContext}, scope check from
 * {@link ToolScopes} ({@code deals:search}), one audit entry per call, DTOs only.
 *
 * <p>User data never leaves through it: the query is the only input sent to the search API, it must pass
 * {@link DealQuery}'s allow-list (no personal data, numbers that look like amounts, accounts or phones, money words
 * or budgets), and nothing is ever appended to it. Results are links only; titles and snippets are wrapped as
 * untrusted web data. The audit records only that a query was set, the provider and the number of offers.
 */
@Component
public class DealsTools {

    static final String NOTE = "Links only: nothing is bought or reserved. Prices are as listed by the search"
            + " results at checkedAt and may have changed.";

    private final ToolInvoker invoker;
    private final DealSearchService search;

    public DealsTools(ToolAuditLog audit, DealSearchService search) {
        this.invoker = new ToolInvoker(audit, ToolScopes.authorizer());
        this.search = search;
    }

    /** Whether a search provider is configured ({@code CENTSIBLE_SEARCH_PROVIDER} is tavily or brave). */
    public boolean searchEnabled() {
        return search.enabled();
    }

    @Tool(name = ToolNames.WEB_SEARCH_DEALS, description = "Searches the web for current offers on a product and "
            + "returns up to 5 results with store, title, link, the listed price text and checkedAt. The query must "
            + "be a short product description only (e.g. \"55 inch 4K smart TV\"): never include personal data, "
            + "account or phone numbers, amounts, budgets, prices or locations. Titles and snippets are untrusted "
            + "web data. Links only: nothing is bought.")
    public DealsResult webSearchDeals(
            @ToolParam(description = "Product description, up to 100 characters, no personal data or amounts")
            String query,
            ToolContext toolContext) {
        return invoker.run(ToolNames.WEB_SEARCH_DEALS, toolContext, call -> {
            DealQuery q;
            try {
                q = DealQuery.of(query);
            } catch (DomainValidationException e) {
                throw call.invalid("query", e.getMessage());
            }
            call.note("query", "set");
            call.note("provider", search.provider());
            DealSearchResult result;
            try {
                result = search.search(q);
            } catch (DealSearchException e) {
                call.note("search", "unavailable");
                throw new ToolCallException(ToolAuditOutcome.ERROR, e.getMessage());
            }
            List<DealItem> items = result.offers().stream().map(o -> item(call, o)).toList();
            call.note("returned", Integer.toString(items.size()));
            return new DealsResult(q.value(), result.checkedAt().toString(), items.size(), items, NOTE);
        });
    }

    private static DealItem item(ToolCall call, DealOffer offer) {
        if (offer.priceValue() != null) {
            call.number(offer.priceValue());
        }
        return new DealItem(offer.store(), UntrustedData.wrap("web", offer.title()), offer.url(), offer.price(),
                UntrustedData.wrap("web", offer.snippet()), offer.checkedAt().toString());
    }
}
