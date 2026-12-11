-- Usernames are unique within a sign-in scope instead of globally. A scope is one organization (its non-revoked
-- members) or the platform realm (users with an active platform-admin grant). Sign-in always names its scope (the
-- organization slug), so the same username may exist in different organizations. Login email stays globally unique.
--
-- Enforced by triggers, because the username lives on app_user while scope membership lives in other tables. Each
-- check takes a transaction-scoped advisory lock per scope, so concurrent writes into one scope are serialized.
-- A conflict raises unique_violation (23505) naming the constraint organization_username_unique.
-- Forward-only. Existing data was globally unique, so it already satisfies the per-scope rule.

DROP INDEX IF EXISTS app.app_user_login_username_lower_idx;

CREATE INDEX app_user_login_username_lower_lookup_idx
    ON app.app_user (lower(login_username))
    WHERE login_username IS NOT NULL;

CREATE FUNCTION app.assert_username_unique_in_scopes(p_user_id UUID) RETURNS VOID
    LANGUAGE plpgsql AS
$$
DECLARE
    v_username TEXT;
    v_org      UUID;
BEGIN
    SELECT lower(login_username) INTO v_username FROM app.app_user WHERE id = p_user_id;
    IF v_username IS NULL THEN
        RETURN;
    END IF;

    FOR v_org IN
        SELECT organization_id FROM app.organization_membership
        WHERE user_id = p_user_id AND status <> 'REVOKED'
        ORDER BY organization_id
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('organization-username:' || v_org::TEXT, 0));
        IF EXISTS (
            SELECT 1
            FROM app.organization_membership m
            JOIN app.app_user u ON u.id = m.user_id
            WHERE m.organization_id = v_org
              AND m.status <> 'REVOKED'
              AND m.user_id <> p_user_id
              AND lower(u.login_username) = v_username
        ) THEN
            RAISE EXCEPTION 'organization_username_unique: username is already used in this organization'
                USING ERRCODE = 'unique_violation', CONSTRAINT = 'organization_username_unique';
        END IF;
    END LOOP;

    IF EXISTS (
        SELECT 1 FROM app.platform_admin_grant
        WHERE user_id = p_user_id AND enabled AND revoked_at IS NULL
    ) THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('platform-username', 0));
        IF EXISTS (
            SELECT 1
            FROM app.platform_admin_grant g
            JOIN app.app_user u ON u.id = g.user_id
            WHERE g.enabled AND g.revoked_at IS NULL
              AND g.user_id <> p_user_id
              AND lower(u.login_username) = v_username
        ) THEN
            RAISE EXCEPTION 'organization_username_unique: username is already used by another platform administrator'
                USING ERRCODE = 'unique_violation', CONSTRAINT = 'organization_username_unique';
        END IF;
    END IF;
END;
$$;

CREATE FUNCTION app.username_scope_guard() RETURNS TRIGGER
    LANGUAGE plpgsql AS
$$
BEGIN
    PERFORM app.assert_username_unique_in_scopes(NEW.user_id);
    RETURN NULL;
END;
$$;

CREATE FUNCTION app.username_change_guard() RETURNS TRIGGER
    LANGUAGE plpgsql AS
$$
BEGIN
    PERFORM app.assert_username_unique_in_scopes(NEW.id);
    RETURN NULL;
END;
$$;

CREATE TRIGGER organization_membership_username_scope
    AFTER INSERT OR UPDATE OF user_id, organization_id, status ON app.organization_membership
    FOR EACH ROW WHEN (NEW.status <> 'REVOKED')
    EXECUTE FUNCTION app.username_scope_guard();

CREATE TRIGGER platform_admin_grant_username_scope
    AFTER INSERT OR UPDATE OF user_id, enabled, revoked_at ON app.platform_admin_grant
    FOR EACH ROW WHEN (NEW.enabled AND NEW.revoked_at IS NULL)
    EXECUTE FUNCTION app.username_scope_guard();

CREATE TRIGGER app_user_username_scope
    AFTER UPDATE OF login_username ON app.app_user
    FOR EACH ROW WHEN (NEW.login_username IS DISTINCT FROM OLD.login_username)
    EXECUTE FUNCTION app.username_change_guard();
