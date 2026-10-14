package com.centsible.core.importing;

import com.centsible.core.seed.DemoPdfStatementWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** The statement password never reaches logs, stdout/stderr, exception messages or stack traces. */
@ExtendWith(OutputCaptureExtension.class)
class PdfPasswordLeakTest {

    private static final String WRONG = "Wrong-Pw-Canary-4821";

    @Test
    void passwords_never_appear_in_output_or_exceptions(CapturedOutput output) {
        byte[] pdf = StatementSamples.bytes("kestrel-sample-bank-protected.pdf");

        Throwable failure = catchThrowable(() -> PdfTextExtractor.extract("k.pdf", pdf, WRONG.toCharArray()));
        PdfTextExtractor.extract("k.pdf", pdf, DemoPdfStatementWriter.KESTREL_SAMPLE_PASSWORD.toCharArray());

        StringWriter trace = new StringWriter();
        failure.printStackTrace(new PrintWriter(trace));
        assertThat(failure).isInstanceOf(PdfPasswordException.class);
        assertThat(trace.toString()).doesNotContain(WRONG)
                .doesNotContain(DemoPdfStatementWriter.KESTREL_SAMPLE_PASSWORD);
        assertThat(output.getAll()).doesNotContain(WRONG)
                .doesNotContain(DemoPdfStatementWriter.KESTREL_SAMPLE_PASSWORD);
    }
}
