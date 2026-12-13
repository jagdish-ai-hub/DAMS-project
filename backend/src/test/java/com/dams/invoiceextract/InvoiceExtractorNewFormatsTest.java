package com.dams.invoiceextract;

import com.dams.invoiceextract.dto.InvoiceExtractResponse;
import com.dams.invoiceextract.dto.InvoiceExtractResponse.Item;
import com.dams.invoiceextract.service.InvoiceExtractor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The formats added in rev 101 — AMC claim-invoices, counter-sale spares invoices, and a 22-page invoice with a
 * lube/labour layout the first fixtures did not have. Same sanitised-PDF method as {@link InvoiceExtractorTest}: names,
 * phones, PAN, GSTIN, addresses, vehicle, chassis and engine numbers replaced; the amounts are the real ones.
 */
class InvoiceExtractorNewFormatsTest {

    private final InvoiceExtractor extractor = new InvoiceExtractor();

    private static String field(InvoiceExtractResponse r, String label) {
        return r.header().stream().filter(f -> f.label().equals(label)).map(InvoiceExtractResponse.Field::value).findFirst().orElse(null);
    }

    private static BigDecimal total(InvoiceExtractResponse r, String label) {
        return r.totals().stream().filter(t -> t.label().equals(label)).map(InvoiceExtractResponse.Total::value).findFirst().orElse(null);
    }

    private static Item byCode(List<Item> items, String code) {
        return items.stream().filter(i -> code.equals(i.code())).findFirst().orElseThrow(() -> new AssertionError("no line " + code));
    }

    private static void assertEvery(BigDecimal actual, String expected) {
        assertThat(actual).isNotNull();
        assertThat(actual).isEqualByComparingTo(expected);
    }

    private InvoiceExtractResponse read(String fixture) {
        InvoiceExtractResponse r = extractor.extract(InvoiceExtractorTest.fixture(fixture), fixture + ".pdf");
        assertThat(r.problems()).as("problems").isEmpty();
        assertThat(r.checks().stream().filter(c -> !c.ok()).toList()).as("failed checks").isEmpty();
        assertThat(r.checksTotal()).isGreaterThan(0);
        return r;
    }

    // ------------------------------------------------------------------------------------------ AMC claim-invoice

    @Test
    void amcClaim_isReadLikeAWarrantyClaim_withLubeAndPartsThatContinueOnTheNextPage() {
        InvoiceExtractResponse r = read("amc_claim_multipage");

        assertThat(r.documentType()).isEqualTo("AMC_CLAIM");
        assertThat(r.documentLabel()).isEqualTo("AMC claim invoice");
        assertThat(r.spares()).hasSize(13);          // 9 on page 1, 4 more on page 2 which repeats no table heading
        assertThat(r.lube()).hasSize(5);
        assertThat(r.labour()).hasSize(3);
        assertThat(field(r, "Claim No.")).isEqualTo("7730Z261100291");
        assertThat(field(r, "Type of claim")).isEqualTo("Service Agreement");
        assertEvery(total(r, "Parts net total"), "15560.16");
        assertEvery(total(r, "Lube net total"), "26344.33");
        assertEvery(total(r, "Grand total"), "50292.85");

        Item filter = byCode(r.spares(), "2224063076");      // part number wraps: 222406307 / 6
        assertThat(filter.hsnSac()).isEqualTo("84099990");
        assertEvery(filter.unitAmount(), "1336.44");
        Item brake = byCode(r.spares(), "IC358385");         // a row from the continuation page
        assertEvery(brake.total(), "2952.00");

        Item oil = byCode(r.lube(), "IM300125L");
        assertThat(oil.hsnSac()).isEqualTo("27101974");
        assertEvery(oil.qty(), "16.00");
        assertEvery(oil.unitAmount(), "388.24");             // printed 388. / 24
        assertEvery(oil.taxable(), "6211.84");
        assertEvery(oil.igst(), "1118.13");
        assertEvery(oil.tds(), "-6.21");                     // printed (6.21)
        assertEvery(oil.total(), "7323.76");

        Item service = byCode(r.labour(), "0121PM350K");
        assertEvery(service.manHr(), "11.07");               // printed 11.0 / 7
        assertEvery(service.ratePerHr(), "355.00");
        assertEvery(service.taxable(), "3929.85");
    }

    @Test
    void amcClaim_withLabourOnly_acceptsManHoursPrintedToTwoDecimals() {
        InvoiceExtractResponse r = read("amc_claim_labour_only");

        assertThat(r.documentType()).isEqualTo("AMC_CLAIM");
        assertThat(r.spares()).isEmpty();
        assertThat(r.lube()).isEmpty();
        assertThat(r.labour()).hasSize(1);
        Item courier = r.labour().get(0);
        assertThat(courier.code()).isEqualTo("0117444452");          // 0117444 / 452 on two lines; "FAILED" beside it is description
        assertThat(courier.description()).isEqualTo("COURIER CHARGES - FAILED PART TO PLANT");
        assertEvery(courier.manHr(), "3.67");                // really 3.672: 3.67 x 355.00 is 1302.85 but 1303.56 is billed
        assertEvery(courier.taxable(), "1303.56");
        assertEvery(courier.total(), "1512.13");
        assertEvery(total(r, "Grand total"), "1512.13");
    }

    // ------------------------------------------------------------------------------------------ warranty claim, "Ded. in Amt"

    @Test
    void warrantyClaim_labourLineWithADeduction_checksTaxableAfterTheDeduction() {
        InvoiceExtractResponse r = read("warranty_claim_deduction");

        assertThat(r.documentType()).isEqualTo("WARRANTY_CLAIM");
        assertThat(r.spares()).hasSize(2);
        assertThat(r.labour()).hasSize(4);
        Item deputation = r.labour().stream().filter(i -> i.description().startsWith("Deputation")).findFirst().orElseThrow();
        assertEvery(deputation.manHr(), "5.00");
        assertEvery(deputation.ratePerHr(), "200.00");
        assertEvery(deputation.discount(), "-750.00");       // 5 hr x 200 = 1000, less the 750 deduction
        assertEvery(deputation.taxable(), "250.00");
        assertEvery(total(r, "Grand total"), "6164.61");
    }

    // ------------------------------------------------------------------------------------------ counter-sale spares invoice

    @Test
    void counterSaleInvoice_isReadWithItsTaxLinesRoundOffAndHsnSummary() {
        InvoiceExtractResponse r = read("counter_sale_igst");

        assertThat(r.documentType()).isEqualTo("SPARES_COUNTER");
        assertThat(r.documentLabel()).isEqualTo("Counter-sale spares invoice (IGST)");
        assertThat(r.spares()).hasSize(1);
        Item def = r.spares().get(0);
        assertThat(def.code()).isEqualTo("IM300858L");       // part number wraps over three lines: IM300858 / L(310210 / 90)
        assertThat(def.hsnSac()).isEqualTo("31021090");
        assertThat(def.description()).isEqualTo("EICHER Mile MAX DEF 1/20 L/(S1)");
        assertThat(def.uom()).isEqualTo("NOS");
        assertEvery(def.qty(), "20.00");
        assertEvery(def.unitAmount(), "66.10");
        assertEvery(def.taxable(), "1322.00");
        assertEvery(def.gstRate(), "18");

        assertThat(field(r, "Invoice No.")).isEqualTo("7730072604980");
        assertThat(field(r, "Invoice Date")).isEqualTo("07.12.2026");
        assertThat(field(r, "Vehicle No. (Receiver PO No)")).isEqualTo("TG00AA0001");
        assertThat(field(r, "Place of Supply")).isEqualTo("Telangana");
        assertEvery(total(r, "Sub total amount"), "1559.96");
        assertEvery(total(r, "Round off"), "0.04");
        assertEvery(total(r, "Total invoice amount"), "1560");
        assertThat(r.hsnSummary()).hasSize(1);
        assertThat(r.checks()).anyMatch(c -> c.name().contains("round off") && c.ok());
    }

    @Test
    void counterSaleInvoice_readsTheReceiverGstinAndPan() {
        InvoiceExtractResponse r = read("counter_sale_igst_gstin");

        assertThat(r.spares()).hasSize(1);
        assertThat(r.spares().get(0).code()).isEqualTo("IM300205");
        assertThat(r.spares().get(0).hsnSac()).isEqualTo("38200000");
        assertEvery(r.spares().get(0).qty(), "2.00");
        assertEvery(r.spares().get(0).taxable(), "533.90");
        assertThat(field(r, "Receiver GSTIN")).isEqualTo("20AAAPC0000C1Z5");
        assertThat(field(r, "PAN No.")).isEqualTo("AAAPC0000C");
        assertEvery(total(r, "Total invoice amount"), "630");
    }

    // ------------------------------------------------------------------------------------------ 22-page invoice

    @Test
    void largeCgstSgstInvoice_readsEveryLine_andCompletesAnAmountThePdfCutShort() {
        InvoiceExtractResponse r = read("tax_invoice_large_cgst_sgst");

        assertThat(r.documentLabel()).isEqualTo("Tax invoice (CGST + SGST)");
        assertThat(r.spares()).hasSize(248);
        assertThat(r.lube()).hasSize(3);
        assertThat(r.labour()).hasSize(27);              // this labour table has a KFC column, so seven amounts a row
        assertThat(r.checksTotal()).isGreaterThan(800);

        Item cab = byCode(r.spares(), "CT6266");         // the PDF prints the taxable amount as 660,152.5 (last digit cut off)
        assertEvery(cab.taxable(), "660152.54");
        assertEvery(cab.cgst(), "59413.73");
        assertEvery(cab.total(), "778980.00");
        assertThat(r.checks()).anyMatch(c -> c.ok() && c.name().contains("PDF cut it short"));

        Item rearGrill = byCode(r.labour(), "0117140099");
        assertEvery(rearGrill.taxable(), "3500.13");
        assertEvery(rearGrill.kfc(), "0.00");
        assertEvery(rearGrill.total(), "4130.15");
    }

}
