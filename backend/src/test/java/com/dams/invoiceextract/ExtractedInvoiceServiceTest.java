package com.dams.invoiceextract;

import com.dams.common.exception.DamsException;
import com.dams.common.security.BranchScope;
import com.dams.config.TenantContext;
import com.dams.invoiceextract.dto.InvoiceExtractResponse;
import com.dams.invoiceextract.dto.InvoiceExtractResponse.Item;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SaveRequest;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SaveResult;
import com.dams.invoiceextract.entity.ExtractedInvoice;
import com.dams.invoiceextract.repository.ExtractedInvoiceRepository;
import com.dams.invoiceextract.service.ExtractedInvoiceService;
import com.dams.invoiceextract.service.InvoiceExtractor;
import com.dams.user.repository.AppUserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Saving what the Extract invoice tool read, with or without edits (rev 102). The checks are re-run on the server. */
class ExtractedInvoiceServiceTest {

    private final InvoiceExtractor extractor = new InvoiceExtractor();
    private final ExtractedInvoiceRepository repo = mock(ExtractedInvoiceRepository.class);
    private final BranchScope scope = mock(BranchScope.class);
    private ExtractedInvoiceService service;

    @BeforeEach
    void setUp() {
        TenantContext.setOrgId(1L);
        when(scope.currentUserId()).thenReturn(9L);
        when(repo.save(any(ExtractedInvoice.class))).thenAnswer(inv -> {
            ExtractedInvoice e = inv.getArgument(0);
            e.setId(42L);
            return e;
        });
        service = new ExtractedInvoiceService(repo, mock(AppUserRepository.class), scope, extractor, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private InvoiceExtractResponse read(String fixture) {
        return extractor.extract(InvoiceExtractorTest.fixture(fixture), fixture + ".pdf");
    }

    private static InvoiceExtractResponse withSpares(InvoiceExtractResponse r, List<Item> spares) {
        return new InvoiceExtractResponse(r.fileName(), r.documentType(), r.documentLabel(), r.header(), spares, r.lube(), r.labour(), r.freeItems(),
            r.totals(), r.hsnSummary(), r.checks(), r.problems(), r.checksPassed(), r.checksTotal());
    }

    /** The same document with the first spares line's taxable and total amounts changed. */
    private static InvoiceExtractResponse editedTotal(InvoiceExtractResponse r, String newTotal) {
        List<Item> spares = new ArrayList<>(r.spares());
        Item i = spares.get(0);
        spares.set(0, new Item(i.page(), i.sno(), i.code(), i.hsnSac(), i.gstRate(), i.description(), i.qty(), i.uom(), i.manHr(), i.ratePerHr(),
            i.unitAmount(), i.discount(), i.handling(), new BigDecimal(newTotal), i.cgst(), i.sgst(), i.igst(), i.kfc(), i.tds(), new BigDecimal(newTotal)));
        return withSpares(r, spares);
    }

    @Test
    void savingAnUneditedRead_keepsTheRecord_flagsItNotEdited_andRunsTheChecksItself() {
        InvoiceExtractResponse r = read("counter_sale_igst");
        // the browser claims everything passed; the server does not believe it
        InvoiceExtractResponse claimed = new InvoiceExtractResponse(r.fileName(), r.documentType(), r.documentLabel(), r.header(), r.spares(), r.lube(),
            r.labour(), r.freeItems(), r.totals(), r.hsnSummary(), List.of(), List.of(), 999, 999);

        SaveResult res = service.save(new SaveRequest(r, claimed, false));

        assertThat(res.saved()).isTrue();
        assertThat(res.id()).isEqualTo(42L);
        ArgumentCaptor<ExtractedInvoice> saved = ArgumentCaptor.forClass(ExtractedInvoice.class);
        verify(repo).save(saved.capture());
        ExtractedInvoice e = saved.getValue();
        assertThat(e.getOrgId()).isEqualTo(1L);
        assertThat(e.getSavedBy()).isEqualTo(9L);
        assertThat(e.isEdited()).isFalse();
        assertThat(e.getDocNo()).isEqualTo("7730072604980");
        assertThat(e.getVehicleNo()).isEqualTo("TG00AA0001");
        assertThat(e.getGrandTotal()).isEqualByComparingTo("1560");
        assertThat(e.getChecksTotal()).isEqualTo(r.checksTotal());
        assertThat(e.getChecksPassed()).isEqualTo(r.checksPassed());
        assertThat(e.getSavedJson()).contains("IM300858L");
        assertThat(e.getReadJson()).contains("IM300858L");
    }

    @Test
    void anEditedCopy_isFlaggedEdited_andItsChecksReflectTheEdit() {
        InvoiceExtractResponse r = read("tax_invoice_igst");
        assertThat(r.checksPassed()).isEqualTo(r.checksTotal());

        service.save(new SaveRequest(r, editedTotal(r, "1651.99"), false));

        ArgumentCaptor<ExtractedInvoice> saved = ArgumentCaptor.forClass(ExtractedInvoice.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().isEdited()).isTrue();
        assertThat(saved.getValue().getChecksPassed()).isLessThan(saved.getValue().getChecksTotal());     // saved with its warnings, not blocked
        assertThat(saved.getValue().getSavedJson()).contains("1651.99");
        assertThat(saved.getValue().getReadJson()).contains("1651.49");
    }

    @Test
    void recheck_failsAnEditedAmount_andPassesTheOriginal_forEveryDocumentFamily() {
        for (String fixture : List.of("tax_invoice_igst", "tax_invoice_cgst_sgst", "warranty_claim", "amc_claim_multipage", "counter_sale_igst",
            "warranty_claim_deduction", "tax_invoice_large_cgst_sgst")) {
            InvoiceExtractResponse r = read(fixture);
            InvoiceExtractResponse same = service.recheck(r);
            assertThat(same.checks().stream().filter(c -> !c.ok()).toList()).as(fixture + " unedited").isEmpty();
            assertThat(same.checksTotal()).as(fixture).isGreaterThan(0);

            InvoiceExtractResponse bad = service.recheck(editedTotal(r, "123456.78"));
            assertThat(bad.checksPassed()).as(fixture + " edited").isLessThan(bad.checksTotal());
        }
    }

    @Test
    void aDocumentNumberThatIsAlreadySaved_isWarnedAbout_untilTheCopyIsConfirmed() {
        InvoiceExtractResponse r = read("counter_sale_igst");
        ExtractedInvoice old = new ExtractedInvoice();
        old.setId(7L);
        old.setDocumentType("SPARES_COUNTER");
        old.setDocumentLabel("Counter-sale spares invoice (IGST)");
        old.setFileName("old.pdf");
        old.setDocNo("7730072604980");
        when(repo.findByOrgIdAndDocumentTypeAndDocNoOrderByIdDesc(1L, "SPARES_COUNTER", "7730072604980")).thenReturn(List.of(old));

        SaveResult warned = service.save(new SaveRequest(r, r, false));

        assertThat(warned.saved()).isFalse();
        assertThat(warned.duplicates()).hasSize(1);
        assertThat(warned.duplicates().get(0).id()).isEqualTo(7L);
        verify(repo, never()).save(any());

        SaveResult confirmed = service.save(new SaveRequest(r, r, true));

        assertThat(confirmed.saved()).isTrue();
        verify(repo).save(any(ExtractedInvoice.class));
    }

    @Test
    void aDocumentThatIsNotOneOfTheFormats_isRefused() {
        InvoiceExtractResponse other = new InvoiceExtractResponse("x.pdf", "OTHER", "x", List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), 0, 0);

        assertThatThrownBy(() -> service.save(new SaveRequest(other, other, false))).isInstanceOf(DamsException.class);
        assertThatThrownBy(() -> service.save(new SaveRequest(null, null, false))).isInstanceOf(DamsException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void openingASavedRecordOfAnotherOrganization_isNotFound() {
        when(repo.findByIdAndOrgId(eq(5L), anyLong())).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> service.get(5L)).isInstanceOf(DamsException.class);
        verify(repo, never()).findById(anyLong());
    }
}
