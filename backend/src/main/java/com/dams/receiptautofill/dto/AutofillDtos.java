package com.dams.receiptautofill.dto;

import com.dams.jobcard.dto.JobCardSearchHit;

import java.math.BigDecimal;
import java.util.List;

/** Receipt auto-fill trial (rev 107). */
public final class AutofillDtos {

    private AutofillDtos() {
    }

    public record Status(boolean enabled) {
    }

    /**
     * What the popup starts from. Blank means "not on the document" — nothing is guessed.
     *
     * @param claimKind  WARRANTY or AMC for a claim invoice, else null
     * @param billToText a counter sale prints name and address together, so it is shown, not filled
     * @param poNumber   a counter sale's receiver PO number when it does not look like a vehicle number
     */
    public record Fields(String customerName, String phone, String vehicleNo, String chassisNo, String gstNo, String jobCardNo,
                         String invoiceNo, BigDecimal invoiceAmount, String claimKind, String billToText, String poNumber) {
    }

    public record ReadResult(Long readId, String documentType, String documentLabel, Fields fields, int checksPassed,
                             int checksTotal, List<String> problems) {
    }

    public record MatchRequest(String customerName, String phone, String vehicleNo, String jobCardNo, String invoiceNo) {
    }

    /** The vehicle number is already on record under this customer. */
    public record VehicleMatch(Long vehicleId, String vehicleNo, Long customerId, String customerName, String phone,
                               String gstNo, boolean sameName) {
    }

    /** A customer with the same mobile or a like name; the cashier decides. */
    public record Candidate(Long customerId, String name, String phone, String gstNo, String matchedOn, boolean sameName) {
    }

    /**
     * @param jobCard       a job card at the cashier's branch with this number, offered for linking
     * @param jobCardNote   why a job card with this number cannot be linked (another branch, closed claim)
     * @param invoiceOn     receipts that already carry this invoice number
     */
    public record MatchResult(VehicleMatch vehicle, List<Candidate> candidates, JobCardSearchHit jobCard, String jobCardNote,
                              List<String> invoiceOn) {
    }

    public record Outcome(boolean confirmed, List<String> changed) {
    }

    public record Stats(long read, long failed, long confirmedUnchanged, long confirmedChanged, long skipped) {
    }
}
