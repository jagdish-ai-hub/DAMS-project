-- rev 106: Spare Parts — stock type (New / Used / Float / Other), quality, float issue & return, bin changes.
--
-- A stock line is now branch + part + type + quality (it was branch + part), so a branch can hold New and Used units of
-- the same part separately, each with its own bin. Every existing row becomes New / New: the columns have those
-- defaults, and no quantity changes. Only inv_* tables are touched.

ALTER TABLE inv_stock ADD COLUMN part_type VARCHAR(10) NOT NULL DEFAULT 'NEW';
ALTER TABLE inv_stock ADD COLUMN quality   VARCHAR(20) NOT NULL DEFAULT 'NEW';
ALTER TABLE inv_stock ADD CONSTRAINT inv_stock_type_chk CHECK (part_type IN ('NEW', 'USED', 'FLOAT', 'OTHER'));
ALTER TABLE inv_stock ADD CONSTRAINT inv_stock_quality_chk
    CHECK (quality IN ('NEW', 'SAME_AS_NEW', 'GOOD', 'OTHERS', 'EMERGENCY_ONLY'));
-- The one-line-per-part rule is widened to one line per part, type and quality.
ALTER TABLE inv_stock DROP CONSTRAINT inv_stock_branch_part_uq;
ALTER TABLE inv_stock ADD CONSTRAINT inv_stock_line_uq UNIQUE (branch_id, part_id, part_type, quality);

ALTER TABLE inv_movement ADD COLUMN part_type VARCHAR(10) NOT NULL DEFAULT 'NEW';
ALTER TABLE inv_movement ADD COLUMN quality   VARCHAR(20) NOT NULL DEFAULT 'NEW';
ALTER TABLE inv_movement DROP CONSTRAINT inv_movement_type_chk;
ALTER TABLE inv_movement ADD CONSTRAINT inv_movement_type_chk CHECK (movement_type IN (
    'UPLOAD_ADD', 'UPLOAD_SET', 'MANUAL_ADD', 'CORRECTION', 'BILLED', 'TRANSFER_OUT', 'TRANSFER_IN',
    'FLOAT_ISSUE', 'FLOAT_RETURN', 'RECLASSIFY'
));

ALTER TABLE inv_transfer ADD COLUMN part_type VARCHAR(10) NOT NULL DEFAULT 'NEW';
ALTER TABLE inv_transfer ADD COLUMN quality   VARCHAR(20) NOT NULL DEFAULT 'NEW';

-- Float parts lent to the showroom. Open while quantity > qty_returned + qty_lost.
CREATE TABLE inv_float_issue (
    id              BIGSERIAL    PRIMARY KEY,
    org_id          BIGINT       NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    branch_id       BIGINT       NOT NULL REFERENCES branch(id)       ON DELETE RESTRICT,
    part_id         BIGINT       NOT NULL REFERENCES inv_part(id)     ON DELETE RESTRICT,
    quality         VARCHAR(20)  NOT NULL,
    quantity        INTEGER      NOT NULL,
    issued_to       VARCHAR(120) NOT NULL,
    purpose         VARCHAR(500),
    expected_return DATE,
    issued_by       BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    issued_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    qty_returned    INTEGER      NOT NULL DEFAULT 0,
    qty_lost        INTEGER      NOT NULL DEFAULT 0,
    lost_reason     VARCHAR(500),
    closed_by       BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    closed_at       TIMESTAMPTZ,
    CONSTRAINT inv_float_qty_chk CHECK (quantity > 0 AND qty_returned >= 0 AND qty_lost >= 0
        AND qty_returned + qty_lost <= quantity),
    CONSTRAINT inv_float_lost_chk CHECK (qty_lost = 0 OR lost_reason IS NOT NULL)
);

CREATE INDEX inv_float_issue_org_idx  ON inv_float_issue (org_id, id DESC);
CREATE INDEX inv_float_issue_part_idx ON inv_float_issue (part_id);

CREATE TABLE inv_bin_change (
    id          BIGSERIAL    PRIMARY KEY,
    org_id      BIGINT       NOT NULL REFERENCES organization(id) ON DELETE RESTRICT,
    branch_id   BIGINT       NOT NULL REFERENCES branch(id)       ON DELETE RESTRICT,
    part_id     BIGINT       NOT NULL REFERENCES inv_part(id)     ON DELETE RESTRICT,
    part_type   VARCHAR(10)  NOT NULL,
    quality     VARCHAR(20)  NOT NULL,
    old_bin     VARCHAR(60),
    new_bin     VARCHAR(60),
    changed_by  BIGINT       REFERENCES app_user(id) ON DELETE SET NULL,
    acting_role VARCHAR(50),
    changed_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX inv_bin_change_part_idx ON inv_bin_change (org_id, part_id);
