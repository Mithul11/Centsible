-- Step 6: bank alert emails (Gmail) as a preview-only import source.

-- ---------------------------------------------------------------------------------------------------
-- A parsed bank alert waiting for the user. Nothing here is in the ledger: the user previews pending alerts
-- against an account and confirms through the normal import confirm (source EMAIL), which dedups against CSV,
-- PDF and manual rows. Email bodies are never stored; only the parsed fields are. message_key is SHA-256 of
-- the provider's message id, so the same email is never queued twice. account_last4 is the masked hint the
-- alert printed (last four digits only). injection_flags lists instruction-like text found in the email.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE email_import (
    id              UUID          PRIMARY KEY,
    user_id         UUID          NOT NULL REFERENCES app_user (id),
    message_key     VARCHAR(64)   NOT NULL,
    bank_id         VARCHAR(40)   NOT NULL,
    kind            VARCHAR(16)   NOT NULL,
    account_last4   VARCHAR(4),
    txn_date        DATE          NOT NULL,
    amount          NUMERIC(19,4) NOT NULL,
    currency        VARCHAR(3)    NOT NULL DEFAULT 'INR',
    description     VARCHAR(500),
    reference       VARCHAR(100),
    injection_flags VARCHAR(255),
    status          VARCHAR(16)   NOT NULL,
    received_at     TIMESTAMPTZ   NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL,
    version         BIGINT        NOT NULL,
    CONSTRAINT ck_email_import_kind CHECK (kind IN ('DEBIT', 'CREDIT', 'EMI_DEBIT', 'BALANCE')),
    CONSTRAINT ck_email_import_status CHECK (status IN ('PENDING', 'DISMISSED')),
    CONSTRAINT ck_email_import_amount CHECK (amount >= 0)
);

CREATE UNIQUE INDEX ux_email_import_message ON email_import (user_id, message_key);
CREATE INDEX ix_email_import_user_status ON email_import (user_id, status, txn_date);

-- ---------------------------------------------------------------------------------------------------
-- A user's Gmail connection (read-only scope). The OAuth refresh token is stored only as AES-256-GCM
-- ciphertext (key from the environment, never in the database), bound to the user id as associated data.
-- Access tokens are never stored. oauth_state_hash is SHA-256 of the one-time state of a pending connect.
-- Disconnecting deletes the row.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE gmail_connection (
    user_id                  UUID         PRIMARY KEY REFERENCES app_user (id),
    status                   VARCHAR(16)  NOT NULL,
    oauth_state_hash         VARCHAR(64),
    oauth_state_expires_at   TIMESTAMPTZ,
    refresh_token_ciphertext BYTEA,
    connected_at             TIMESTAMPTZ,
    last_fetched_at          TIMESTAMPTZ,
    created_at               TIMESTAMPTZ  NOT NULL,
    version                  BIGINT       NOT NULL,
    CONSTRAINT ck_gmail_connection_status CHECK (status IN ('PENDING', 'CONNECTED')),
    CONSTRAINT ck_gmail_connection_token CHECK (status <> 'CONNECTED' OR refresh_token_ciphertext IS NOT NULL)
);
