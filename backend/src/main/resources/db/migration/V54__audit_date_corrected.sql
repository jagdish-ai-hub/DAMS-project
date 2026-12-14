-- rev 103: an Accountant or Finance Manager can correct the transaction date of a line (or of a cash
-- movement) on a reviewed document — e.g. a cashier typed 16 Dec instead of 16 Nov. Each correction is
-- audited as DATE_CORRECTED (who, old date, new date, reason). The audit table restricts event types,
-- so the new one must be allowed here. No other table changes.
ALTER TABLE audit_event DROP CONSTRAINT audit_event_event_type_chk;
ALTER TABLE audit_event ADD CONSTRAINT audit_event_event_type_chk CHECK (event_type IN (
    'CREATED', 'SUBMITTED', 'VERIFIED', 'APPROVED', 'QUERIED', 'REJECTED',
    'CLOSED', 'OVERRIDE', 'LINE_ADDED', 'SETTLED', 'CATEGORY_CHANGED', 'CLAIM_TYPE_CHANGED',
    'TRANSFERRED_TO_CLAIM', 'APPROVAL_REQUESTED', 'PRE_APPROVED', 'ROLE_SWITCHED',
    'JOB_CARD_CUSTOMER_ATTACHED', 'STATUS_CHANGED', 'CASH_REOPENED', 'VEHICLE_MOVED',
    'SPARE_PERMISSIONS_CHANGED', 'DATE_CORRECTED'
));
