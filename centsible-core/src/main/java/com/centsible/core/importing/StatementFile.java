package com.centsible.core.importing;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * An uploaded statement, decoded as strict UTF-8 (a leading BOM is dropped). Binary or oversized input is
 * rejected here, before any parser sees it. The file name is informational only and never trusted.
 */
public final class StatementFile {

    private final String fileName;
    private final String text;
    private final List<String> lines;

    private StatementFile(String fileName, String text) {
        this.fileName = fileName;
        this.text = text;
        this.lines = text.lines().toList();
    }

    public static StatementFile of(String fileName, byte[] content) {
        Objects.requireNonNull(content, "content");
        if (content.length == 0) {
            throw new ImportRejectedException("The statement file is empty.");
        }
        if (content.length > ImportLimits.MAX_FILE_BYTES) {
            throw new ImportRejectedException("The statement file is larger than "
                    + (ImportLimits.MAX_FILE_BYTES / 1024) + " KiB.");
        }
        String decoded;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            throw new ImportRejectedException("The statement file is not UTF-8 text.");
        }
        if (decoded.indexOf('\0') >= 0) {
            throw new ImportRejectedException("The statement file is not a text file.");
        }
        if (decoded.startsWith("﻿")) {
            decoded = decoded.substring(1);
        }
        return new StatementFile(fileName, decoded);
    }

    public static StatementFile ofText(String fileName, String text) {
        return of(fileName, text.getBytes(StandardCharsets.UTF_8));
    }

    public String fileName() {
        return fileName;
    }

    public String text() {
        return text;
    }

    public List<String> lines() {
        return lines;
    }
}
