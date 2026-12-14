package com.dams.review.service;

import com.dams.audit.entity.EventType;
import com.dams.audit.service.AuditService;
import com.dams.cash.dto.CashDocumentResponse;
import com.dams.cash.entity.CashDocument;
import com.dams.cash.entity.CashWorkflowStatus;
import com.dams.cash.repository.CashDocumentRepository;
import com.dams.cash.service.CashDateLock;
import com.dams.cash.service.CashDocumentService;
import com.dams.common.exception.DamsException;
import com.dams.common.time.OrgTime;
import com.dams.config.TenantContext;
import com.dams.expense.dto.ExpenseDocumentResponse;
import com.dams.expense.entity.ExpenseDocument;
import com.dams.expense.entity.ExpenseLine;
import com.dams.expense.entity.ExpenseWorkflowStatus;
import com.dams.expense.repository.ExpenseDocumentRepository;
import com.dams.expense.repository.ExpenseLineRepository;
import com.dams.expense.service.ExpenseDocumentService;
import com.dams.masters.entity.ExpenseMode;
import com.dams.masters.entity.SettlementMode;
import com.dams.masters.repository.ExpenseModeRepository;
import com.dams.masters.repository.SettlementModeRepository;
import com.dams.receive.dto.ReceiveDocumentResponse;
import com.dams.receive.entity.ReceiveDocument;
import com.dams.receive.entity.SettlementLine;
import com.dams.receive.entity.WorkflowStatus;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receive.repository.SettlementLineRepository;
import com.dams.receive.service.ReceiveDocumentService;
import com.dams.user.entity.AppUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Correct date" (rev 103) — an Accountant or Finance Manager fixes the transaction date of a
 * line (receipt / expense) or of a cash movement on a document the cashier can no longer edit
 * (a typo such as 16 Dec instead of 16 Nov that leaves a payment out of the right cash day).
 *
 * Rules, all enforced here (never only in the screen):
 *   - Accountant or Finance Manager only; the branch must be in their scope and, as everywhere
 *     in review, not the person who created or last modified the document (Owner exempt).
 *   - Only a document that has left the cashier's hands: SUBMITTED, VERIFIED, FM_QUERIED,
 *     APPROVED (expense also CLOSED). A DRAFT / QUERIED one is still edited by the cashier;
 *     a REJECTED one is dead.
 *   - A reason is required; the new date must differ and must not be in the future.
 *   - Cash-affecting entries (a cash-mode line, any cash movement): neither the old nor the new
 *     date may fall on or before the branch's latest closed cash day — moving a cash entry
 *     into or out of a closed day would change that day's drawer after the fact. A non-cash
 *     line (UPI, bank …) never touches the drawer, so only the future-date rule applies.
 *   - The audit row (DATE_CORRECTED) keeps the old date, new date and reason. The document's
 *     "last modified by" is left alone, so the review chain is not disturbed.
 */
@Service
public class DateCorrectionService {

    private static final Logger log = LoggerFactory.getLogger(DateCorrectionService.class);
    private static final String RECEIVE = "ReceiveDocument";
    private static final String EXPENSE = "ExpenseDocument";
    private static final String CASH = "CashDocument";

    private final ReviewGuard guard;
    private final AuditService auditService;
    private final CashDateLock cashDateLock;
    private final ReceiveDocumentRepository receiveDocumentRepo;
    private final SettlementLineRepository settlementLineRepo;
    private final SettlementModeRepository settlementModeRepo;
    private final ExpenseDocumentRepository expenseDocumentRepo;
    private final ExpenseLineRepository expenseLineRepo;
    private final ExpenseModeRepository expenseModeRepo;
    private final CashDocumentRepository cashDocumentRepo;
    private final ReceiveDocumentService receiveDocumentService;
    private final ExpenseDocumentService expenseDocumentService;
    private final CashDocumentService cashDocumentService;

    public DateCorrectionService(ReviewGuard guard, AuditService auditService, CashDateLock cashDateLock,
                                 ReceiveDocumentRepository receiveDocumentRepo,
                                 SettlementLineRepository settlementLineRepo,
                                 SettlementModeRepository settlementModeRepo,
                                 ExpenseDocumentRepository expenseDocumentRepo,
                                 ExpenseLineRepository expenseLineRepo,
                                 ExpenseModeRepository expenseModeRepo,
                                 CashDocumentRepository cashDocumentRepo,
                                 ReceiveDocumentService receiveDocumentService,
                                 ExpenseDocumentService expenseDocumentService,
                                 CashDocumentService cashDocumentService) {
        this.guard = guard;
        this.auditService = auditService;
        this.cashDateLock = cashDateLock;
        this.receiveDocumentRepo = receiveDocumentRepo;
        this.settlementLineRepo = settlementLineRepo;
        this.settlementModeRepo = settlementModeRepo;
        this.expenseDocumentRepo = expenseDocumentRepo;
        this.expenseLineRepo = expenseLineRepo;
        this.expenseModeRepo = expenseModeRepo;
        this.cashDocumentRepo = cashDocumentRepo;
        this.receiveDocumentService = receiveDocumentService;
        this.expenseDocumentService = expenseDocumentService;
        this.cashDocumentService = cashDocumentService;
    }

    @Transactional
    public ReceiveDocumentResponse correctReceiptLineDate(Long id, Integer lineNo, LocalDate newDate, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountantOrFinanceManager();
        ReceiveDocument doc = receiveDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Receive document", id));
        String label = label(doc.getDocumentNo(), doc.getId());
        guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);
        requireReviewed(label, doc.getWorkflowStatus() != WorkflowStatus.DRAFT
            && doc.getWorkflowStatus() != WorkflowStatus.QUERIED
            && doc.getWorkflowStatus() != WorkflowStatus.REJECTED, doc.getWorkflowStatus());

        SettlementLine line = settlementLineRepo.findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, id, lineNo)
            .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", lineNo));
        SettlementMode mode = settlementModeRepo.findByIdAndOrgId(line.getSettlementModeId(), orgId).orElse(null);
        LocalDate before = line.getTransactionDate();
        validate(orgId, doc.getBranchId(), before, newDate, mode != null && mode.isCash(), "cash line");

        line.setTransactionDate(newDate);
        settlementLineRepo.save(line);
        audit(RECEIVE, doc.getId(), doc.getBranchId(), me, lineNo, line.getLineId(), before, newDate, reason);
        receiveDocumentService.refreshSettlement(id);
        return receiveDocumentService.get(id);
    }

    @Transactional
    public ExpenseDocumentResponse correctExpenseLineDate(Long id, Integer lineNo, LocalDate newDate, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountantOrFinanceManager();
        ExpenseDocument doc = expenseDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Expense document", id));
        String label = label(doc.getDocumentNo(), doc.getId());
        guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);
        requireReviewed(label, doc.getWorkflowStatus() != ExpenseWorkflowStatus.DRAFT
            && doc.getWorkflowStatus() != ExpenseWorkflowStatus.QUERIED
            && doc.getWorkflowStatus() != ExpenseWorkflowStatus.REJECTED, doc.getWorkflowStatus());

        ExpenseLine line = expenseLineRepo.findByOrgIdAndExpenseDocumentIdAndLineNo(orgId, id, lineNo)
            .orElseThrow(() -> DamsException.notFound("Expense line", "lineNo", lineNo));
        ExpenseMode mode = expenseModeRepo.findByIdAndOrgId(line.getExpenseModeId(), orgId).orElse(null);
        LocalDate before = line.getTransactionDate();
        validate(orgId, doc.getBranchId(), before, newDate, mode != null && mode.isCash(), "cash line");

        line.setTransactionDate(newDate);
        expenseLineRepo.save(line);
        audit(EXPENSE, doc.getId(), doc.getBranchId(), me, lineNo, line.getLineId(), before, newDate, reason);
        return expenseDocumentService.get(id);
    }

    @Transactional
    public CashDocumentResponse correctCashDate(Long id, LocalDate newDate, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountantOrFinanceManager();
        CashDocument doc = cashDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Cash document", id));
        String label = label(doc.getDocumentNo(), doc.getId());
        guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);
        requireReviewed(label, doc.getWorkflowStatus() != CashWorkflowStatus.DRAFT
            && doc.getWorkflowStatus() != CashWorkflowStatus.QUERIED
            && doc.getWorkflowStatus() != CashWorkflowStatus.REJECTED, doc.getWorkflowStatus());

        LocalDate before = doc.getTransactionDate();
        validate(orgId, doc.getBranchId(), before, newDate, true, "cash movement");

        doc.setTransactionDate(newDate);
        cashDocumentRepo.save(doc);
        audit(CASH, doc.getId(), doc.getBranchId(), me, null, null, before, newDate, reason);
        return cashDocumentService.get(id);
    }

    // ------------------------------------------------------------------ rules

    private void requireReviewed(String label, boolean ok, Object status) {
        if (!ok) {
            throw DamsException.conflict("Document " + label + " is " + status
                + " — a date can be corrected only after the cashier has submitted it (and not once rejected)");
        }
    }

    private void validate(Long orgId, Long branchId, LocalDate before, LocalDate newDate,
                          boolean affectsDrawer, String what) {
        if (newDate == null) {
            throw DamsException.badRequest("The corrected date is required");
        }
        if (newDate.equals(before)) {
            throw DamsException.badRequest("The corrected date is the same as the current date");
        }
        if (newDate.isAfter(OrgTime.today())) {
            throw DamsException.badRequest("The corrected date " + newDate + " is in the future — today is "
                + OrgTime.today());
        }
        if (!affectsDrawer) {
            return;
        }
        LocalDate lockedThrough = cashDateLock.lockedThrough(orgId, branchId);
        if (lockedThrough == null) {
            return;
        }
        String code = cashDateLock.branchCode(orgId, branchId);
        if (!newDate.isAfter(lockedThrough)) {
            throw DamsException.conflict("A " + what + " cannot be moved to " + newDate + " — " + code
                + "'s cash is closed through " + lockedThrough
                + ". Ask the Owner to reopen the closed days first.");
        }
        if (!before.isAfter(lockedThrough)) {
            throw DamsException.conflict("This " + what + " is dated " + before + ", inside " + code
                + "'s closed cash days (through " + lockedThrough
                + ") — moving it would change a closed day. Ask the Owner to reopen the closed days first.");
        }
    }

    private void audit(String entityType, Long docId, Long branchId, AppUser me, Integer lineNo, String lineId,
                       LocalDate before, LocalDate after, String reason) {
        Map<String, Object> d = new LinkedHashMap<>();
        if (lineNo != null) {
            d.put("lineNo", lineNo);
        }
        if (lineId != null) {
            d.put("lineId", lineId);
        }
        d.put("dateBefore", before.toString());
        d.put("dateAfter", after.toString());
        d.put("reason", reason);
        String where = lineId != null ? lineId + ": " : lineNo != null ? "L" + lineNo + ": " : "";
        d.put("summary", where + before + " → " + after + " — " + reason);
        auditService.recordUserEvent(entityType, docId, branchId, EventType.DATE_CORRECTED, me.getId(), d);
        log.info("Date corrected: {} #{} lineNo={} {} -> {} by={}", entityType, docId, lineNo, before, after, me.getId());
    }

    private static String label(String documentNo, Long id) {
        return documentNo != null ? documentNo : "#" + id;
    }
}
