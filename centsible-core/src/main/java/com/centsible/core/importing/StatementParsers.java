package com.centsible.core.importing;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** All registered {@link StatementParser}s. Picks the one for a file; knows nothing about any bank. */
@Component
public class StatementParsers {

    private final Map<String, StatementParser> byId;

    public StatementParsers(List<StatementParser> parsers) {
        this.byId = parsers.stream().collect(Collectors.toMap(StatementParser::formatId, Function.identity(),
                (a, b) -> {
                    throw new IllegalStateException("Duplicate statement format id: " + a.formatId());
                }));
    }

    /**
     * The parser for {@code file}: the requested format if given, otherwise the single parser that recognises
     * it. Unknown or ambiguous formats are rejected (an LLM fallback for unknown formats may come later, and
     * would still go through the preview).
     */
    public StatementParser select(StatementFile file, String requestedFormatId) {
        if (requestedFormatId != null && !requestedFormatId.isBlank()) {
            StatementParser parser = byId.get(requestedFormatId.strip());
            if (parser == null) {
                throw new ImportRejectedException("Unknown statement format. Supported: " + supportedIds() + ".");
            }
            if (!parser.supports(file)) {
                throw new ImportRejectedException("The file is not a " + parser.displayName() + " statement.");
            }
            return parser;
        }
        List<StatementParser> matching = byId.values().stream().filter(parser -> parser.supports(file)).toList();
        if (matching.isEmpty()) {
            throw new ImportRejectedException("Unrecognised statement format. Supported: " + supportedIds() + ".");
        }
        if (matching.size() > 1) {
            throw new ImportRejectedException("The statement matches more than one format; pass the format.");
        }
        return matching.get(0);
    }

    public List<StatementParser> all() {
        return byId.values().stream().sorted(Comparator.comparing(StatementParser::formatId)).toList();
    }

    private String supportedIds() {
        return all().stream().map(StatementParser::formatId).collect(Collectors.joining(", "));
    }
}
