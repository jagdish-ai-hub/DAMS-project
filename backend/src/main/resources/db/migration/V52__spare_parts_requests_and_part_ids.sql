-- rev 100: Spare Parts — request tracking, transport cost, request history, and changeable part IDs.
-- ADD-ONLY: three new inv_* tables; no existing row or column changes.
--
--   inv_part_code_history  every earlier ID of a part (EIC2 -> EIC3 ...), so search and uploads find
--                          the part by any ID. Append-only.
--   inv_transfer_cost      transport cost lines of a branch request. Never deleted: a wrong line is voided.
--   inv_transfer_event     append-only history of a request (edits, cost lines, use on a job card).

CREATE TABLE inv_part_code_history (
    id         BIGSERIAL    PRIMARY KEY,
    org_id     BIGINT       NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    part_id    BIGINT       NOT NULL REFERENCES inv_part(id)     ON DELETE RESTRICT,
    old_code   VARCHAR(40)  NOT NULL,
    new_code   VARCHAR(40)  NOT NULL,
    reason     VARCHAR(500) NOT NULL,
    changed_by BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    changed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT inv_part_code_history_diff_chk CHECK (old_code <> new_code)
);

CREATE INDEX inv_part_code_history_part_idx ON inv_part_code_history (part_id);
CREATE INDEX inv_part_code_history_old_idx  ON inv_part_code_history (org_id, old_code);

CREATE TABLE inv_transfer_cost (
    id          BIGSERIAL     PRIMARY KEY,
    org_id      BIGINT        NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    transfer_id BIGINT        NOT NULL REFERENCES inv_transfer(id) ON DELETE RESTRICT,
    cost_date   DATE          NOT NULL,
    amount      NUMERIC(12,2) NOT NULL,
    carrier     VARCHAR(120),
    note        VARCHAR(500),
    created_by  BIGINT        REFERENCES app_user(id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    voided_at   TIMESTAMPTZ,
    voided_by   BIGINT        REFERENCES app_user(id) ON DELETE SET NULL,
    void_reason VARCHAR(500),
    CONSTRAINT inv_transfer_cost_amount_chk CHECK (amount > 0),
    CONSTRAINT inv_transfer_cost_void_chk   CHECK ((voided_at IS NULL) = (void_reason IS NULL))
);

CREATE INDEX inv_transfer_cost_transfer_idx ON inv_transfer_cost (transfer_id);
CREATE INDEX inv_transfer_cost_org_idx      ON inv_transfer_cost (org_id);

CREATE TABLE inv_transfer_event (
    id          BIGSERIAL    PRIMARY KEY,
    org_id      BIGINT       NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    transfer_id BIGINT       NOT NULL REFERENCES inv_transfer(id) ON DELETE RESTRICT,
    event_type  VARCHAR(20)  NOT NULL,
    detail      VARCHAR(1000),
    created_by  BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT inv_transfer_event_type_chk CHECK (event_type IN (
        'EDITED', 'COST_ADDED', 'COST_VOIDED', 'USED'
    ))
);

CREATE INDEX inv_transfer_event_transfer_idx ON inv_transfer_event (transfer_id, id);
CREATE INDEX inv_transfer_event_org_idx      ON inv_transfer_event (org_id);
