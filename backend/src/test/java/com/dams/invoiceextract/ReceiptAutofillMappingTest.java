package com.dams.invoiceextract;

import com.dams.invoiceextract.service.InvoiceExtractor;
import com.dams.receiptautofill.dto.AutofillDtos.Fields;
import com.dams.receiptautofill.service.AutofillMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.dams.invoiceextract.InvoiceExtractorTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;

/** Receipt auto-fill (rev 107): what the sanitised dealer PDFs put into the receipt's boxes. */
class ReceiptAutofillMappingTest {

    private final InvoiceExtractor extractor = new InvoiceExtractor();

    private Fields fields(String name) {
        return AutofillMapper.map(extractor.extract(fixture(name), name + ".pdf"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tax_invoice_igst", "tax_invoice_cgst_sgst", "tax_invoice_large_cgst_sgst"})
    void aTaxInvoiceFillsCustomerJobCardInvoiceAndAmount(String name) {
        Fields f = fields(name);

        assertThat(f.customerName()).isNotBlank();
        assertThat(f.jobCardNo()).matches("\\d{10}");
        assertThat(f.invoiceNo()).isNotBlank();
        assertThat(f.invoiceAmount()).isPositive();
        assertThat(f.claimKind()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"warranty_claim", "warranty_claim_deduction", "amc_claim_multipage", "amc_claim_labour_only"})
    void aClaimInvoiceTakesTheVehicleOwnerAsTheCustomerAndNeverEichersGstNumber(String name) {
        Fields f = fields(name);

        assertThat(f.claimKind()).isEqualTo(name.startsWith("amc") ? "AMC" : "WARRANTY");
        assertThat(f.customerName()).isNotBlank().doesNotContain("VE COMMERCIAL");
        assertThat(f.gstNo()).isNull();
        assertThat(f.phone()).isNull();
        assertThat(f.vehicleNo()).isNotBlank();
        assertThat(f.jobCardNo()).matches("\\d{10}");
        assertThat(f.invoiceNo()).isNotBlank();
        assertThat(f.invoiceAmount()).isPositive();
    }

    @Test
    void aCounterSaleShowsTheBillToTextInsteadOfGuessingAName() {
        Fields f = fields("counter_sale_igst_gstin");

        assertThat(f.customerName()).isNull();
        assertThat(f.billToText()).contains("SAMPLE PERSON");
        assertThat(f.phone()).isEqualTo("9000000003");
        assertThat(f.vehicleNo()).isEqualTo("JH00AA0002");
        assertThat(f.gstNo()).isEqualTo("20AAAPC0000C1Z5");
        assertThat(f.jobCardNo()).isNull();
        assertThat(f.invoiceNo()).isEqualTo("7730072604982");
        assertThat(f.invoiceAmount()).isPositive();
    }

    @Test
    void anInvoiceWithNothingChargedLeavesTheAmountBlank() {
        assertThat(fields("nil_warranty_invoice").invoiceAmount()).isNull();
    }
}
