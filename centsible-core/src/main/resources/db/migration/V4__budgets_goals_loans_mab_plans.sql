-- Step 4: budgets, savings goals, loans with stored EMI schedules, MAB requirements, planned events and monthly plans.
--
-- Money is NUMERIC(19,4). Every table carries user_id; composite foreign keys that include user_id make it
-- impossible for a row to point at another user's account, goal, loan or plan.

-- ---------------------------------------------------------------------------------------------------
-- Monthly category budgets. month_start is the first day of the month. fixed_cost marks a budget whose
-- unspent remainder safe-to-spend holds back (rent, school fees...).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE budget (
    id          UUID          PRIMARY KEY,
    user_id     UUID          NOT NULL REFERENCES app_user (id),
    category    VARCHAR(64)   NOT NULL,
    month_start DATE          NOT NULL,
    amount      NUMERIC(19,4) NOT NULL,
    currency    VARCHAR(3)    NOT NULL DEFAULT 'INR',
    fixed_cost  BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ   NOT NULL,
    updated_at  TIMESTAMPTZ   NOT NULL,
    version     BIGINT        NOT NULL,
    CONSTRAINT ck_budget_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_budget_month_start CHECK (EXTRACT(DAY FROM month_start) = 1),
    CONSTRAINT ck_budget_category_not_blank CHECK (length(btrim(category)) > 0)
);

CREATE UNIQUE INDEX ux_budget_user_month_category ON budget (user_id, month_start, lower(category));

-- ---------------------------------------------------------------------------------------------------
-- Savings goals. The saved amount is never stored: it is the sum of the goal's contributions.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE savings_goal (
    id            UUID          PRIMARY KEY,
    user_id       UUID          NOT NULL REFERENCES app_user (id),
    name          VARCHAR(100)  NOT NULL,
    target_amount NUMERIC(19,4) NOT NULL,
    currency      VARCHAR(3)    NOT NULL DEFAULT 'INR',
    target_date   DATE          NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL,
    updated_at    TIMESTAMPTZ   NOT NULL,
    version       BIGINT        NOT NULL,
    CONSTRAINT ck_savings_goal_target_positive CHECK (target_amount > 0),
    CONSTRAINT ux_savings_goal_owner_currency UNIQUE (id, user_id, currency)
);

CREATE INDEX ix_savings_goal_user ON savings_goal (user_id, target_date);

-- Append-only contributions; a withdrawal or correction is a negative contribution.
CREATE TABLE goal_contribution (
    id                UUID          PRIMARY KEY,
    user_id           UUID          NOT NULL,
    goal_id           UUID          NOT NULL,
    amount            NUMERIC(19,4) NOT NULL,
    currency          VARCHAR(3)    NOT NULL DEFAULT 'INR',
    contribution_date DATE          NOT NULL,
    note              VARCHAR(200),
    idempotency_key   VARCHAR(255)  NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_goal_contribution_nonzero CHECK (amount <> 0),
    CONSTRAINT fk_goal_contribution_goal
        FOREIGN KEY (goal_id, user_id, currency) REFERENCES savings_goal (id, user_id, currency)
);

CREATE UNIQUE INDEX ux_goal_contribution_idempotency_key ON goal_contribution (user_id, idempotency_key);
CREATE INDEX ix_goal_contribution_goal_date ON goal_contribution (goal_id, contribution_date);

CREATE FUNCTION goal_contribution_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'goal_contribution is append-only; add a correcting contribution instead'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER trg_goal_contribution_append_only
    BEFORE UPDATE OR DELETE ON goal_contribution
    FOR EACH ROW EXECUTE FUNCTION goal_contribution_reject_change();

-- ---------------------------------------------------------------------------------------------------
-- Minimum average balance requirement per account (at most one per account).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE account_mab_requirement (
    account_id   UUID          PRIMARY KEY,
    user_id      UUID          NOT NULL,
    required_mab NUMERIC(19,4) NOT NULL,
    currency     VARCHAR(3)    NOT NULL DEFAULT 'INR',
    created_at   TIMESTAMPTZ   NOT NULL,
    updated_at   TIMESTAMPTZ   NOT NULL,
    version      BIGINT        NOT NULL,
    CONSTRAINT ck_account_mab_requirement_non_negative CHECK (required_mab >= 0),
    CONSTRAINT fk_account_mab_requirement_account
        FOREIGN KEY (account_id, user_id, currency) REFERENCES account (id, user_id, currency)
);

CREATE INDEX ix_account_mab_requirement_user ON account_mab_requirement (user_id);

-- ---------------------------------------------------------------------------------------------------
-- Loans and their stored amortization schedules. The EMI and the schedule are computed in Java
-- (reducing balance, HALF_EVEN to paise, last instalment absorbs rounding) and never edited.
-- account_id, when set, is the account the EMI is debited from (used to match debits).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE loan (
    id                  UUID          PRIMARY KEY,
    user_id             UUID          NOT NULL REFERENCES app_user (id),
    name                VARCHAR(100)  NOT NULL,
    principal           NUMERIC(19,4) NOT NULL,
    currency            VARCHAR(3)    NOT NULL DEFAULT 'INR',
    annual_rate_percent NUMERIC(7,4)  NOT NULL,
    tenure_months       INTEGER       NOT NULL,
    first_due_date      DATE          NOT NULL,
    emi                 NUMERIC(19,4) NOT NULL,
    account_id          UUID,
    idempotency_key     VARCHAR(255)  NOT NULL,
    created_at          TIMESTAMPTZ   NOT NULL,
    version             BIGINT        NOT NULL,
    CONSTRAINT ck_loan_principal_positive CHECK (principal > 0),
    CONSTRAINT ck_loan_rate CHECK (annual_rate_percent >= 0 AND annual_rate_percent <= 100),
    CONSTRAINT ck_loan_tenure CHECK (tenure_months BETWEEN 1 AND 600),
    CONSTRAINT ck_loan_emi_positive CHECK (emi > 0),
    CONSTRAINT ux_loan_owner UNIQUE (id, user_id),
    CONSTRAINT fk_loan_account
        FOREIGN KEY (account_id, user_id, currency) REFERENCES account (id, user_id, currency)
);

CREATE UNIQUE INDEX ux_loan_idempotency_key ON loan (user_id, idempotency_key);
CREATE INDEX ix_loan_user ON loan (user_id, created_at);

CREATE TABLE loan_instalment (
    loan_id         UUID          NOT NULL,
    user_id         UUID          NOT NULL,
    instalment_no   INTEGER       NOT NULL,
    due_date        DATE          NOT NULL,
    opening_balance NUMERIC(19,4) NOT NULL,
    payment         NUMERIC(19,4) NOT NULL,
    principal       NUMERIC(19,4) NOT NULL,
    interest        NUMERIC(19,4) NOT NULL,
    closing_balance NUMERIC(19,4) NOT NULL,
    PRIMARY KEY (loan_id, instalment_no),
    CONSTRAINT ck_loan_instalment_no CHECK (instalment_no >= 1),
    CONSTRAINT ck_loan_instalment_parts CHECK (principal >= 0 AND interest >= 0 AND payment = principal + interest),
    CONSTRAINT ck_loan_instalment_balance CHECK (closing_balance = opening_balance - principal AND closing_balance >= 0),
    CONSTRAINT fk_loan_instalment_loan FOREIGN KEY (loan_id, user_id) REFERENCES loan (id, user_id)
);

CREATE INDEX ix_loan_instalment_user_due ON loan_instalment (user_id, due_date);

CREATE FUNCTION loan_instalment_reject_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'loan_instalment rows are a stored schedule and never change'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER trg_loan_instalment_immutable
    BEFORE UPDATE OR DELETE ON loan_instalment
    FOR EACH ROW EXECUTE FUNCTION loan_instalment_reject_change();

-- The schedule's principal sums to exactly the loan principal. Checked at commit, after all rows are in.
CREATE FUNCTION loan_instalment_check_principal() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    scheduled NUMERIC(19,4);
    expected  NUMERIC(19,4);
BEGIN
    SELECT COALESCE(SUM(principal), 0) INTO scheduled FROM loan_instalment WHERE loan_id = NEW.loan_id;
    SELECT principal INTO expected FROM loan WHERE id = NEW.loan_id;
    IF scheduled <> expected THEN
        RAISE EXCEPTION 'schedule of loan % repays %, expected %', NEW.loan_id, scheduled, expected
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_loan_instalment_principal
    AFTER INSERT ON loan_instalment
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION loan_instalment_check_principal();

-- ---------------------------------------------------------------------------------------------------
-- Planned one-off future events (the planner agent will propose these in step 5). Cancelled, not deleted.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE planned_event (
    id           UUID          PRIMARY KEY,
    user_id      UUID          NOT NULL REFERENCES app_user (id),
    title        VARCHAR(100)  NOT NULL,
    kind         VARCHAR(16)   NOT NULL,
    amount       NUMERIC(19,4) NOT NULL,
    currency     VARCHAR(3)    NOT NULL DEFAULT 'INR',
    planned_date DATE          NOT NULL,
    category     VARCHAR(64),
    note         VARCHAR(200),
    status       VARCHAR(16)   NOT NULL,
    created_at   TIMESTAMPTZ   NOT NULL,
    updated_at   TIMESTAMPTZ   NOT NULL,
    version      BIGINT        NOT NULL,
    CONSTRAINT ck_planned_event_kind CHECK (kind IN ('EXPENSE', 'INCOME')),
    CONSTRAINT ck_planned_event_status CHECK (status IN ('PLANNED', 'CANCELLED')),
    CONSTRAINT ck_planned_event_amount_positive CHECK (amount > 0)
);

CREATE INDEX ix_planned_event_user_date ON planned_event (user_id, planned_date);

-- ---------------------------------------------------------------------------------------------------
-- Monthly plans. Created as DRAFT; only an explicit user action makes one APPROVED, and an approved plan
-- is never edited. At most one approved plan per user and month.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE monthly_plan (
    id          UUID         PRIMARY KEY,
    user_id     UUID         NOT NULL REFERENCES app_user (id),
    month_start DATE         NOT NULL,
    status      VARCHAR(16)  NOT NULL,
    note        VARCHAR(500),
    currency    VARCHAR(3)   NOT NULL DEFAULT 'INR',
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    approved_at TIMESTAMPTZ,
    version     BIGINT       NOT NULL,
    CONSTRAINT ck_monthly_plan_status CHECK (status IN ('DRAFT', 'APPROVED')),
    CONSTRAINT ck_monthly_plan_month_start CHECK (EXTRACT(DAY FROM month_start) = 1),
    CONSTRAINT ck_monthly_plan_approved_at CHECK ((status = 'APPROVED') = (approved_at IS NOT NULL))
);

CREATE INDEX ix_monthly_plan_user_month ON monthly_plan (user_id, month_start);
CREATE UNIQUE INDEX ux_monthly_plan_one_approved ON monthly_plan (user_id, month_start) WHERE status = 'APPROVED';

CREATE TABLE plan_item (
    id       UUID          PRIMARY KEY,
    plan_id  UUID          NOT NULL REFERENCES monthly_plan (id),
    line_no  INTEGER       NOT NULL,
    kind     VARCHAR(16)   NOT NULL,
    category VARCHAR(64)   NOT NULL,
    amount   NUMERIC(19,4) NOT NULL,
    CONSTRAINT ck_plan_item_kind CHECK (kind IN ('INCOME', 'EXPENSE', 'SAVING')),
    CONSTRAINT ck_plan_item_amount_positive CHECK (amount > 0)
);

CREATE INDEX ix_plan_item_plan ON plan_item (plan_id, line_no);

-- An approved plan is final: neither it nor its items can change, and plans are never deleted.
CREATE FUNCTION monthly_plan_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'monthly_plan rows are never deleted'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF OLD.status = 'APPROVED' THEN
        RAISE EXCEPTION 'monthly plan % is approved and cannot change', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_monthly_plan_guard
    BEFORE UPDATE OR DELETE ON monthly_plan
    FOR EACH ROW EXECUTE FUNCTION monthly_plan_guard();

CREATE FUNCTION plan_item_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    target_plan  UUID;
    plan_status  VARCHAR(16);
BEGIN
    IF TG_OP = 'INSERT' THEN
        target_plan := NEW.plan_id;
    ELSE
        target_plan := OLD.plan_id;
    END IF;
    SELECT status INTO plan_status FROM monthly_plan WHERE id = target_plan;
    IF plan_status = 'APPROVED' THEN
        RAISE EXCEPTION 'items of approved plan % cannot change', target_plan
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_plan_item_guard
    BEFORE INSERT OR UPDATE OR DELETE ON plan_item
    FOR EACH ROW EXECUTE FUNCTION plan_item_guard();
