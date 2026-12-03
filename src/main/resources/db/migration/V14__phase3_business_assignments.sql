-- Phase 3 (web shell): organization-owned businesses, ledger linkage, business role assignments.
-- Backfill uses one business per ledger (ledger.id = business.id) to avoid widening access via label merge.
-- Legacy ledger_access_grant rows remain authoritative; assignments mirror grants for UI scope.

CREATE TABLE app.business (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID        NOT NULL REFERENCES app.organization (id),
    name            TEXT        NOT NULL,
    status          TEXT        NOT NULL CONSTRAINT business_status_chk
                    CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT business_org_composite_unique UNIQUE (organization_id, id)
);

CREATE INDEX business_org_status_idx ON app.business (organization_id, status);

CREATE TABLE app.business_user_assignment (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id     UUID        NOT NULL,
    business_id         UUID        NOT NULL,
    user_id             UUID        NOT NULL,
    business_role       TEXT        NOT NULL CONSTRAINT business_role_chk
                        CHECK (business_role IN ('BUSINESS_ADMIN', 'LEDGER_LOGGER', 'LEDGER_VIEWER')),
    status              TEXT        NOT NULL CONSTRAINT business_assignment_status_chk
                        CHECK (status IN ('ACTIVE', 'REVOKED')),
    assigned_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at          TIMESTAMPTZ,
    CONSTRAINT business_assignment_unique UNIQUE (organization_id, business_id, user_id),
    CONSTRAINT business_assignment_membership_fk
        FOREIGN KEY (organization_id, user_id)
        REFERENCES app.organization_membership (organization_id, user_id),
    CONSTRAINT business_assignment_business_fk
        FOREIGN KEY (organization_id, business_id)
        REFERENCES app.business (organization_id, id)
);

CREATE INDEX business_assignment_user_active_idx
    ON app.business_user_assignment (organization_id, user_id)
    WHERE status = 'ACTIVE' AND revoked_at IS NULL;

ALTER TABLE app.ledger
    ADD COLUMN business_id UUID;

-- One business per ledger; business.id equals ledger.id for stable non-ambiguous backfill.
INSERT INTO app.business (id, organization_id, name, status, created_at, updated_at)
SELECT
    l.id,
    l.organization_id,
    COALESCE(
        NULLIF(TRIM(l.business_label), ''),
        NULLIF(TRIM(l.display_name), ''),
        'Ledger ' || LEFT(l.id::text, 8)
    ),
    CASE WHEN l.status = 'ACTIVE' THEN 'ACTIVE' ELSE 'ARCHIVED' END,
    l.created_at,
    l.updated_at
FROM app.ledger l;

UPDATE app.ledger SET business_id = id;

ALTER TABLE app.ledger
    ALTER COLUMN business_id SET NOT NULL;

ALTER TABLE app.ledger
    ADD CONSTRAINT ledger_business_fk
        FOREIGN KEY (organization_id, business_id)
        REFERENCES app.business (organization_id, id);

CREATE INDEX ledger_business_idx ON app.ledger (organization_id, business_id);

-- Mirror active ledger grants into business assignments (one business per ledger).
INSERT INTO app.business_user_assignment (
    organization_id, business_id, user_id, business_role, status
)
SELECT
    g.organization_id,
    l.business_id,
    g.user_id,
    CASE g.access_level
        WHEN 'MANAGER' THEN 'LEDGER_LOGGER'
        WHEN 'VIEWER' THEN 'LEDGER_VIEWER'
    END,
    'ACTIVE'
FROM app.ledger_access_grant g
JOIN app.ledger l ON l.organization_id = g.organization_id AND l.id = g.ledger_id
WHERE g.revoked_at IS NULL
ON CONFLICT (organization_id, business_id, user_id) DO NOTHING;