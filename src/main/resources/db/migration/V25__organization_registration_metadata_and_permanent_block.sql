-- Platform organization registration: address and billing metadata, plus an irreversible PERMANENTLY_BLOCKED status.
-- Forward-only. Applied migrations are not edited.
--
-- Address and billing columns are platform-only organization metadata, never ledger data. They stay nullable so
-- organizations registered before this migration remain valid; the platform create API requires them for new rows.
-- Money follows the application convention: whole minor units (paise/cents) in BIGINT, never floating point, with an
-- explicit ISO 4217 currency. billing_amount_minor and pending_amount_minor are independently entered values; neither
-- is derived from the other.

ALTER TABLE app.organization
    DROP CONSTRAINT organization_status_chk;

ALTER TABLE app.organization
    ADD CONSTRAINT organization_status_chk
        CHECK (status IN ('ACTIVE', 'SUSPENDED', 'PERMANENTLY_BLOCKED'));

ALTER TABLE app.organization
    ADD COLUMN address_line1        TEXT,
    ADD COLUMN address_line2        TEXT,
    ADD COLUMN city                 TEXT,
    ADD COLUMN state_region         TEXT,
    ADD COLUMN postal_code          TEXT,
    ADD COLUMN country              TEXT,
    ADD COLUMN bill_date            DATE,
    ADD COLUMN billing_email        TEXT,
    ADD COLUMN paid_through_date    DATE,
    ADD COLUMN billing_amount_minor BIGINT
        CONSTRAINT organization_billing_amount_nonnegative_chk CHECK (billing_amount_minor >= 0),
    ADD COLUMN pending_amount_minor BIGINT
        CONSTRAINT organization_pending_amount_nonnegative_chk CHECK (pending_amount_minor >= 0),
    ADD COLUMN billing_currency     TEXT
        CONSTRAINT organization_billing_currency_chk CHECK (billing_currency ~ '^[A-Z]{3}$'),
    ADD COLUMN manager_name         TEXT,
    ADD COLUMN permanently_blocked_at          TIMESTAMPTZ,
    ADD COLUMN permanently_blocked_by_user_id  UUID REFERENCES app.app_user (id),
    ADD COLUMN permanent_block_reason          TEXT;

ALTER TABLE app.organization
    ADD CONSTRAINT organization_paid_through_after_bill_chk
        CHECK (paid_through_date IS NULL OR bill_date IS NULL OR paid_through_date >= bill_date);

-- A blocked row always carries when it was blocked; a non-blocked row never does.
ALTER TABLE app.organization
    ADD CONSTRAINT organization_permanent_block_consistency_chk
        CHECK ((status = 'PERMANENTLY_BLOCKED') = (permanently_blocked_at IS NOT NULL));

-- Irreversibility is enforced in the database as well as in the service: once PERMANENTLY_BLOCKED, the status and
-- block columns can never change again, whichever code path issues the UPDATE.
CREATE FUNCTION app.organization_permanent_block_guard() RETURNS TRIGGER
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.status = 'PERMANENTLY_BLOCKED' AND (
            NEW.status IS DISTINCT FROM OLD.status
            OR NEW.permanently_blocked_at IS DISTINCT FROM OLD.permanently_blocked_at
            OR NEW.permanently_blocked_by_user_id IS DISTINCT FROM OLD.permanently_blocked_by_user_id
            OR NEW.permanent_block_reason IS DISTINCT FROM OLD.permanent_block_reason) THEN
        RAISE EXCEPTION 'organization % is permanently blocked', OLD.id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER organization_permanent_block_guard
    BEFORE UPDATE ON app.organization
    FOR EACH ROW
    EXECUTE FUNCTION app.organization_permanent_block_guard();

-- The first organization administrator is provisioned directly by the platform admin with first name, last name and
-- phone but no personal postal address. Personal address fields become optional at the database level; tenant user
-- provisioning keeps requiring them in the service layer.
ALTER TABLE app.user_profile
    ALTER COLUMN address_line1 DROP NOT NULL,
    ALTER COLUMN city DROP NOT NULL,
    ALTER COLUMN state_region DROP NOT NULL,
    ALTER COLUMN postal_code DROP NOT NULL;
