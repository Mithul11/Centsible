-- Step 5a: agent proposals and the tool audit log.
--
-- Agents never write domain data. Their write tools create a proposal (status PENDING); only the signed-in user
-- approves or rejects it, and approval applies the payload through the normal core services.

-- ---------------------------------------------------------------------------------------------------
-- Proposals. payload is the JSON form of a typed record chosen by kind; it is validated when written and
-- again when read. A decided proposal (APPROVED / REJECTED) is final, and proposals are never deleted.
-- applied_ref is the row the approval created (planned event or draft plan), if any.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE proposal (
    id               UUID         PRIMARY KEY,
    user_id          UUID         NOT NULL REFERENCES app_user (id),
    kind             VARCHAR(32)  NOT NULL,
    payload          TEXT         NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    created_by_agent VARCHAR(64)  NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL,
    decided_at       TIMESTAMPTZ,
    applied_ref      UUID,
    version          BIGINT       NOT NULL,
    CONSTRAINT ck_proposal_kind CHECK (kind IN ('PLANNED_EVENT', 'CATEGORY_CORRECTIONS', 'MONTHLY_PLAN')),
    CONSTRAINT ck_proposal_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_proposal_decided_at CHECK ((status = 'PENDING') = (decided_at IS NULL)),
    CONSTRAINT ck_proposal_applied_ref CHECK (applied_ref IS NULL OR status = 'APPROVED'),
    CONSTRAINT ck_proposal_payload_size CHECK (length(payload) BETWEEN 2 AND 32768),
    CONSTRAINT ck_proposal_payload_object CHECK (jsonb_typeof(payload::jsonb) = 'object'),
    CONSTRAINT ck_proposal_agent CHECK (created_by_agent ~ '^[a-z0-9_-]{1,64}$')
);

CREATE INDEX ix_proposal_user_status_created ON proposal (user_id, status, created_at DESC);

CREATE FUNCTION proposal_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'proposal rows are never deleted'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.status <> 'PENDING' THEN
        RAISE EXCEPTION 'proposal % is already decided and cannot change', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.payload <> OLD.payload OR NEW.kind <> OLD.kind OR NEW.user_id <> OLD.user_id
            OR NEW.created_by_agent <> OLD.created_by_agent OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'only the decision of proposal % can change', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_proposal_guard
    BEFORE UPDATE OR DELETE ON proposal
    FOR EACH ROW EXECUTE FUNCTION proposal_guard();

-- ---------------------------------------------------------------------------------------------------
-- Tool audit log: one row per tool call (allowed or not). argument_summary holds identifiers, dates, counts and
-- flags only, never descriptions, names, notes or other free text; the character set below enforces that no
-- sentence can be stored. Append-only.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE tool_audit (
    id               UUID          PRIMARY KEY,
    user_id          UUID          NOT NULL REFERENCES app_user (id),
    agent            VARCHAR(64)   NOT NULL,
    tool             VARCHAR(64)   NOT NULL,
    outcome          VARCHAR(16)   NOT NULL,
    argument_summary VARCHAR(500)  NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_tool_audit_outcome CHECK (outcome IN ('OK', 'DENIED', 'NOT_FOUND', 'INVALID', 'ERROR')),
    CONSTRAINT ck_tool_audit_agent CHECK (agent ~ '^[a-z0-9_-]{1,64}$'),
    CONSTRAINT ck_tool_audit_tool CHECK (tool ~ '^[a-z0-9_]{1,64}$'),
    CONSTRAINT ck_tool_audit_summary CHECK (argument_summary ~ '^([A-Za-z][A-Za-z0-9_]*=[A-Za-z0-9_:,.+-]+( [A-Za-z][A-Za-z0-9_]*=[A-Za-z0-9_:,.+-]+)*)?$')
);

CREATE INDEX ix_tool_audit_user_created ON tool_audit (user_id, created_at DESC);

CREATE FUNCTION tool_audit_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'tool_audit is append-only'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER trg_tool_audit_append_only
    BEFORE UPDATE OR DELETE ON tool_audit
    FOR EACH ROW EXECUTE FUNCTION tool_audit_reject_change();
