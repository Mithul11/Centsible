-- Step 5c: deals watchlist and in-app price alerts.
--
-- A watched item stores only the sanitised product query (DealQuery: no personal data, prices or budgets), an
-- optional target price and the lowest price seen by the daily check. Items are deactivated, never deleted.

CREATE TABLE watch_item (
    id              UUID          PRIMARY KEY,
    user_id         UUID          NOT NULL REFERENCES app_user (id),
    query           VARCHAR(100)  NOT NULL,
    target_price    NUMERIC(19,4),
    last_seen_price NUMERIC(19,4),
    last_seen_store VARCHAR(253),
    last_seen_url   VARCHAR(500),
    last_checked_at TIMESTAMPTZ,
    active          BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ   NOT NULL,
    updated_at      TIMESTAMPTZ   NOT NULL,
    version         BIGINT        NOT NULL,
    CONSTRAINT ck_watch_item_target_positive CHECK (target_price IS NULL OR target_price > 0),
    CONSTRAINT ck_watch_item_seen_positive CHECK (last_seen_price IS NULL OR last_seen_price > 0),
    CONSTRAINT ck_watch_item_query_not_blank CHECK (length(btrim(query)) >= 2)
);

CREATE INDEX ix_watch_item_user ON watch_item (user_id, created_at);
CREATE INDEX ix_watch_item_active ON watch_item (active, last_checked_at);

-- One row per price drop found by the daily check. Shown in the app; nothing is sent by email or push.
CREATE TABLE deal_alert (
    id              UUID          PRIMARY KEY,
    user_id         UUID          NOT NULL REFERENCES app_user (id),
    watch_item_id   UUID          NOT NULL REFERENCES watch_item (id),
    reason          VARCHAR(16)   NOT NULL,
    price           NUMERIC(19,4) NOT NULL,
    previous_price  NUMERIC(19,4),
    target_price    NUMERIC(19,4),
    store           VARCHAR(253)  NOT NULL,
    url             VARCHAR(500)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_deal_alert_reason CHECK (reason IN ('BELOW_TARGET', 'PRICE_DROP')),
    CONSTRAINT ck_deal_alert_price_positive CHECK (price > 0)
);

CREATE INDEX ix_deal_alert_user ON deal_alert (user_id, created_at DESC);
