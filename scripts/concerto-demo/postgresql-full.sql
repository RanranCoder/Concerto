-- Apply both scripts atomically to an initialized, empty database.
\set ON_ERROR_STOP on
BEGIN;
\set demo_seed_transaction on
\ir postgresql.sql
\ir postgresql-coverage.sql
COMMIT;
