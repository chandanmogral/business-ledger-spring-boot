-- Phase 1 baseline: validates the Flyway pipeline only.
-- Domain tables are added after the Phase 0 contract is finalized.

CREATE SCHEMA IF NOT EXISTS app;

COMMENT ON SCHEMA app IS
    'Reserved namespace for Business Ledger domain objects; no tables in Phase 1.';