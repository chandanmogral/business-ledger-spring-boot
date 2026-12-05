-- Binds the session write slot to the exact frozen request (path, body, kind, scope).
ALTER TABLE web_bff.session
    ADD COLUMN IF NOT EXISTS ambiguous_write_request_digest TEXT NULL;

COMMENT ON COLUMN web_bff.session.ambiguous_write_request_digest IS
    'SHA-256 hex digest of the reserved financial write identity; cleared with slot and ciphertext on client ack or definitive rejection.';