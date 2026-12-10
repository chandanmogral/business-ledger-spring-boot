-- Phase 3E: authorized replacement of a user's selected ledgers after provisioning.
-- Adds the admin-write idempotency operation only; access rows keep their V22 shape. Forward-only.

ALTER TABLE app.admin_write_idempotency
    DROP CONSTRAINT admin_write_idempotency_operation_chk;

ALTER TABLE app.admin_write_idempotency
    ADD CONSTRAINT admin_write_idempotency_operation_chk
        CHECK (operation IN (
            'CREATE_BUSINESS', 'CREATE_LEDGER', 'CREATE_INVITATION', 'PROVISION_USER', 'REPLACE_LEDGER_ACCESS'));
