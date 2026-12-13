package com.dams.invoiceextract.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request / response shapes for saving an extracted invoice (rev 102). */
public final class SavedInvoiceDtos {

    private SavedInvoiceDtos() {
    }

    /**
     * {@code read} is the document exactly as the reader returned it; {@code invoice} is what is to be saved (the same,
     * or edited). The server compares the two to flag an edit, and re-runs the checks itself on {@code invoice}.
     * {@code confirmDuplicate} says the person has seen that this document number is already saved and wants another copy.
     */
    public record SaveRequest(InvoiceExtractResponse read, InvoiceExtractResponse invoice, boolean confirmDuplicate) {
    }

    /** {@code saved} is false when the same document number is already saved and the person has not confirmed yet. */
    public record SaveResult(boolean saved, Long id, List<SavedRow> duplicates) {
    }

    public record SavedRow(Long id, String documentType, String documentLabel, String fileName, String docNo, String jobCardNo, String vehicleNo,
                           BigDecimal grandTotal, int checksPassed, int checksTotal, boolean edited, String savedByName, Instant savedAt) {
    }

    /** A saved record opened again: the saved figures, and the figures as first read so the edits can be seen. */
    public record SavedDetail(SavedRow row, InvoiceExtractResponse invoice, InvoiceExtractResponse read) {
    }
}
