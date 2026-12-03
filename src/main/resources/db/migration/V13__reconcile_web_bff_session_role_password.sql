-- Reconcile web_bff_session login password with the current Flyway placeholder.
-- Fresh databases: same as V12. Existing V12 volumes: fixes stale passwords when local/test
-- fixed defaults or a deployment secret no longer match the role after policy changes.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'web_bff_session') THEN
        ALTER ROLE web_bff_session WITH LOGIN PASSWORD '${web_bff_role_password}';
    END IF;
END
$$;