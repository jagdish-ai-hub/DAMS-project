package com.dams.invoiceextract.controller;

import com.dams.invoiceextract.dto.InvoiceExtractResponse;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SaveRequest;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SaveResult;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SavedDetail;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SavedRow;
import com.dams.invoiceextract.service.ExtractedInvoiceService;
import com.dams.invoiceextract.service.InvoiceExtractService;
import java.util.List;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Finance Manager's "Extract invoice" tool: read an Eicher dealer PDF and show the Spares / Lube / Labour detail (rev 98, reading saves nothing);
 * re-check an edited copy and save it as a record (rev 102).
 */
@RestController
@RequestMapping("/api/v1/invoice-extract")
@Tag(name = "Invoice extract (test)", description = "Read an Eicher dealer invoice / warranty-claim PDF and return its tables")
@SecurityRequirement(name = "bearerAuth")
public class InvoiceExtractController {

    private final InvoiceExtractService service;
    private final ExtractedInvoiceService saved;

    public InvoiceExtractController(InvoiceExtractService service, ExtractedInvoiceService saved) {
        this.service = service;
        this.saved = saved;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    @Operation(summary = "Read a PDF and return the header, spares, lube, labour and the self-checks. Posts and stores nothing.")
    public InvoiceExtractResponse extract(@RequestParam("file") MultipartFile file) {
        return service.extract(file);
    }

    @PostMapping("/recheck")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    @Operation(summary = "Re-run the checks on an edited copy of a read document. Stores nothing.")
    public InvoiceExtractResponse recheck(@RequestBody InvoiceExtractResponse document) {
        return saved.recheck(document);
    }

    @PostMapping("/saved")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    @Operation(summary = "Save the (possibly edited) document as a record. Warns instead of saving when the same document number is already saved.")
    public SaveResult save(@RequestBody SaveRequest request) {
        return saved.save(request);
    }

    @GetMapping("/saved")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    @Operation(summary = "The most recent saved invoices of the organization")
    public List<SavedRow> list() {
        return saved.list();
    }

    @GetMapping("/saved/{id}")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    @Operation(summary = "One saved invoice: the saved figures and the figures as first read")
    public SavedDetail get(@PathVariable Long id) {
        return saved.get(id);
    }
}
