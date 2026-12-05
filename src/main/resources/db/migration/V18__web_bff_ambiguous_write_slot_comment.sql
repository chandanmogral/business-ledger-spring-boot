-- Clarify slot lifecycle after V17 client-ack and legacy-slot reconciliation (does not rewrite V16 migration text in history).
COMMENT ON COLUMN web_bff.session.ambiguous_write_slot_key IS
    'Reserved idempotency key for the single open financial write on this session; cleared on client DELETE ack, explicit abandon after reconciliation, or definitive pre-commit rejection.';