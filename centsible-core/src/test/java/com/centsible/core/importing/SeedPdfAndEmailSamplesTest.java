package com.centsible.core.importing;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The PDF and email samples in seed/ are byte-for-byte copies of the test resources. */
class SeedPdfAndEmailSamplesTest {

    @Test
    void seed_copies_match_the_test_resources() throws Exception {
        for (String pdf : List.of("aster-demo-bank-sample.pdf", "kestrel-sample-bank-protected.pdf")) {
            Path seed = Path.of("..", "seed", "statements", pdf);
            if (Files.exists(seed)) {
                assertThat(Files.readAllBytes(seed)).as(pdf).isEqualTo(StatementSamples.bytes(pdf));
            }
        }
        for (String eml : EmailImportServiceTest.SAMPLES) {
            Path seed = Path.of("..", "seed", "emails", eml);
            if (Files.exists(seed)) {
                assertThat(Files.readAllBytes(seed)).as(eml).isEqualTo(EmailImportServiceTest.resource("/emails/" + eml));
            }
        }
    }
}
