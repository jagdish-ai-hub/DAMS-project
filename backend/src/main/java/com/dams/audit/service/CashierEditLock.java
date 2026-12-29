package com.dams.audit.service;

import com.dams.audit.entity.AuditEvent;
import com.dams.audit.entity.EventType;
import com.dams.audit.repository.AuditEventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * rev 110 — which lines of an entry a reviewer has already dealt with, so the Cashier may no longer change them
 * while correcting a submitted entry. Read from the audit trail; nothing extra is stored.
 */
@Component
public class CashierEditLock {

    private final AuditEventRepository auditRepo;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public CashierEditLock(AuditEventRepository auditRepo) {
        this.auditRepo = auditRepo;
    }

    /** {@code reviewedUpTo}: when it was last verified or approved (null = never). */
    public record Lock(Instant reviewedUpTo, Set<Integer> reviewerLineNos) {

        public boolean everReviewed() {
            return reviewedUpTo != null;
        }

        public boolean isLocked(Integer lineNo, Instant lineCreatedAt, Long overriddenBy) {
            if (overriddenBy != null || reviewerLineNos.contains(lineNo)) {
                return true;
            }
            return reviewedUpTo != null && lineCreatedAt != null && !lineCreatedAt.isAfter(reviewedUpTo);
        }
    }

    public Lock forDocument(Long orgId, String entityType, Long documentId) {
        List<AuditEvent> events = auditRepo.findByOrgIdAndEntityTypeAndEntityIdOrderByCreatedAtDesc(
            orgId, entityType, documentId);
        Instant reviewedUpTo = null;
        Set<Integer> reviewerLineNos = new HashSet<>();
        for (AuditEvent e : events) {
            EventType type = e.getEventType();
            if ((type == EventType.VERIFIED || type == EventType.APPROVED) && reviewedUpTo == null) {
                reviewedUpTo = e.getCreatedAt();   // newest first, so the first one found is the latest
            }
            if (type == EventType.LINE_ADDED || type == EventType.DATE_CORRECTED) {
                JsonNode detail = read(e);
                boolean byReviewer = type == EventType.DATE_CORRECTED || detail.path("addedByAccountant").asBoolean(false);
                if (byReviewer && detail.hasNonNull("lineNo")) {
                    reviewerLineNos.add(detail.get("lineNo").asInt());
                }
            }
        }
        return new Lock(reviewedUpTo, reviewerLineNos);
    }

    /** Of these entries, the ones whose latest submit was a change by the cashier. */
    public Set<Long> changedByCashier(Long orgId, String entityType, List<Long> documentIds) {
        Set<Long> changed = new HashSet<>();
        if (documentIds.isEmpty()) {
            return changed;
        }
        Set<Long> seen = new HashSet<>();
        for (AuditEvent e : auditRepo.findByOrgIdAndEntityTypeAndEntityIdInAndEventTypeOrderByCreatedAtDesc(
                orgId, entityType, documentIds, EventType.SUBMITTED)) {
            if (seen.add(e.getEntityId()) && read(e).path("changedByCashier").asBoolean(false)) {
                changed.add(e.getEntityId());
            }
        }
        return changed;
    }

    private JsonNode read(AuditEvent e) {
        try {
            return objectMapper.readTree(e.getDetail() == null ? "{}" : e.getDetail());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Audit event " + e.getId() + " of org " + e.getOrgId() + " has unreadable detail", ex);
        }
    }
}
