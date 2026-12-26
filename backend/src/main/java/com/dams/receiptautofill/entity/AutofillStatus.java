package com.dams.receiptautofill.entity;

/** READ until the cashier answers the popup; FAILED when the PDF could not be used. */
public enum AutofillStatus {
    READ, FAILED, CONFIRMED, SKIPPED
}
