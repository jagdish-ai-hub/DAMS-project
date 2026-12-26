package com.dams.receiptautofill.service;

import com.dams.invoiceextract.dto.InvoiceExtractResponse;
import com.dams.receiptautofill.dto.AutofillDtos.Fields;
import com.dams.vehicle.entity.Vehicle;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns what the invoice reader found into receipt fields. Nothing is guessed: a value that does not look like what the
 * box expects is left blank for the cashier.
 */
public final class AutofillMapper {

    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(?:\\+?91[- ]?)?([6-9]\\d{9})(?!\\d)");
    private static final Pattern GSTIN = Pattern.compile("\\b\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]\\b");
    private static final Pattern VEHICLE = Pattern.compile("[A-Z]{2}\\d{1,2}[A-Z]{0,3}\\d{4}|\\d{2}BH\\d{4}[A-Z]{1,2}");

    private AutofillMapper() {
    }

    public static Fields map(InvoiceExtractResponse r) {
        boolean claim = "WARRANTY_CLAIM".equals(r.documentType()) || "AMC_CLAIM".equals(r.documentType());
        boolean counter = "SPARES_COUNTER".equals(r.documentType());

        // A claim is billed to Eicher: the customer is the vehicle's owner, and the GST number printed is Eicher's.
        String name = counter ? null : header(r, claim ? "Vehicle Owner" : "Customer");
        String billTo = counter ? header(r, "Bill to (name and address)") : null;
        String phone = mobile(counter ? billTo : header(r, "Contact No."));
        String po = counter ? header(r, "Vehicle No. (Receiver PO No)") : null;
        String vehicleRaw = counter ? po : first(header(r, "Vehicle Reg No."), header(r, "Vehicle Regn No."));
        String vehicle = vehicleRaw == null ? null : Vehicle.normalise(vehicleRaw);
        if (vehicle != null && !VEHICLE.matcher(vehicle).matches()) {
            vehicle = null;
        }
        String gst = claim ? null : gstin(header(r, "Receiver GSTIN"));
        String jobCard = header(r, "Job Card No. (Eicher)");
        if (jobCard != null && !jobCard.matches("\\d{5,20}")) {
            jobCard = null;
        }
        String invoiceNo = first(header(r, "Invoice No."), header(r, "Claim No."));
        BigDecimal amount = total(r, claim ? "Grand total" : counter ? "Total invoice amount" : "Invoice amount");
        if (amount != null && amount.signum() <= 0) {
            amount = null;
        }
        String kind = "WARRANTY_CLAIM".equals(r.documentType()) ? "WARRANTY" : "AMC_CLAIM".equals(r.documentType()) ? "AMC" : null;
        return new Fields(limit(name, 120), phone, vehicle, limit(Vehicle.normalise(header(r, "Chassis No.")), 40), gst, jobCard,
            limit(invoiceNo, 60), amount, kind, billTo, vehicle == null ? po : null);
    }

    /** True when the PDF gave nothing a receipt could use — it is probably not an Eicher invoice. */
    public static boolean isEmpty(Fields f) {
        return f.invoiceNo() == null && f.jobCardNo() == null && f.vehicleNo() == null && f.invoiceAmount() == null;
    }

    private static String header(InvoiceExtractResponse r, String label) {
        return r.header().stream().filter(h -> h.label().equals(label)).map(InvoiceExtractResponse.Field::value)
            .filter(v -> v != null && !v.isBlank()).map(String::strip).findFirst().orElse(null);
    }

    private static BigDecimal total(InvoiceExtractResponse r, String label) {
        return r.totals().stream().filter(t -> t.label().equals(label)).map(InvoiceExtractResponse.Total::value)
            .findFirst().orElse(null);
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    private static String mobile(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = MOBILE.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String gstin(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = GSTIN.matcher(text.toUpperCase());
        return m.find() ? m.group() : null;
    }

    private static String limit(String s, int max) {
        return s == null || s.isBlank() ? null : s.length() > max ? s.substring(0, max) : s;
    }
}
