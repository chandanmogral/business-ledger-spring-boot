-- One in-flight/ambiguous financial write slot per BFF session (CAS with idempotency key).
ALTER TABLE web_bff.session
    ADD COLUMN IF NOT EXISTS ambiguous_write_slot_key TEXT NULL;

COMMENT ON COLUMN web_bff.session.ambiguous_write_slot_key IS
    'Reserved idempotency key for the single open financial write on this session; cleared on success, abandon, or definitive pre-commit rejection.';