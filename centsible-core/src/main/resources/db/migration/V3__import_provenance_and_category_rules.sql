-- Step 3: import pipeline. Where each transaction came from (audit trail and cross-source dedup), and
-- per-user categorization rules.

-- ---------------------------------------------------------------------------------------------------
-- Provenance of a recorded transaction: one row per transaction recorded through TransactionService.record,
-- written in the same database transaction as its ledger entries.
--
-- dedup_hash is SHA-256 over (account, date, signed amount at scale 4, currency, trimmed upper-cased
-- reference). It is set only when the source supplied a reference: without one, two genuinely separate
-- spends (two auto rides of 60 on the same day) would be indistinguishable. Rows without a reference are
-- matched as "possible duplicates" in the preview instead, and the user decides.
-- injection_flags lists instruction-like patterns found in the description (comma separated). The text
-- is stored as data only; nothing is ever executed from it.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE transaction_origin (
    transaction_id  UUID         PRIMARY KEY REFERENCES ledger_transaction (id),
    user_id         UUID         NOT NULL REFERENCES app_user (id),
    source          VARCHAR(16)  NOT NULL,
    reference       VARCHAR(100),
    dedup_hash      VARCHAR(64),
    injection_flags VARCHAR(255),
    created_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_transaction_origin_source
        CHECK (source IN ('MANUAL', 'CHAT', 'CSV', 'PDF', 'EMAIL', 'RECEIPT', 'AGGREGATOR', 'SEED')),
    CONSTRAINT ck_transaction_origin_hash_needs_reference
        CHECK (dedup_hash IS NULL OR reference IS NOT NULL)
);

-- The dedup guarantee: the same (account, date, amount, reference) can be recorded once per user,
-- whichever source it arrives from.
CREATE UNIQUE INDEX ux_transaction_origin_dedup ON transaction_origin (user_id, dedup_hash)
    WHERE dedup_hash IS NOT NULL;
CREATE INDEX ix_transaction_origin_user_source ON transaction_origin (user_id, source);

-- Provenance is an audit record: never edited or deleted.
CREATE FUNCTION transaction_origin_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'transaction_origin is append-only'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER trg_transaction_origin_append_only
    BEFORE UPDATE OR DELETE ON transaction_origin
    FOR EACH ROW EXECUTE FUNCTION transaction_origin_reject_change();

-- ---------------------------------------------------------------------------------------------------
-- Categorization rules, per user. Applied before the categorizer agent (step 5). Lower priority runs
-- first; ties go to the most recently created rule. A user's category correction creates or updates a
-- CONTAINS rule (origin CORRECTION).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE category_rule (
    id          UUID         PRIMARY KEY,
    user_id     UUID         NOT NULL REFERENCES app_user (id),
    match_type  VARCHAR(16)  NOT NULL,
    pattern     VARCHAR(200) NOT NULL,
    category    VARCHAR(64)  NOT NULL,
    priority    INTEGER      NOT NULL,
    origin      VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    version     BIGINT       NOT NULL,
    CONSTRAINT ck_category_rule_match_type CHECK (match_type IN ('CONTAINS', 'REGEX')),
    CONSTRAINT ck_category_rule_origin CHECK (origin IN ('USER', 'CORRECTION')),
    CONSTRAINT ck_category_rule_priority CHECK (priority BETWEEN 0 AND 1000)
);

CREATE UNIQUE INDEX ux_category_rule_user_pattern ON category_rule (user_id, match_type, lower(pattern));
CREATE INDEX ix_category_rule_user ON category_rule (user_id, priority, created_at DESC);
