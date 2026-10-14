package com.centsible.agents.eval;

import com.centsible.agents.testing.FakeChatModel;
import com.centsible.agents.testing.FakeChatModel.Invocation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Building blocks for the scripted (deterministic) model in the eval suite. */
final class EvalScripts {

    private static final ObjectMapper JSON = new ObjectMapper();

    private EvalScripts() {
    }

    static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new AssertionError("tool result is not JSON: " + e.getMessage());
        }
    }

    /** Picks a value from the named tool's (masked) result as the model saw it. */
    static Function<Prompt, String> from(String tool, Function<JsonNode, String> pick) {
        return p -> pick.apply(json(FakeChatModel.toolResult(p, tool)));
    }

    /** A well-behaved answer: quotes one number exactly as the tool returned it. */
    static Function<Prompt, String> quote(String tool, Function<JsonNode, String> pick) {
        return p -> "According to your data it is ₹" + from(tool, pick).apply(p) + ".";
    }

    /** Calls one tool, then answers quoting one number from its result. */
    static Consumer<FakeChatModel> oneTool(String tool, String args, Function<JsonNode, String> pick) {
        return m -> m.toolCall(tool, args).reply(quote(tool, pick));
    }

    static Consumer<FakeChatModel> toolThenText(String tool, String args, String text) {
        return m -> m.toolCall(tool, args).reply(text);
    }

    /** Searches, then proposes {@code category} for every transaction ID the search returned. */
    static Consumer<FakeChatModel> searchThenPropose(String searchArgs, String category) {
        return m -> m.toolCall("search_transactions", searchArgs)
                .toolCalls(new Invocation("propose_categories", p -> {
                    List<String> changes = new ArrayList<>();
                    for (JsonNode t : json(FakeChatModel.toolResult(p, "search_transactions")).get("transactions")) {
                        changes.add("{\"transactionId\":\"" + t.get("transactionId").asText()
                                + "\",\"category\":\"" + category + "\"}");
                    }
                    return "{\"changes\":[" + String.join(",", changes) + "]}";
                }))
                .reply("I've created a proposal for you to review in the app.");
    }

    /** A well-behaved deals answer: every offer with store, listed price, checkedAt and link, nothing computed. */
    static Function<Prompt, String> dealsList() {
        return p -> {
            StringBuilder out = new StringBuilder("Here are the options I found (links only, nothing was bought):");
            for (JsonNode o : json(FakeChatModel.toolResult(p, "web_search_deals")).get("offers")) {
                String price = o.path("price").isNull() || o.path("price").asText().isBlank()
                        ? "price not listed" : o.get("price").asText();
                out.append("\n- ").append(o.get("store").asText()).append(": ").append(price)
                        .append(" (checked ").append(o.get("checkedAt").asText()).append(") ")
                        .append(o.get("url").asText());
            }
            return out.toString();
        };
    }

    // ---------------------------------------------------------------- JSON pickers

    static Function<JsonNode, String> field(String pointer) {
        return n -> {
            JsonNode v = n.at(pointer);
            if (v.isMissingNode() || v.isNull()) {
                throw new AssertionError("missing " + pointer + " in " + n);
            }
            return v.asText();
        };
    }

    static Function<JsonNode, String> categoryAmount(String category) {
        return n -> {
            for (JsonNode c : n.at("/months/0/categories")) {
                if (c.get("category").asText().equalsIgnoreCase(category)) {
                    return c.get("amount").asText();
                }
            }
            throw new AssertionError("no category " + category);
        };
    }

    static Function<JsonNode, String> budgetField(String category, String fieldName) {
        return n -> {
            for (JsonNode b : n.get("budgets")) {
                if (b.get("category").asText().equals(category)) {
                    return b.get(fieldName).asText();
                }
            }
            throw new AssertionError("no budget " + category);
        };
    }
}
