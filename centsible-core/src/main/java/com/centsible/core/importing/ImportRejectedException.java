package com.centsible.core.importing;

import com.centsible.core.common.DomainValidationException;

/**
 * The whole input was refused (unknown format, too large, not text). Messages never echo the input, which
 * may contain account numbers or other personal data.
 */
public class ImportRejectedException extends DomainValidationException {

    public ImportRejectedException(String message) {
        super(message);
    }
}
