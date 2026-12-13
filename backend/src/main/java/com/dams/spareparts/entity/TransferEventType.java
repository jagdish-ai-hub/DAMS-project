package com.dams.spareparts.entity;

/** What a row of a request's history records. Mirrors the CHECK on inv_transfer_event.event_type. */
public enum TransferEventType {
    /** The request's quantity, supplying branch, job card or note was changed. */
    EDITED,
    COST_ADDED,
    COST_VOIDED,
    /** The received part was used on a job card from this request. */
    USED
}
