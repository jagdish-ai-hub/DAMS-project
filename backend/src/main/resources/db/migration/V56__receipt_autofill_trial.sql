-- rev 107: Receipt auto-fill from an invoice PDF — a trial behind a feature flag.
-- ADD-ONLY: one column (OFF by default) and one new table; no existing row changes except the flag below.

ALTER TABLE organization ADD COLUMN receipt_autofill_enabled BOOLEAN NOT NULL DEFAULT FALSE;

-- The trial starts on the demo dealership only: the oldest organization (the V5 demo, renamed since), chosen by age
-- like V46, never by name or id. The Super Admin switches it for any organization afterwards.
UPDATE organization SET receipt_autofill_enabled = TRUE
WHERE id = (SELECT id FROM organization ORDER BY created_at, id LIMIT 1);

-- One row per PDF a cashier read, to judge the trial: did it read, and what did the cashier change.
-- No customer details are kept here.
CREATE TABLE receipt_autofill_read (
    id              BIGSERIAL     PRIMARY KEY,
    org_id          BIGINT        NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    branch_id       BIGINT        NOT NULL REFERENCES branch(id) ON DELETE RESTRICT,
    user_id         BIGINT        REFERENCES app_user(id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    file_name       VARCHAR(255)  NOT NULL,
    document_type   VARCHAR(20),
    status          VARCHAR(10)   NOT NULL,
    checks_passed   INT           NOT NULL DEFAULT 0,
    checks_total    INT           NOT NULL DEFAULT 0,
    error_message   VARCHAR(500),
    changed_fields  VARCHAR(300),
    CONSTRAINT receipt_autofill_read_status_chk CHECK (status IN ('READ', 'FAILED', 'CONFIRMED', 'SKIPPED'))
);

CREATE INDEX receipt_autofill_read_org_idx ON receipt_autofill_read (org_id, created_at DESC);
