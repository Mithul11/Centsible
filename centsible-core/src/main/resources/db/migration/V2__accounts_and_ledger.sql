-- Step 2: accounts, the double-entry ledger, transaction details and idempotency keys.
--
-- Balances are never stored: an account's balance is SUM(ledger_entry.amount) for that account.
-- Money is NUMERIC(19,4). Composite foreign keys that include user_id make it impossible for a row to
-- point at another user's account or transaction, even if application code got it wrong.

-- ---------------------------------------------------------------------------------------------------
-- Accounts. EXTERNAL is a system account (one per user and currency) standing for the outside world;
-- it is the other side of every income, expense and opening balance.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE account (
    id         UUID         PRIMARY KEY,
    user_id    UUID         NOT NULL REFERENCES app_user (id),
    name       VARCHAR(100) NOT NULL,
    type       VARCHAR(16)  NOT NULL,
    currency   VARCHAR(3)   NOT NULL DEFAULT 'INR',
    created_at TIMESTAMPTZ  NOT NULL,
    version    BIGINT       NOT NULL,
    CONSTRAINT ck_account_type CHECK (type IN ('BANK', 'CARD', 'CASH', 'WALLET', 'EXTERNAL')),
    CONSTRAINT ck_account_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ux_account_owner_currency UNIQUE (id, user_id, currency)
);

CREATE INDEX ix_account_user ON account (user_id);
CREATE UNIQUE INDEX ux_account_external_per_currency ON account (user_id, currency) WHERE type = 'EXTERNAL';

-- ---------------------------------------------------------------------------------------------------
-- Transactions: the header of one balanced group of ledger entries, plus user-editable details.
-- amount is the positive transaction amount (an opening balance may be negative, e.g. card dues).
-- A reversal keeps the original's kind, accounts and amount, sets reverses_transaction_id, and posts
-- negated entries.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE ledger_transaction (
    id                      UUID          PRIMARY KEY,
    user_id                 UUID          NOT NULL REFERENCES app_user (id),
    kind                    VARCHAR(20)   NOT NULL,
    account_id              UUID          NOT NULL,
    counter_account_id      UUID          NOT NULL,
    amount                  NUMERIC(19,4) NOT NULL,
    currency                VARCHAR(3)    NOT NULL DEFAULT 'INR',
    transaction_date        DATE          NOT NULL,
    description             VARCHAR(500),
    category                VARCHAR(64),
    reverses_transaction_id UUID,
    idempotency_key         VARCHAR(255)  NOT NULL,
    created_at              TIMESTAMPTZ   NOT NULL,
    updated_at              TIMESTAMPTZ   NOT NULL,
    version                 BIGINT        NOT NULL,
    CONSTRAINT ck_ledger_transaction_kind
        CHECK (kind IN ('EXPENSE', 'INCOME', 'TRANSFER', 'OPENING_BALANCE')),
    CONSTRAINT ck_ledger_transaction_amount
        CHECK (amount <> 0 AND (kind = 'OPENING_BALANCE' OR amount > 0)),
    CONSTRAINT ck_ledger_transaction_two_accounts CHECK (account_id <> counter_account_id),
    CONSTRAINT ck_ledger_transaction_not_self_reversal CHECK (reverses_transaction_id <> id),
    CONSTRAINT ux_ledger_transaction_owner_currency UNIQUE (id, user_id, currency),
    CONSTRAINT fk_ledger_transaction_account
        FOREIGN KEY (account_id, user_id, currency) REFERENCES account (id, user_id, currency),
    CONSTRAINT fk_ledger_transaction_counter_account
        FOREIGN KEY (counter_account_id, user_id, currency) REFERENCES account (id, user_id, currency),
    CONSTRAINT fk_ledger_transaction_reverses
        FOREIGN KEY (reverses_transaction_id, user_id, currency)
        REFERENCES ledger_transaction (id, user_id, currency)
);

-- A retried write can never create a second transaction (also enforced via idempotency_record).
CREATE UNIQUE INDEX ux_ledger_transaction_idempotency_key ON ledger_transaction (user_id, idempotency_key);
-- A transaction can be reversed at most once.
CREATE UNIQUE INDEX ux_ledger_transaction_reverses ON ledger_transaction (reverses_transaction_id)
    WHERE reverses_transaction_id IS NOT NULL;
CREATE INDEX ix_ledger_transaction_user_date ON ledger_transaction (user_id, transaction_date DESC, created_at DESC);
CREATE INDEX ix_ledger_transaction_user_account ON ledger_transaction (user_id, account_id);
CREATE INDEX ix_ledger_transaction_user_counter_account ON ledger_transaction (user_id, counter_account_id);
CREATE INDEX ix_ledger_transaction_user_category ON ledger_transaction (user_id, lower(category));

-- ---------------------------------------------------------------------------------------------------
-- Ledger entries: append-only, signed. Positive increases the account's balance.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE ledger_entry (
    id             UUID          PRIMARY KEY,
    user_id        UUID          NOT NULL,
    transaction_id UUID          NOT NULL,
    account_id     UUID          NOT NULL,
    amount         NUMERIC(19,4) NOT NULL,
    currency       VARCHAR(3)    NOT NULL DEFAULT 'INR',
    entry_date     DATE          NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_ledger_entry_amount_nonzero CHECK (amount <> 0),
    CONSTRAINT fk_ledger_entry_transaction
        FOREIGN KEY (transaction_id, user_id, currency) REFERENCES ledger_transaction (id, user_id, currency),
    CONSTRAINT fk_ledger_entry_account
        FOREIGN KEY (account_id, user_id, currency) REFERENCES account (id, user_id, currency)
);

CREATE INDEX ix_ledger_entry_user_account_date ON ledger_entry (user_id, account_id, entry_date);
CREATE INDEX ix_ledger_entry_transaction ON ledger_entry (transaction_id);

-- Entries are never updated or deleted; corrections are reversing entries.
CREATE FUNCTION ledger_entry_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'ledger_entry is append-only; post a reversing transaction instead'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER trg_ledger_entry_append_only
    BEFORE UPDATE OR DELETE ON ledger_entry
    FOR EACH ROW EXECUTE FUNCTION ledger_entry_reject_change();

-- The entries of a transaction must sum to exactly zero. Checked at commit, after all legs are inserted.
CREATE FUNCTION ledger_entry_check_balanced() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    total NUMERIC(19,4);
BEGIN
    SELECT COALESCE(SUM(amount), 0) INTO total FROM ledger_entry WHERE transaction_id = NEW.transaction_id;
    IF total <> 0 THEN
        RAISE EXCEPTION 'ledger entries of transaction % sum to %, not zero', NEW.transaction_id, total
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_ledger_entry_balanced
    AFTER INSERT ON ledger_entry
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger_entry_check_balanced();

-- Transactions are never deleted, and their money fields never change. Details (description, category,
-- tags, splits) stay editable.
CREATE FUNCTION ledger_transaction_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'ledger_transaction rows are never deleted; post a reversing transaction instead'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.user_id IS DISTINCT FROM OLD.user_id
        OR NEW.kind IS DISTINCT FROM OLD.kind
        OR NEW.account_id IS DISTINCT FROM OLD.account_id
        OR NEW.counter_account_id IS DISTINCT FROM OLD.counter_account_id
        OR NEW.amount IS DISTINCT FROM OLD.amount
        OR NEW.currency IS DISTINCT FROM OLD.currency
        OR NEW.transaction_date IS DISTINCT FROM OLD.transaction_date
        OR NEW.reverses_transaction_id IS DISTINCT FROM OLD.reverses_transaction_id
        OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key THEN
        RAISE EXCEPTION 'money fields of ledger_transaction % cannot change; reverse it instead', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_ledger_transaction_guard
    BEFORE UPDATE OR DELETE ON ledger_transaction
    FOR EACH ROW EXECUTE FUNCTION ledger_transaction_guard();

-- ---------------------------------------------------------------------------------------------------
-- Tags and category splits (metadata; they post no entries).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE transaction_tag (
    transaction_id UUID        NOT NULL REFERENCES ledger_transaction (id),
    tag            VARCHAR(50) NOT NULL,
    PRIMARY KEY (transaction_id, tag)
);

CREATE INDEX ix_transaction_tag_tag ON transaction_tag (tag);

CREATE TABLE transaction_split (
    id             UUID          PRIMARY KEY,
    transaction_id UUID          NOT NULL REFERENCES ledger_transaction (id),
    line_no        INTEGER       NOT NULL,
    amount         NUMERIC(19,4) NOT NULL,
    category       VARCHAR(64),
    note           VARCHAR(200),
    CONSTRAINT ck_transaction_split_amount_positive CHECK (amount > 0)
);

CREATE INDEX ix_transaction_split_transaction ON transaction_split (transaction_id);
CREATE INDEX ix_transaction_split_category ON transaction_split (lower(category));

-- If a transaction has splits, they sum to exactly its amount. Checked at commit so splits can be
-- replaced (delete + insert) within one database transaction.
CREATE FUNCTION transaction_split_check_sum() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    txn_id      UUID;
    split_count INTEGER;
    split_total NUMERIC(19,4);
    txn_amount  NUMERIC(19,4);
BEGIN
    IF TG_OP = 'DELETE' THEN
        txn_id := OLD.transaction_id;
    ELSE
        txn_id := NEW.transaction_id;
    END IF;
    SELECT COUNT(*), COALESCE(SUM(amount), 0) INTO split_count, split_total
        FROM transaction_split WHERE transaction_id = txn_id;
    IF split_count > 0 THEN
        SELECT amount INTO txn_amount FROM ledger_transaction WHERE id = txn_id;
        IF split_total <> txn_amount THEN
            RAISE EXCEPTION 'splits of transaction % sum to %, expected %', txn_id, split_total, txn_amount
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_transaction_split_sum
    AFTER INSERT OR UPDATE OR DELETE ON transaction_split
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION transaction_split_check_sum();

-- ---------------------------------------------------------------------------------------------------
-- Idempotency keys for money-moving writes, scoped per user. The unique constraint is the guarantee:
-- a retried or concurrent duplicate request cannot claim the same key twice.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE idempotency_record (
    id                  UUID         PRIMARY KEY,
    user_id             UUID         NOT NULL REFERENCES app_user (id),
    idempotency_key     VARCHAR(255) NOT NULL,
    operation           VARCHAR(40)  NOT NULL,
    request_fingerprint VARCHAR(64)  NOT NULL,
    resource_id         UUID         NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ux_idempotency_record_user_key UNIQUE (user_id, idempotency_key)
);
