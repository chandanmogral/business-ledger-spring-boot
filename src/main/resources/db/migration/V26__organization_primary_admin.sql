-- Records which user is an organization's primary administrator: the first administrator provisioned at platform
-- registration. The platform edit screen shows and edits this person's contact details; their username is fixed.
-- Forward-only. Existing organizations are backfilled with their earliest ORG_ADMIN membership, when there is one.

ALTER TABLE app.organization
    ADD COLUMN primary_admin_user_id UUID REFERENCES app.app_user (id);

UPDATE app.organization o
SET primary_admin_user_id = first_admin.user_id
FROM (
    SELECT DISTINCT ON (m.organization_id) m.organization_id, m.user_id
    FROM app.organization_membership m
    WHERE m.org_role = 'ORG_ADMIN'
    ORDER BY m.organization_id, m.created_at, m.id
) first_admin
WHERE first_admin.organization_id = o.id
  AND o.system_reserved = FALSE;
