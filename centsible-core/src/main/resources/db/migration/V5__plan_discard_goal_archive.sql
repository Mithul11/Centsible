-- Follow-ups to step 4: draft plans can be discarded, savings goals can be archived, and a partial index backs the
-- "uncategorized" transaction filter.
--
-- Nothing is deleted: a discarded plan and an archived goal keep their rows (and the goal its contributions).

-- ---------------------------------------------------------------------------------------------------
-- Monthly plans: DISCARDED joins DRAFT and APPROVED. Like an approved plan, a discarded plan is frozen.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE monthly_plan DROP CONSTRAINT ck_monthly_plan_status;
ALTER TABLE monthly_plan ADD CONSTRAINT ck_monthly_plan_status CHECK (status IN ('DRAFT', 'APPROVED', 'DISCARDED'));

CREATE OR REPLACE FUNCTION monthly_plan_guard() RETURNS trigger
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
    IF OLD.status = 'DISCARDED' THEN
        RAISE EXCEPTION 'monthly plan % is discarded and cannot change', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION plan_item_guard() RETURNS trigger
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
    IF plan_status IN ('APPROVED', 'DISCARDED') THEN
        RAISE EXCEPTION 'items of % plan % cannot change', lower(plan_status), target_plan
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

-- ---------------------------------------------------------------------------------------------------
-- Savings goals: archived_at is set once; an archived goal is left out of safe-to-spend and the default list.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE savings_goal ADD COLUMN archived_at TIMESTAMPTZ;

CREATE INDEX ix_savings_goal_user_active ON savings_goal (user_id, target_date) WHERE archived_at IS NULL;

-- ---------------------------------------------------------------------------------------------------
-- Transactions with neither a category nor a categorised split (the "uncategorized" search filter).
-- ---------------------------------------------------------------------------------------------------
CREATE INDEX ix_ledger_transaction_user_uncategorized
    ON ledger_transaction (user_id, transaction_date DESC) WHERE category IS NULL;
