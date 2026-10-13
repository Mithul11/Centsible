package com.centsible.core.importing;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/** Loads the synthetic sample statements from {@code src/test/resources/statements}. */
final class StatementSamples {

    static final String ASTER_SAMPLE = "aster-demo-bank-sample.csv";
    static final String ASTER_MALFORMED = "aster-demo-bank-malformed.csv";
    static final String KESTREL_SAMPLE = "kestrel-sample-bank-sample.csv";

    private StatementSamples() {
    }

    static byte[] bytes(String name) {
        try (InputStream in = StatementSamples.class.getResourceAsStream("/statements/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing test resource " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static StatementFile file(String name) {
        return StatementFile.of(name, bytes(name));
    }
}
