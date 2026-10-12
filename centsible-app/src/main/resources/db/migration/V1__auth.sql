-- Users, rotating refresh tokens and personal access tokens.
-- Tokens are stored only as SHA-256 hex hashes; raw values are shown to the user once.

CREATE TABLE app_user (
    id            UUID         PRIMARY KEY,
    email         VARCHAR(320) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL
);

-- Emails are normalised to lower case before insert.
CREATE UNIQUE INDEX ux_app_user_email ON app_user (email);

CREATE TABLE refresh_token (
    id          UUID        PRIMARY KEY,
    user_id     UUID        NOT NULL REFERENCES app_user (id),
    family_id   UUID        NOT NULL,
    token_hash  VARCHAR(64) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    revoked_at  TIMESTAMPTZ,
    replaced_by UUID
);

CREATE UNIQUE INDEX ux_refresh_token_hash ON refresh_token (token_hash);
CREATE INDEX ix_refresh_token_family ON refresh_token (family_id);

CREATE TABLE personal_access_token (
    id           UUID         PRIMARY KEY,
    user_id      UUID         NOT NULL REFERENCES app_user (id),
    name         VARCHAR(100) NOT NULL,
    token_prefix VARCHAR(32)  NOT NULL,
    token_hash   VARCHAR(64)  NOT NULL,
    scopes       VARCHAR(255) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL,
    expires_at   TIMESTAMPTZ  NOT NULL,
    last_used_at TIMESTAMPTZ,
    revoked_at   TIMESTAMPTZ
);

CREATE UNIQUE INDEX ux_personal_access_token_hash ON personal_access_token (token_hash);
CREATE INDEX ix_personal_access_token_user ON personal_access_token (user_id);
