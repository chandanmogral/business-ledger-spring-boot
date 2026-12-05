-- Encrypted in-flight financial write snapshot for ambiguous client outcomes (per BFF session).
ALTER TABLE web_bff.session
    ADD COLUMN IF NOT EXISTS ambiguous_write_ciphertext BYTEA;