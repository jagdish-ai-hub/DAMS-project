package com.dams.receiptautofill.controller;

import com.dams.receiptautofill.dto.AutofillDtos.MatchRequest;
import com.dams.receiptautofill.dto.AutofillDtos.MatchResult;
import com.dams.receiptautofill.dto.AutofillDtos.Outcome;
import com.dams.receiptautofill.dto.AutofillDtos.ReadResult;
import com.dams.receiptautofill.dto.AutofillDtos.Status;
import com.dams.receiptautofill.service.ReceiptAutofillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Receipt auto-fill trial (rev 107): Cashier only, and only where the organization's flag is on. */
@RestController
@RequestMapping("/api/v1/receipt-autofill")
@Tag(name = "Receipt auto-fill (trial)", description = "Fill New Receipt from an Eicher invoice PDF")
@SecurityRequirement(name = "bearerAuth")
@PreAuthorize("hasAuthority('CASHIER')")
public class ReceiptAutofillController {

    private final ReceiptAutofillService service;

    public ReceiptAutofillController(ReceiptAutofillService service) {
        this.service = service;
    }

    @GetMapping("/status")
    @Operation(summary = "Is the trial on for this organization?")
    public Status status() {
        return new Status(service.enabled());
    }

    @PostMapping(value = "/read", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Read an invoice PDF into receipt fields. Creates no receipt or customer.")
    public ReadResult read(@RequestParam("file") MultipartFile file) {
        return service.read(file);
    }

    @PostMapping("/match")
    @Operation(summary = "Which customer, vehicle, job card and receipts the values already match")
    public MatchResult match(@RequestBody MatchRequest request) {
        return service.match(request);
    }

    @PostMapping("/read/{id}/outcome")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Record whether the cashier confirmed the popup and which fields they changed")
    public void outcome(@PathVariable Long id, @RequestBody Outcome outcome) {
        service.outcome(id, outcome);
    }
}
