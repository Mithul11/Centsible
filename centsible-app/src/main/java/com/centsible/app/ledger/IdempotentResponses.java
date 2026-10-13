package com.centsible.app.ledger;

import com.centsible.core.idempotency.IdempotentResult;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.util.function.Function;

/** HTTP conventions for idempotent POSTs. */
public final class IdempotentResponses {

    /** Required request header on every money-moving POST. */
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    /** Set to {@code true} on a response that replays an earlier result for the same key. */
    public static final String REPLAYED = "Idempotent-Replayed";

    private IdempotentResponses() {
    }

    /** 201 with the original body every time; a replay is marked by a header, not a different status. */
    public static <V, T> ResponseEntity<T> created(IdempotentResult<V> result, Function<V, T> mapper, URI location) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.created(location);
        if (result.replayed()) {
            builder.header(REPLAYED, "true");
        }
        return builder.body(mapper.apply(result.value()));
    }
}
