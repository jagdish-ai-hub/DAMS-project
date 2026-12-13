package com.dams.invoiceextract.service;

import com.dams.common.exception.DamsException;
import com.dams.common.security.BranchScope;
import com.dams.config.TenantContext;
import com.dams.invoiceextract.dto.InvoiceExtractResponse;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SaveRequest;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SaveResult;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SavedDetail;
import com.dams.invoiceextract.dto.SavedInvoiceDtos.SavedRow;
import com.dams.invoiceextract.entity.ExtractedInvoice;
import com.dams.invoiceextract.repository.ExtractedInvoiceRepository;
import com.dams.user.entity.AppUser;
import com.dams.user.repository.AppUserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Saving what the "Extract invoice" tool read — optionally after the Finance Manager edited it (rev 102). The checks are always
 * recomputed here on the figures being saved, never taken from the browser. Saved records are append-only.
 */
@Service
public class ExtractedInvoiceService {

    private static final Logger log = LoggerFactory.getLogger(ExtractedInvoiceService.class);
    private static final Set<String> TYPES = Set.of("TAX_INVOICE", "WARRANTY_CLAIM", "AMC_CLAIM", "SPARES_COUNTER");
    static final int MAX_LINES = 600;
    private static final int LIST_LIMIT = 100;

    private final ExtractedInvoiceRepository repo;
    private final AppUserRepository userRepo;
    private final BranchScope branchScope;
    private final InvoiceExtractor extractor;
    private final ObjectMapper mapper;

    public ExtractedInvoiceService(ExtractedInvoiceRepository repo, AppUserRepository userRepo, BranchScope branchScope,
                                   InvoiceExtractor extractor, ObjectMapper mapper) {
        this.repo = repo;
        this.userRepo = userRepo;
        this.branchScope = branchScope;
        this.extractor = extractor;
        this.mapper = mapper;
    }

    /** Re-run the checks on a document as it now stands (used while editing). Nothing is stored. */
    public InvoiceExtractResponse recheck(InvoiceExtractResponse doc) {
        validate(doc);
        return extractor.recheck(normalise(doc));
    }

    @Transactional
    public SaveResult save(SaveRequest request) {
        if (request == null || request.invoice() == null || request.read() == null) {
            throw DamsException.badRequest("Nothing to save — read a PDF first.");
        }
        validate(request.invoice());
        validate(request.read());
        Long orgId = TenantContext.requireOrgId();
        InvoiceExtractResponse doc = extractor.recheck(normalise(request.invoice()));
        String docNo = firstValue(doc, "Invoice No.", "Claim No.");
        if (docNo != null && !request.confirmDuplicate()) {
            List<ExtractedInvoice> same = repo.findByOrgIdAndDocumentTypeAndDocNoOrderByIdDesc(orgId, doc.documentType(), docNo);
            if (!same.isEmpty()) {
                return new SaveResult(false, null, rows(same));
            }
        }
        ExtractedInvoice e = new ExtractedInvoice();
        e.setOrgId(orgId);
        e.setDocumentType(doc.documentType());
        e.setDocumentLabel(cut(doc.documentLabel(), 80));
        e.setFileName(cut(doc.fileName() == null || doc.fileName().isBlank() ? "invoice.pdf" : doc.fileName(), 255));
        e.setDocNo(cut(docNo, 60));
        e.setJobCardNo(cut(firstValue(doc, "Job Card No. (Eicher)", "Job Card No."), 60));
        e.setVehicleNo(cut(firstValue(doc, "Vehicle Reg No.", "Vehicle Regn No.", "Vehicle No. (Receiver PO No)"), 40));
        e.setGrandTotal(grandTotal(doc));
        e.setChecksPassed(doc.checksPassed());
        e.setChecksTotal(doc.checksTotal());
        e.setEdited(isEdited(request.read(), doc));
        e.setReadJson(json(request.read()));
        e.setSavedJson(json(doc));
        e.setSavedBy(branchScope.currentUserId());
        repo.save(e);
        log.info("Extracted invoice saved: orgId={} id={} type={} edited={} checks={}/{} userId={}", orgId, e.getId(), e.getDocumentType(), e.isEdited(),
            e.getChecksPassed(), e.getChecksTotal(), e.getSavedBy());
        return new SaveResult(true, e.getId(), List.of());
    }

    @Transactional(readOnly = true)
    public List<SavedRow> list() {
        return rows(repo.findByOrgIdOrderByIdDesc(TenantContext.requireOrgId(), PageRequest.of(0, LIST_LIMIT)));
    }

    @Transactional(readOnly = true)
    public SavedDetail get(Long id) {
        Long orgId = TenantContext.requireOrgId();
        ExtractedInvoice e = repo.findByIdAndOrgId(id, orgId).orElseThrow(() -> DamsException.notFound("Saved invoice", id));
        return new SavedDetail(rows(List.of(e)).get(0), parse(e.getSavedJson()), parse(e.getReadJson()));
    }

    // ------------------------------------------------------------------------------------------ helpers

    private void validate(InvoiceExtractResponse d) {
        if (d.documentType() == null || !TYPES.contains(d.documentType())) {
            throw DamsException.badRequest("This document is not one of the invoice formats that can be saved.");
        }
        int lines = size(d.spares()) + size(d.lube()) + size(d.labour());
        if (lines > MAX_LINES) {
            throw DamsException.badRequest("Too many lines (" + lines + ") — an invoice has far fewer.");
        }
    }

    private static int size(List<?> l) {
        return l == null ? 0 : l.size();
    }

    /** Null lists become empty so a half-built edit cannot break the checks. */
    private static InvoiceExtractResponse normalise(InvoiceExtractResponse d) {
        return new InvoiceExtractResponse(d.fileName(), d.documentType(), d.documentLabel() == null ? "" : d.documentLabel(),
            d.header() == null ? List.of() : d.header(), d.spares() == null ? List.of() : d.spares(), d.lube() == null ? List.of() : d.lube(),
            d.labour() == null ? List.of() : d.labour(), d.freeItems() == null ? List.of() : d.freeItems(),
            d.totals() == null ? List.of() : d.totals(), d.hsnSummary() == null ? List.of() : d.hsnSummary(),
            List.of(), List.of(), 0, 0);
    }

    private static String firstValue(InvoiceExtractResponse d, String... labels) {
        for (String label : labels) {
            for (InvoiceExtractResponse.Field f : d.header()) {
                if (label.equals(f.label()) && f.value() != null && !f.value().isBlank()) return f.value().strip();
            }
        }
        return null;
    }

    private static BigDecimal grandTotal(InvoiceExtractResponse d) {
        String label = switch (d.documentType()) {
            case "WARRANTY_CLAIM", "AMC_CLAIM" -> "Grand total";
            case "SPARES_COUNTER" -> "Total invoice amount";
            default -> "Invoice amount";
        };
        return d.totals().stream().filter(t -> label.equals(t.label())).map(InvoiceExtractResponse.Total::value).findFirst().orElse(null);
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }

    /** True when any header field, line, free item, printed total or HSN row differs from what was read. */
    private boolean isEdited(InvoiceExtractResponse read, InvoiceExtractResponse now) {
        JsonNode a = content(read);
        JsonNode b = content(now);
        return !a.equals(b);
    }

    private JsonNode content(InvoiceExtractResponse d) {
        ObjectNode n = mapper.valueToTree(normalise(d));
        n.remove(List.of("fileName", "checks", "problems", "checksPassed", "checksTotal"));
        return n;
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw DamsException.badRequest("This document could not be saved.");
        }
    }

    private InvoiceExtractResponse parse(String s) {
        try {
            return mapper.readValue(s, InvoiceExtractResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A saved invoice could not be read back", e);
        }
    }

    private List<SavedRow> rows(List<ExtractedInvoice> list) {
        Map<Long, String> names = new HashMap<>();
        Set<Long> ids = list.stream().map(ExtractedInvoice::getSavedBy).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (!ids.isEmpty()) {
            for (AppUser u : userRepo.findAllById(ids)) names.put(u.getId(), u.getName());
        }
        return list.stream().map(e -> new SavedRow(e.getId(), e.getDocumentType(), e.getDocumentLabel(), e.getFileName(), e.getDocNo(),
            e.getJobCardNo(), e.getVehicleNo(), e.getGrandTotal(), e.getChecksPassed(), e.getChecksTotal(), e.isEdited(),
            e.getSavedBy() == null ? null : names.get(e.getSavedBy()), e.getSavedAt())).toList();
    }
}
