-- rev 102: Extract invoice — "Save" after reading (and optionally editing) an Eicher dealer PDF.
-- ADD-ONLY: one new table; no existing row or column changes. The PDF itself is NOT stored — only what was read.
--
--   read_json   what the reader found in the PDF, exactly as shown before any edit
--   saved_json  what the Finance Manager saved (equal to read_json when nothing was edited)
--   The searchable facts (document no., job card, vehicle, amount, check result) are copied into columns so the
--   "Saved invoices" list does not have to open the JSON. Checks are always re-run on the server at save time.
-- A saved record is never updated or deleted from the screen; a corrected copy is saved as a new record.

CREATE TABLE extracted_invoice (
    id              BIGSERIAL     PRIMARY KEY,
    org_id          BIGINT        NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    document_type   VARCHAR(20)   NOT NULL,
    document_label  VARCHAR(80)   NOT NULL,
    file_name       VARCHAR(255)  NOT NULL,
    doc_no          VARCHAR(60),
    job_card_no     VARCHAR(60),
    vehicle_no      VARCHAR(40),
    grand_total     NUMERIC(14,2),
    checks_passed   INT           NOT NULL,
    checks_total    INT           NOT NULL,
    edited          BOOLEAN       NOT NULL,
    read_json       TEXT          NOT NULL,
    saved_json      TEXT          NOT NULL,
    saved_by        BIGINT        REFERENCES app_user(id) ON DELETE SET NULL,
    saved_at        TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    CONSTRAINT extracted_invoice_type_chk CHECK (document_type IN ('TAX_INVOICE', 'WARRANTY_CLAIM', 'AMC_CLAIM', 'SPARES_COUNTER')),
    CONSTRAINT extracted_invoice_checks_chk CHECK (checks_passed >= 0 AND checks_total >= checks_passed)
);

CREATE INDEX extracted_invoice_org_saved_idx ON extracted_invoice (org_id, saved_at DESC);
CREATE INDEX extracted_invoice_docno_idx     ON extracted_invoice (org_id, document_type, doc_no);
