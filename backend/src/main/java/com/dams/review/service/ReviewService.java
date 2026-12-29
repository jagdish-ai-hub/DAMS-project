package com.dams.review.service;

import java.time.Duration;
import com.dams.audit.service.CashierEditLock;
import com.dams.review.dto.Seen;
import com.dams.attachment.service.AttachmentService;
import com.dams.audit.entity.EventType;
import com.dams.audit.service.AuditService;
import com.dams.branch.entity.Branch;
import com.dams.branch.repository.BranchRepository;
import com.dams.cash.dto.CashDocumentResponse;
import com.dams.cash.entity.CashDocument;
import com.dams.cash.entity.CashWorkflowStatus;
import com.dams.cash.repository.CashDocumentRepository;
import com.dams.cash.service.CashDocumentService;
import com.dams.common.exception.DamsException;
import com.dams.common.security.BranchScope;
import com.dams.config.TenantContext;
import com.dams.customer.entity.Customer;
import com.dams.customer.repository.CustomerRepository;
import com.dams.expense.dto.ExpenseDocumentResponse;
import com.dams.expense.entity.ExpenseDocument;
import com.dams.expense.entity.ExpenseLine;
import com.dams.expense.entity.ExpenseWorkflowStatus;
import com.dams.expense.entity.PreApprovalStatus;
import com.dams.expense.repository.ExpenseDocumentRepository;
import com.dams.expense.repository.ExpenseLineRepository;
import com.dams.expense.service.ExpenseDocumentService;
import com.dams.jobcard.entity.JobCard;
import com.dams.jobcard.repository.ClaimCloseRepository;
import com.dams.jobcard.repository.JobCardRepository;
import com.dams.masters.entity.ExpenseCategory;
import com.dams.masters.entity.ReceiveBusinessStatus;
import com.dams.masters.entity.ReceiveCategory;
import com.dams.masters.entity.SettlementMode;
import com.dams.masters.repository.ExpenseCategoryRepository;
import com.dams.masters.repository.ReceiveBusinessStatusRepository;
import com.dams.masters.repository.ReceiveCategoryRepository;
import com.dams.masters.repository.SettlementModeRepository;
import com.dams.organization.entity.Organization;
import com.dams.organization.repository.OrganizationRepository;
import com.dams.receive.dto.ReceiveDocumentResponse;
import com.dams.receive.entity.ReceiveDocument;
import com.dams.receive.entity.SettlementLine;
import com.dams.receive.entity.WorkflowStatus;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receive.repository.SettlementLineRepository;
import com.dams.receive.service.ReceiveDocumentService;
import com.dams.receiver.entity.Receiver;
import com.dams.receiver.repository.ReceiverRepository;
import com.dams.review.dto.BulkApproveResponse;
import com.dams.review.dto.BulkVerifyResponse;
import com.dams.review.dto.FmQueue;
import com.dams.review.dto.ReviewQueueItem;
import com.dams.user.entity.AppUser;
import com.dams.user.entity.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The review step: the Accountant's verify / query / reject / line-override / close-expense,
 * and the Finance Manager's approve / query / reject, plus both queues.
 *
 * Kept out of {@code ReceiveDocumentService} / {@code ExpenseDocumentService} so the maker
 * (cashier) flow stays one focused unit. This service reuses their read models
 * ({@code .get(id)}) and their derived-field recompute hooks — it never re-implements
 * pending-amount or over-limit maths.
 *
 * Guard rules live in {@link ReviewGuard}: the right role, branch in scope, and never a
 * document the caller created or last modified (maker-checker). A review transition does
 * NOT set {@code last_modified_by} — that column tracks the maker's last touch, so one
 * accountant may override a line and still verify the same document, and the FM's approval
 * is still a genuine third pair of eyes on any override.
 */
@Service
public class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);
    private static final String RECEIVE = "ReceiveDocument";
    private static final String EXPENSE = "ExpenseDocument";
    private static final int RECENTLY_CLOSED_LIMIT = 12;
    /** Cap on the Owner's Expenses list (rev 60) — newest first; the page filters it client-side. */
    private static final int OWNER_EXPENSE_LIST_LIMIT = 500;

    private final ReceiveDocumentRepository receiveDocumentRepo;
    private final SettlementLineRepository settlementLineRepo;
    private final ExpenseDocumentRepository expenseDocumentRepo;
    private final ExpenseLineRepository expenseLineRepo;
    private final JobCardRepository jobCardRepo;
    private final CustomerRepository customerRepo;
    private final ReceiveCategoryRepository receiveCategoryRepo;
    private final ExpenseCategoryRepository expenseCategoryRepo;
    private final ReceiverRepository receiverRepo;
    private final ClaimCloseRepository claimCloseRepo;
    private final BranchRepository branchRepo;
    private final BranchScope branchScope;
    private final CashierEditLock editLock;
    private final ReviewGuard guard;
    private final AuditService auditService;
    private final AttachmentService attachmentService;
    private final ReceiveDocumentService receiveDocumentService;
    private final ExpenseDocumentService expenseDocumentService;
    private final CashDocumentRepository cashDocumentRepo;
    private final CashDocumentService cashDocumentService;
    private final OrganizationRepository organizationRepo;
    private final SettlementModeRepository settlementModeRepo;
    private final ReceiveBusinessStatusRepository receiveBusinessStatusRepo;

    public ReviewService(ReceiveDocumentRepository receiveDocumentRepo,
                         SettlementLineRepository settlementLineRepo,
                         ExpenseDocumentRepository expenseDocumentRepo,
                         ExpenseLineRepository expenseLineRepo,
                         JobCardRepository jobCardRepo,
                         CustomerRepository customerRepo,
                         ReceiveCategoryRepository receiveCategoryRepo,
                         ExpenseCategoryRepository expenseCategoryRepo,
                         ReceiverRepository receiverRepo,
                         ClaimCloseRepository claimCloseRepo,
                         BranchRepository branchRepo,
                         BranchScope branchScope,
                         CashierEditLock editLock,
                         ReviewGuard guard,
                         AuditService auditService,
                         AttachmentService attachmentService,
                         ReceiveDocumentService receiveDocumentService,
                         ExpenseDocumentService expenseDocumentService,
                         CashDocumentRepository cashDocumentRepo,
                         CashDocumentService cashDocumentService,
                         OrganizationRepository organizationRepo,
                         SettlementModeRepository settlementModeRepo,
                         ReceiveBusinessStatusRepository receiveBusinessStatusRepo) {
        this.receiveDocumentRepo = receiveDocumentRepo;
        this.settlementLineRepo = settlementLineRepo;
        this.expenseDocumentRepo = expenseDocumentRepo;
        this.expenseLineRepo = expenseLineRepo;
        this.jobCardRepo = jobCardRepo;
        this.customerRepo = customerRepo;
        this.receiveCategoryRepo = receiveCategoryRepo;
        this.expenseCategoryRepo = expenseCategoryRepo;
        this.receiverRepo = receiverRepo;
        this.claimCloseRepo = claimCloseRepo;
        this.branchRepo = branchRepo;
        this.branchScope = branchScope;
        this.editLock = editLock;
        this.guard = guard;
        this.auditService = auditService;
        this.attachmentService = attachmentService;
        this.receiveDocumentService = receiveDocumentService;
        this.expenseDocumentService = expenseDocumentService;
        this.cashDocumentRepo = cashDocumentRepo;
        this.cashDocumentService = cashDocumentService;
        this.organizationRepo = organizationRepo;
        this.settlementModeRepo = settlementModeRepo;
        this.receiveBusinessStatusRepo = receiveBusinessStatusRepo;
    }

    // ============================================================ accountant queue

    private static final List<WorkflowStatus> RECEIPT_LIVE_QUEUE_STATUSES =
        List.of(WorkflowStatus.SUBMITTED, WorkflowStatus.FM_QUERIED);
    private static final List<ExpenseWorkflowStatus> EXPENSE_LIVE_QUEUE_STATUSES =
        List.of(ExpenseWorkflowStatus.SUBMITTED, ExpenseWorkflowStatus.FM_QUERIED);
    private static final List<CashWorkflowStatus> CASH_LIVE_QUEUE_STATUSES =
        List.of(CashWorkflowStatus.SUBMITTED, CashWorkflowStatus.FM_QUERIED);

    /**
     * Accountant "awaiting review" queue — SUBMITTED (never touched) alongside FM_QUERIED
     * (the FM sent it back after verification, rev 49). Both need the Accountant's attention;
     * the record detail shows which action applies.
     */
    @Transactional(readOnly = true)
    public List<ReviewQueueItem> receiptQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        List<ReceiveDocument> docs = receiveDocumentRepo
            .findByOrgIdAndWorkflowStatusInAndBranchIdInOrderBySubmittedAtAscIdAsc(orgId, RECEIPT_LIVE_QUEUE_STATUSES, branchIds);
        return toReceiptItems(orgId, docs);
    }

    @Transactional(readOnly = true)
    public List<ReviewQueueItem> expenseQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        List<ExpenseDocument> docs = expenseDocumentRepo
            .findByOrgIdAndWorkflowStatusInAndBranchIdInOrderBySubmittedAtAscIdAsc(orgId, EXPENSE_LIVE_QUEUE_STATUSES, branchIds);
        return toExpenseItems(orgId, docs);
    }

    /**
     * Accountant "Verified" overview — everything that has moved past SUBMITTED (VERIFIED or
     * later), so the reviewer can see what they've already cleared instead of it just
     * disappearing from view once verified. Newest first; the client filters by branch/date.
     */
    @Transactional(readOnly = true)
    public List<ReviewQueueItem> verifiedReceiptQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        List<ReceiveDocument> docs = receiveDocumentRepo
            .findByOrgIdAndWorkflowStatusInAndBranchIdInOrderBySubmittedAtDescIdDesc(
                orgId, List.of(WorkflowStatus.VERIFIED, WorkflowStatus.APPROVED), branchIds);
        return toReceiptItems(orgId, docs);
    }

    @Transactional(readOnly = true)
    public List<ReviewQueueItem> verifiedExpenseQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        List<ExpenseDocument> docs = expenseDocumentRepo
            .findByOrgIdAndWorkflowStatusInAndBranchIdInOrderBySubmittedAtDescIdDesc(
                orgId, List.of(ExpenseWorkflowStatus.VERIFIED, ExpenseWorkflowStatus.APPROVED, ExpenseWorkflowStatus.CLOSED), branchIds);
        return toExpenseItems(orgId, docs);
    }

    @Transactional(readOnly = true)
    public List<ReviewQueueItem> verifiedCashQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        List<CashDocument> docs = cashDocumentRepo
            .findByOrgIdAndWorkflowStatusInAndBranchIdInOrderBySubmittedAtDescIdDesc(
                orgId, List.of(CashWorkflowStatus.VERIFIED, CashWorkflowStatus.APPROVED), branchIds);
        return toCashItems(orgId, docs);
    }

    // ============================================================ finance-manager queue

    @Transactional(readOnly = true)
    public FmQueue fmReceiptQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireFinanceManager();

        Set<Long> allowedBranchIds = branchScope.allowedBranchIds().orElse(null);
        List<ReviewQueueItem> awaiting = toReceiptItems(orgId, receiveDocumentRepo
            .findByOrgIdAndWorkflowStatusOrderBySubmittedAtAscIdAsc(orgId, WorkflowStatus.VERIFIED).stream()
            .filter(d -> allowedBranchIds == null || allowedBranchIds.contains(d.getBranchId()))
            .toList());

        // Open claims: a claim-type job card whose receipt has entered the review workflow and
        // has not been closed (AGENT.md closing-rule #3 — visibility starts at submission, while
        // closing still needs every doc APPROVED). DRAFT and REJECTED are not live claims.
        // One row per job card (a job card may own several documents over its life), oldest
        // submission first so the aging badge measures the claim, not its newest document.
        List<ReceiveDocument> live = receiveDocumentRepo
            .findByOrgIdAndWorkflowStatusInOrderBySubmittedAtAscIdAsc(orgId, List.of(
                WorkflowStatus.SUBMITTED, WorkflowStatus.QUERIED, WorkflowStatus.FM_QUERIED,
                WorkflowStatus.VERIFIED, WorkflowStatus.APPROVED)).stream()
            .filter(d -> allowedBranchIds == null || allowedBranchIds.contains(d.getBranchId()))
            .toList();
        Map<Long, JobCard> jcById = jobCardsById(orgId, live.stream().map(ReceiveDocument::getJobCardId).toList());
        Set<Long> closedJcIds = new java.util.HashSet<>(claimCloseRepo.findJobCardIdsByOrgId(orgId));
        Set<Long> seenJobCards = new LinkedHashSet<>();
        List<ReceiveDocument> openClaimDocs = new ArrayList<>();
        for (ReceiveDocument d : live) {
            if (!seenJobCards.add(d.getJobCardId()) || closedJcIds.contains(d.getJobCardId())) {
                continue;
            }
            JobCard jc = jcById.get(d.getJobCardId());
            if (jc != null && jc.getClaimTypeId() != null) {
                openClaimDocs.add(d);
            }
        }
        List<ReviewQueueItem> openClaims = toReceiptItems(orgId, openClaimDocs);

        List<ReviewQueueItem> recentlyClosed = recentlyClosedClaims(orgId).stream()
            .filter(item -> allowedBranchIds == null || allowedBranchIds.contains(item.branchId()))
            .toList();

        return new FmQueue(awaiting, openClaims, recentlyClosed);
    }

    @Transactional(readOnly = true)
    public FmQueue fmExpenseQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireFinanceManager();
        Set<Long> allowedBranchIds = branchScope.allowedBranchIds().orElse(null);
        Set<Long> claimStatusIds = expenseDocumentService.claimStatusIds(orgId);
        List<ExpenseDocument> verified = expenseDocumentRepo
            .findByOrgIdAndWorkflowStatusOrderBySubmittedAtAscIdAsc(orgId, ExpenseWorkflowStatus.VERIFIED).stream()
            .filter(d -> allowedBranchIds == null || allowedBranchIds.contains(d.getBranchId()))
            .toList();

        // rev 61: an expense marked Transfer to Claim is closed by the FM, once the Accountant has
        // verified it (so VERIFIED — or APPROVED, if it was approved before being marked a claim).
        // They are the FM's "open claims", not "awaiting approval": Close Claim is the approval.
        List<ExpenseDocument> claimDocs = new ArrayList<>(verified.stream()
            .filter(d -> claimStatusIds.contains(d.getBusinessStatusId())).toList());
        if (!claimStatusIds.isEmpty()) {
            claimDocs.addAll(expenseDocumentRepo
                .findByOrgIdAndWorkflowStatusOrderBySubmittedAtAscIdAsc(orgId, ExpenseWorkflowStatus.APPROVED).stream()
                .filter(d -> (allowedBranchIds == null || allowedBranchIds.contains(d.getBranchId()))
                    && claimStatusIds.contains(d.getBusinessStatusId())).toList());
            claimDocs.sort(Comparator.comparing(ExpenseDocument::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder())));
        }
        List<ReviewQueueItem> openClaims = toExpenseItems(orgId, claimDocs);

        // rev 60: for everything else, only expenses that actually need the FM — over a
        // sub-category limit, or in a status flagged requires_fm_approval (the same test
        // closeExpense applies). An in-limit expense in an ordinary status is the Accountant's to
        // close alone, so it never lands here. rev 53: an expense the FM already pre-approved
        // (total still within it) doesn't come back for a second approval either.
        List<ExpenseDocument> needFm = verified.stream()
            .filter(d -> !claimStatusIds.contains(d.getBusinessStatusId()))
            .filter(d -> d.isOverLimit() || expenseDocumentService.statusRequiresFmApproval(orgId, d))
            .toList();
        List<ReviewQueueItem> awaiting = toExpenseItems(orgId, needFm)
            .stream().filter(it -> !it.preApproved()).toList();

        List<ReviewQueueItem> recentlyClosed = toExpenseItems(orgId, expenseDocumentRepo
            .findByOrgIdAndClaimClosedAtIsNotNullOrderByClaimClosedAtDesc(orgId, Limit.of(RECENTLY_CLOSED_LIMIT)))
            .stream().filter(item -> allowedBranchIds == null || allowedBranchIds.contains(item.branchId()))
            .toList();
        return new FmQueue(awaiting, openClaims, recentlyClosed);
    }

    /**
     * The Owner's Expenses page (rev 60): every non-draft expense in every branch, newest first,
     * all workflow states. Oversight only — the page offers a business-status change and nothing
     * else; verify / approve / close stay with the Accountant and Finance Manager.
     */
    @Transactional(readOnly = true)
    public List<ReviewQueueItem> ownerExpenseList() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireOwner();
        return toExpenseItems(orgId, expenseDocumentRepo
            .findByOrgIdAndWorkflowStatusNotOrderBySubmittedAtDescIdDesc(orgId, ExpenseWorkflowStatus.DRAFT,
                Limit.of(OWNER_EXPENSE_LIST_LIMIT)));
    }

    // ============================================================ cash queue

    @Transactional(readOnly = true)
    public List<ReviewQueueItem> cashQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        return toCashItems(orgId, cashDocumentRepo
            .findByOrgIdAndWorkflowStatusInAndBranchIdInOrderBySubmittedAtAscIdAsc(orgId, CASH_LIVE_QUEUE_STATUSES, branchIds));
    }

    @Transactional(readOnly = true)
    public FmQueue fmCashQueue() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireFinanceManager();
        Set<Long> allowedBranchIds = branchScope.allowedBranchIds().orElse(null);
        List<ReviewQueueItem> awaiting = toCashItems(orgId, cashDocumentRepo
            .findByOrgIdAndWorkflowStatusOrderBySubmittedAtAscIdAsc(orgId, CashWorkflowStatus.VERIFIED).stream()
            .filter(d -> allowedBranchIds == null || allowedBranchIds.contains(d.getBranchId()))
            .toList());
        return new FmQueue(awaiting, List.of(), List.of());
    }

    // ============================================================ rev 110 — approve only what was seen

    /** Refuse to approve an entry the cashier changed after the reviewer opened it. */
    private static void requireAsSeen(String label, Instant submittedAt, BigDecimal amount, Seen seen) {
        if (seen == null) {
            return;
        }
        boolean resubmitted = seen.submittedAt() != null && submittedAt != null
            && Math.abs(Duration.between(seen.submittedAt(), submittedAt).toMillis()) > 1;
        boolean amountMoved = seen.amount() != null && amount != null && seen.amount().compareTo(amount) != 0;
        if (resubmitted || amountMoved) {
            throw DamsException.conflict(label + " was changed by the cashier after you opened it — reload and check it again");
        }
    }

    private void requireReceiptAsSeen(Long orgId, ReceiveDocument doc, Seen seen) {
        if (seen == null) {
            return;
        }
        BigDecimal amount = settlementLineRepo.findByOrgIdAndReceiveDocumentIdOrderByLineNoAsc(orgId, doc.getId()).stream()
            .map(SettlementLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (amount.signum() <= 0) {
            amount = jobCardRepo.findByIdAndOrgId(doc.getJobCardId(), orgId).map(JobCard::getInvoiceAmount).orElse(BigDecimal.ZERO);
        }
        requireAsSeen(describe(doc), doc.getSubmittedAt(), amount, seen);
    }

    private void requireExpenseAsSeen(Long orgId, ExpenseDocument doc, Seen seen) {
        if (seen == null) {
            return;
        }
        BigDecimal amount = expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(orgId, doc.getId()).stream()
            .map(l -> l.getAmount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        requireAsSeen(describe(doc), doc.getSubmittedAt(), amount, seen);
    }

    @Transactional
    public ReceiveDocumentResponse verifyReceipt(Long id, Seen seen) {
        Long orgId = TenantContext.requireOrgId();
        requireReceiptAsSeen(orgId, loadReceipt(orgId, id), seen);
        return verifyReceipt(id);
    }

    @Transactional
    public ReceiveDocumentResponse directApproveReceipt(Long id, Seen seen) {
        Long orgId = TenantContext.requireOrgId();
        requireReceiptAsSeen(orgId, loadReceipt(orgId, id), seen);
        return directApproveReceipt(id);
    }

    @Transactional
    public ExpenseDocumentResponse verifyExpense(Long id, Seen seen) {
        Long orgId = TenantContext.requireOrgId();
        requireExpenseAsSeen(orgId, loadExpense(orgId, id), seen);
        return verifyExpense(id);
    }

    @Transactional
    public CashDocumentResponse verifyCash(Long id, Seen seen) {
        Long orgId = TenantContext.requireOrgId();
        CashDocument doc = cashDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Cash document", id));
        requireAsSeen(doc.getDocumentNo(), doc.getSubmittedAt(), doc.getAmount(), seen);
        return verifyCash(id);
    }

    // ============================================================ cash transitions

    @Transactional
    public CashDocumentResponse verifyCash(Long id) {
        return transitionCash(id, guard.requireAccountant(),
            CashWorkflowStatus.SUBMITTED, CashWorkflowStatus.VERIFIED, EventType.VERIFIED, null, null);
    }

    @Transactional
    public CashDocumentResponse approveCash(Long id) {
        return transitionCash(id, guard.requireFinanceManager(),
            CashWorkflowStatus.VERIFIED, CashWorkflowStatus.APPROVED, EventType.APPROVED, null, null);
    }

    /** Query — see {@link #queryReceipt} for the FM_QUERIED-routes-to-Accountant rationale (rev 49). */
    @Transactional
    public CashDocumentResponse queryCash(Long id, String note) {
        return isFinanceManager()
            ? transitionCash(id, guard.requireFinanceManager(),
                CashWorkflowStatus.VERIFIED, CashWorkflowStatus.FM_QUERIED, EventType.QUERIED, "note", note)
            : transitionCash(id, guard.requireAccountant(),
                CashWorkflowStatus.SUBMITTED, CashWorkflowStatus.QUERIED, EventType.QUERIED, "note", note);
    }

    /** Resubmit-to-FM — see {@link #resubmitReceiptToFm}. */
    @Transactional
    public CashDocumentResponse resubmitCashToFm(Long id) {
        return transitionCash(id, guard.requireAccountant(),
            CashWorkflowStatus.FM_QUERIED, CashWorkflowStatus.VERIFIED, EventType.VERIFIED,
            "resubmittedAfterFmQuery", "true");
    }

    @Transactional
    public CashDocumentResponse rejectCash(Long id, String reason) {
        return isFinanceManager()
            ? transitionCash(id, guard.requireFinanceManager(),
                CashWorkflowStatus.VERIFIED, CashWorkflowStatus.REJECTED, EventType.REJECTED, "reason", reason)
            : transitionCash(id, guard.requireAccountant(),
                CashWorkflowStatus.SUBMITTED, CashWorkflowStatus.REJECTED, EventType.REJECTED, "reason", reason);
    }

    private CashDocumentResponse transitionCash(Long id, AppUser me, CashWorkflowStatus required,
            CashWorkflowStatus next, EventType event, String noteKey, String noteVal) {
        Long orgId = TenantContext.requireOrgId();
        CashDocument doc = cashDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Cash document", id));
        String label = doc.getDocumentNo() != null ? doc.getDocumentNo() : "#" + doc.getId();
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(),
            label, doc.getWorkflowStatus() == required, doc.getWorkflowStatus());

        doc.setWorkflowStatus(next);
        cashDocumentRepo.save(doc);
        auditService.recordUserEvent("CashDocument", doc.getId(), doc.getBranchId(), event, me.getId(),
            detail("documentNo", doc.getDocumentNo(), noteKey, noteVal));
        log.info("CashDocument {}->{}: orgId={} branchId={} docId={} by={}",
            required, next, orgId, doc.getBranchId(), doc.getId(), me.getId());
        return cashDocumentService.get(id);
    }

    /** Public so the on-screen list export (rev 67) shows the same party / category / amount as the queue row. */
    public List<ReviewQueueItem> toCashItems(Long orgId, List<CashDocument> docs) {
        if (docs.isEmpty()) {
            return List.of();
        }
        Map<Long, String> branchCodes = new HashMap<>();
        Set<Long> changed = editLock.changedByCashier(orgId, "CashDocument", docs.stream().map(CashDocument::getId).toList());
        List<ReviewQueueItem> out = new ArrayList<>(docs.size());
        for (CashDocument d : docs) {
            String party = "IN".equals(d.getDirection().name()) ? "Cash IN from bank" : "Cash OUT to bank";
            out.add(new ReviewQueueItem("cash", d.getId(), d.getDocumentNo(),
                d.getBranchId(), branchCode(orgId, d.getBranchId(), branchCodes),
                party, "Cash movement", d.getAmount(), false, false, d.getSubmittedAt(),
                d.getWorkflowStatus().name(), false, false, false, false, null, d.getWorkflowStatus().name().equals("SUBMITTED") && changed.contains(d.getId())));
        }
        return out;
    }

    // ============================================================ receipt transitions

    @Transactional
    public ReceiveDocumentResponse verifyReceipt(Long id) {
        return transitionReceipt(id, guard.requireAccountant(),
            WorkflowStatus.SUBMITTED, WorkflowStatus.VERIFIED, EventType.VERIFIED, null, null, false);
    }

    @Transactional
    public BulkVerifyResponse bulkVerifyReceipts(List<Long> ids) {
        return bulkVerifyReceipts(ids, Map.of());
    }

    @Transactional
    public BulkVerifyResponse bulkVerifyReceipts(List<Long> ids, Map<Long, Seen> seenById) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        List<Long> verifiedIds = new ArrayList<>();
        List<String> skippedReasons = new ArrayList<>();

        if (ids == null || ids.isEmpty()) {
            return new BulkVerifyResponse(0, List.of(), List.of("No documents selected"));
        }

        for (Long id : ids) {
            try {
                ReceiveDocument doc = loadReceipt(orgId, id);
                String label = describe(doc);
                requireReceiptAsSeen(orgId, doc, seenById == null ? null : seenById.get(id));
                guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);
                if (doc.getWorkflowStatus() != WorkflowStatus.SUBMITTED) {
                    skippedReasons.add(label + " is " + doc.getWorkflowStatus() + " (needs SUBMITTED)");
                    continue;
                }
                doc.setWorkflowStatus(WorkflowStatus.VERIFIED);
                receiveDocumentRepo.save(doc);
                auditService.recordUserEvent(RECEIVE, doc.getId(), doc.getBranchId(), EventType.VERIFIED, me.getId(),
                    detail("documentNo", doc.getDocumentNo(), "bulk", true));
                autoApproveIfNoFinanceStep(orgId, doc, me, true);
                verifiedIds.add(doc.getId());
                log.info("Bulk verified receipt: orgId={} docId={} by={}", orgId, doc.getId(), me.getId());
            } catch (Exception e) {
                skippedReasons.add("#" + id + ": " + e.getMessage());
            }
        }
        return new BulkVerifyResponse(verifiedIds.size(), verifiedIds, skippedReasons);
    }

    // ============================================================ accountant: direct approve
    //
    // Org opt-in (organization.accountant_direct_approve_cash, default OFF — see V27): lets
    // an Accountant approve a SUBMITTED receipt directly, skipping the Finance Manager. This
    // is a deliberate carve-out from "FM gives final approval on every entry" (AGENT.md),
    // scoped tightly to the lowest-risk receipts: no claim type, business status isn't
    // "Credit" (deferred payment — still needs FM eyes), and every settlement line is
    // cash-mode (bank/UPI lines still need FM's usual reconciliation path). One click, one
    // atomic SUBMITTED -> APPROVED transition — no intermediate VERIFIED row — tagged
    // directByAccountant in the audit trail so it's always visible how an entry got approved.

    @Transactional(readOnly = true)
    public List<ReviewQueueItem> directApproveEligibleReceipts() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireAccountant();
        requireDirectApproveEnabled(orgId);
        Set<Long> branchIds = branchScope.allowedBranchIds().orElseGet(Set::of);
        if (branchIds.isEmpty()) {
            return List.of();
        }
        List<ReceiveDocument> docs = receiveDocumentRepo
            .findByOrgIdAndWorkflowStatusAndBranchIdInOrderBySubmittedAtAscIdAsc(orgId, WorkflowStatus.SUBMITTED, branchIds);
        if (docs.isEmpty()) {
            return List.of();
        }

        Map<Long, JobCard> jobCards = jobCardsById(orgId, docs.stream().map(ReceiveDocument::getJobCardId).toList());
        Long creditStatusId = creditStatusId(orgId);
        Set<Long> noFinanceModeIds = noFinanceModeIds(orgId);
        Map<Long, List<SettlementLine>> linesByDoc = groupSettlementLines(orgId, docs.stream().map(ReceiveDocument::getId).toList());

        List<ReceiveDocument> eligible = docs.stream()
            .filter(d -> isDirectApproveEligible(jobCards.get(d.getJobCardId()), creditStatusId, noFinanceModeIds,
                linesByDoc.getOrDefault(d.getId(), List.of())))
            .toList();
        return toReceiptItems(orgId, eligible);
    }

    @Transactional
    public ReceiveDocumentResponse directApproveReceipt(Long id) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        requireDirectApproveEnabled(orgId);
        ReceiveDocument doc = loadReceipt(orgId, id);
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), describe(doc),
            doc.getWorkflowStatus() == WorkflowStatus.SUBMITTED, doc.getWorkflowStatus());
        requireDirectApproveEligible(orgId, doc);

        approveWithoutFinance(orgId, doc, me);
        log.info("Receipt direct-approved by accountant: orgId={} docId={} by={}", orgId, doc.getId(), me.getId());
        return receiveDocumentService.get(id);
    }

    @Transactional
    public BulkApproveResponse bulkDirectApproveReceipts(List<Long> ids) {
        return bulkDirectApproveReceipts(ids, Map.of());
    }

    @Transactional
    public BulkApproveResponse bulkDirectApproveReceipts(List<Long> ids, Map<Long, Seen> seenById) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        requireDirectApproveEnabled(orgId);
        List<Long> approvedIds = new ArrayList<>();
        List<String> skippedReasons = new ArrayList<>();

        if (ids == null || ids.isEmpty()) {
            return new BulkApproveResponse(0, List.of(), List.of("No documents selected"));
        }

        for (Long id : ids) {
            try {
                ReceiveDocument doc = loadReceipt(orgId, id);
                String label = describe(doc);
                requireReceiptAsSeen(orgId, doc, seenById == null ? null : seenById.get(id));
                guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);
                if (doc.getWorkflowStatus() != WorkflowStatus.SUBMITTED) {
                    skippedReasons.add(label + " is " + doc.getWorkflowStatus() + " (needs SUBMITTED)");
                    continue;
                }
                if (!isDirectApproveEligible(orgId, doc)) {
                    skippedReasons.add(label + " is not eligible (claim, Credit status, or a line in a mode that needs Finance)");
                    continue;
                }
                approveWithoutFinance(orgId, doc, me, "bulk", true);
                approvedIds.add(doc.getId());
                log.info("Bulk direct-approved receipt: orgId={} docId={} by={}", orgId, doc.getId(), me.getId());
            } catch (Exception e) {
                skippedReasons.add("#" + id + ": " + e.getMessage());
            }
        }
        return new BulkApproveResponse(approvedIds.size(), approvedIds, skippedReasons);
    }

    /** Finishes a receipt without the Finance Manager: APPROVED, files frozen like every approval, audited. */
    private void approveWithoutFinance(Long orgId, ReceiveDocument doc, AppUser me, Object... extraDetail) {
        doc.setWorkflowStatus(WorkflowStatus.APPROVED);
        receiveDocumentRepo.save(doc);
        List<Long> lineIds = settlementLineRepo.findByOrgIdAndReceiveDocumentIdOrderByLineNoAsc(orgId, doc.getId())
            .stream().map(SettlementLine::getId).toList();
        attachmentService.freezeReceiveDocument(orgId, doc.getId(), lineIds);
        Object[] kv = new Object[extraDetail.length + 4];
        kv[0] = "documentNo";
        kv[1] = doc.getDocumentNo();
        kv[2] = "directByAccountant";
        kv[3] = true;
        System.arraycopy(extraDetail, 0, kv, 4, extraDetail.length);
        auditService.recordUserEvent(RECEIVE, doc.getId(), doc.getBranchId(), EventType.APPROVED, me.getId(), detail(kv));
    }

    /**
     * rev 91 — a just-verified receipt that needs no Finance step (no claim, not Credit, every line in a
     * "No Finance step needed" mode) is approved in the same step, when the organisation's Accountant
     * direct-approve switch is on. Returns whether it did.
     */
    private boolean autoApproveIfNoFinanceStep(Long orgId, ReceiveDocument doc, AppUser me, boolean bulk) {
        if (doc.getWorkflowStatus() != WorkflowStatus.VERIFIED) {
            return false;
        }
        Organization org = organizationRepo.findById(orgId).orElse(null);
        if (org == null || !org.isAccountantDirectApproveCash() || !isDirectApproveEligible(orgId, doc)) {
            return false;
        }
        approveWithoutFinance(orgId, doc, me, "auto", true, "bulk", bulk ? true : null);
        log.info("Receipt approved without Finance on verify: orgId={} docId={} by={}", orgId, doc.getId(), me.getId());
        return true;
    }

    private void requireDirectApproveEnabled(Long orgId) {
        Organization org = organizationRepo.findById(orgId)
            .orElseThrow(() -> DamsException.notFound("Organization", orgId));
        if (!org.isAccountantDirectApproveCash()) {
            throw DamsException.forbidden(
                "Accountant direct-approval is off for this organization — an Owner can turn it on in Settings");
        }
    }

    private void requireDirectApproveEligible(Long orgId, ReceiveDocument doc) {
        if (!isDirectApproveEligible(orgId, doc)) {
            throw DamsException.conflict("Document " + describe(doc)
                + " doesn't qualify to skip the Finance Manager — it's a claim, marked Credit, or has a line in a mode that needs Finance");
        }
    }

    private boolean isDirectApproveEligible(Long orgId, ReceiveDocument doc) {
        JobCard jc = jobCardRepo.findByIdAndOrgId(doc.getJobCardId(), orgId).orElse(null);
        List<SettlementLine> lines = settlementLineRepo.findByOrgIdAndReceiveDocumentIdInOrderByLineNoAsc(orgId, List.of(doc.getId()));
        return isDirectApproveEligible(jc, creditStatusId(orgId), noFinanceModeIds(orgId), lines);
    }

    /** rev 91 — no claim type, business status isn't "Credit", every settlement line is in a "No Finance step needed" mode. */
    private static boolean isDirectApproveEligible(JobCard jc, Long creditStatusId, Set<Long> noFinanceModeIds,
                                                    List<SettlementLine> lines) {
        if (jc == null || jc.getClaimTypeId() != null) {
            return false;
        }
        if (creditStatusId != null && creditStatusId.equals(jc.getBusinessStatusId())) {
            return false;
        }
        if (lines.isEmpty()) {
            return false;   // nothing settled yet — nothing to approve
        }
        return lines.stream().allMatch(l -> noFinanceModeIds.contains(l.getSettlementModeId()));
    }

    private Long creditStatusId(Long orgId) {
        return receiveBusinessStatusRepo.findByOrgIdAndNameIgnoreCase(orgId, "Credit")
            .map(ReceiveBusinessStatus::getId).orElse(null);
    }

    /** rev 91 — the settlement modes the Owner ticked "No Finance step needed" (Masters → Settlement modes). */
    private Set<Long> noFinanceModeIds(Long orgId) {
        return settlementModeRepo.findByOrgIdAndSkipsFinanceTrue(orgId).stream()
            .map(SettlementMode::getId).collect(Collectors.toSet());
    }

    /**
     * Query — the Accountant's query on a SUBMITTED receipt goes back to the Cashier
     * (QUERIED), unchanged. The FM's query on a VERIFIED receipt goes back to the Accountant
     * instead (FM_QUERIED, rev 49) — they already own the classification the FM is questioning.
     */
    @Transactional
    public ReceiveDocumentResponse queryReceipt(Long id, String note) {
        return isFinanceManager()
            ? transitionReceipt(id, guard.requireFinanceManager(),
                WorkflowStatus.VERIFIED, WorkflowStatus.FM_QUERIED, EventType.QUERIED, "note", note, false)
            : transitionReceipt(id, guard.requireAccountant(),
                WorkflowStatus.SUBMITTED, WorkflowStatus.QUERIED, EventType.QUERIED, "note", note, false);
    }

    /**
     * Resubmit-to-FM: the Accountant's fix for an FM_QUERIED receipt — reviews the FM's note,
     * corrects amounts with the same override tools used on a fresh SUBMITTED receipt if
     * needed, then sends it straight back to VERIFIED. The Cashier is never involved.
     */
    @Transactional
    public ReceiveDocumentResponse resubmitReceiptToFm(Long id) {
        return transitionReceipt(id, guard.requireAccountant(),
            WorkflowStatus.FM_QUERIED, WorkflowStatus.VERIFIED, EventType.VERIFIED,
            "resubmittedAfterFmQuery", "true", false);
    }

    /** Reject (terminal) — from the Accountant (SUBMITTED) or the FM (VERIFIED). */
    @Transactional
    public ReceiveDocumentResponse rejectReceipt(Long id, String reason) {
        return isFinanceManager()
            ? transitionReceipt(id, guard.requireFinanceManager(),
                WorkflowStatus.VERIFIED, WorkflowStatus.REJECTED, EventType.REJECTED, "reason", reason, true)
            : transitionReceipt(id, guard.requireAccountant(),
                WorkflowStatus.SUBMITTED, WorkflowStatus.REJECTED, EventType.REJECTED, "reason", reason, true);
    }

    @Transactional
    public ReceiveDocumentResponse approveReceipt(Long id) {
        return transitionReceipt(id, guard.requireFinanceManager(),
            WorkflowStatus.VERIFIED, WorkflowStatus.APPROVED, EventType.APPROVED, null, null, false);
    }

    @Transactional
    public ReceiveDocumentResponse overrideReceiptLine(Long id, Integer lineNo, BigDecimal newAmount, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        ReceiveDocument doc = loadReceipt(orgId, id);
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), describe(doc),
            doc.getWorkflowStatus() == WorkflowStatus.SUBMITTED || doc.getWorkflowStatus() == WorkflowStatus.FM_QUERIED,
            doc.getWorkflowStatus());

        SettlementLine line = settlementLineRepo.findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, id, lineNo)
            .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", lineNo));
        BigDecimal before = line.getAmount();
        if (before.compareTo(newAmount) == 0) {
            throw DamsException.badRequest("The override amount is the same as the current amount");
        }
        line.setOverriddenBy(me.getId());
        line.setOverrideReason(reason);
        line.setOverriddenAt(Instant.now());
        if (line.getOriginalAmount() == null) {
            line.setOriginalAmount(before);   // keep the first figure the cashier entered
        }
        line.setAmount(newAmount);
        settlementLineRepo.save(line);

        auditService.recordUserEvent(RECEIVE, doc.getId(), doc.getBranchId(), EventType.OVERRIDE, me.getId(),
            detail("lineNo", lineNo, "lineId", line.getLineId(),
                "amountBefore", before, "amountAfter", newAmount, "reason", reason,
                "summary", overrideSummary(line.getLineId(), lineNo, before, newAmount, reason)));
        receiveDocumentService.refreshSettlement(id);
        log.info("SettlementLine overridden: orgId={} docId={} lineNo={} {}->{} by={}",
            orgId, doc.getId(), lineNo, before, newAmount, me.getId());
        return receiveDocumentService.get(id);
    }

    /**
     * An Accountant's provisional correction to the job card's invoice amount — the figure
     * that drives pending-amount everywhere. Gated exactly like {@link #overrideReceiptLine}:
     * only while the receipt the accountant is reviewing sits SUBMITTED, and never by whoever
     * created or last touched it. Recorded on the JobCard's own audit trail (entityType
     * "JobCard") rather than the receipt's, since invoice amount is a job-card field that can
     * outlive any one receipt.
     */
    @Transactional
    public ReceiveDocumentResponse overrideInvoiceAmount(Long id, BigDecimal newAmount, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        ReceiveDocument doc = loadReceipt(orgId, id);
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), describe(doc),
            doc.getWorkflowStatus() == WorkflowStatus.SUBMITTED || doc.getWorkflowStatus() == WorkflowStatus.FM_QUERIED,
            doc.getWorkflowStatus());

        JobCard jc = jobCardRepo.findByIdAndOrgId(doc.getJobCardId(), orgId)
            .orElseThrow(() -> DamsException.notFound("Job card", doc.getJobCardId()));
        BigDecimal before = jc.getInvoiceAmount();
        if (before != null && before.compareTo(newAmount) == 0) {
            throw DamsException.badRequest("The override amount is the same as the current invoice amount");
        }
        jc.setInvoiceAmount(newAmount);
        jobCardRepo.save(jc);

        auditService.recordUserEvent("JobCard", jc.getId(), jc.getBranchId(), EventType.OVERRIDE, me.getId(),
            detail("amountBefore", before, "amountAfter", newAmount, "reason", reason,
                "receiptId", doc.getId(), "documentNo", doc.getDocumentNo(),
                "summary", overrideSummary(describe(doc), null, before, newAmount, reason)));
        log.info("JobCard invoice amount overridden: orgId={} jobCardId={} receiptId={} {}->{} by={}",
            orgId, jc.getId(), doc.getId(), before, newAmount, me.getId());
        return receiveDocumentService.get(id);
    }

    // ============================================================ expense transitions

    @Transactional
    public ExpenseDocumentResponse verifyExpense(Long id) {
        return transitionExpense(id, guard.requireAccountant(),
            ExpenseWorkflowStatus.SUBMITTED, ExpenseWorkflowStatus.VERIFIED, EventType.VERIFIED, null, null);
    }

    @Transactional
    public BulkVerifyResponse bulkVerifyExpenses(List<Long> ids) {
        return bulkVerifyExpenses(ids, Map.of());
    }

    @Transactional
    public BulkVerifyResponse bulkVerifyExpenses(List<Long> ids, Map<Long, Seen> seenById) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        List<Long> verifiedIds = new ArrayList<>();
        List<String> skippedReasons = new ArrayList<>();

        if (ids == null || ids.isEmpty()) {
            return new BulkVerifyResponse(0, List.of(), List.of("No documents selected"));
        }

        for (Long id : ids) {
            try {
                ExpenseDocument doc = loadExpense(orgId, id);
                String label = describe(doc);
                requireExpenseAsSeen(orgId, doc, seenById == null ? null : seenById.get(id));
                guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);
                if (doc.getWorkflowStatus() != ExpenseWorkflowStatus.SUBMITTED) {
                    skippedReasons.add(label + " is " + doc.getWorkflowStatus() + " (needs SUBMITTED)");
                    continue;
                }
                doc.setWorkflowStatus(ExpenseWorkflowStatus.VERIFIED);
                expenseDocumentRepo.save(doc);
                auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), EventType.VERIFIED, me.getId(),
                    detail("documentNo", doc.getDocumentNo(), "bulk", true));
                autoCloseIfDone(orgId, doc, me);
                verifiedIds.add(doc.getId());
                log.info("Bulk verified expense: orgId={} docId={} by={}", orgId, doc.getId(), me.getId());
            } catch (Exception e) {
                skippedReasons.add("#" + id + ": " + e.getMessage());
            }
        }
        return new BulkVerifyResponse(verifiedIds.size(), verifiedIds, skippedReasons);
    }

    /** Query — see {@link #queryReceipt} for the FM_QUERIED-routes-to-Accountant rationale (rev 49). */
    @Transactional
    public ExpenseDocumentResponse queryExpense(Long id, String note) {
        return isFinanceManager()
            ? transitionExpense(id, guard.requireFinanceManager(),
                ExpenseWorkflowStatus.VERIFIED, ExpenseWorkflowStatus.FM_QUERIED, EventType.QUERIED, "note", note)
            : transitionExpense(id, guard.requireAccountant(),
                ExpenseWorkflowStatus.SUBMITTED, ExpenseWorkflowStatus.QUERIED, EventType.QUERIED, "note", note);
    }

    /** Resubmit-to-FM — see {@link #resubmitReceiptToFm}. */
    @Transactional
    public ExpenseDocumentResponse resubmitExpenseToFm(Long id) {
        return transitionExpense(id, guard.requireAccountant(),
            ExpenseWorkflowStatus.FM_QUERIED, ExpenseWorkflowStatus.VERIFIED, EventType.VERIFIED,
            "resubmittedAfterFmQuery", "true");
    }

    @Transactional
    public ExpenseDocumentResponse rejectExpense(Long id, String reason) {
        return isFinanceManager()
            ? transitionExpense(id, guard.requireFinanceManager(),
                ExpenseWorkflowStatus.VERIFIED, ExpenseWorkflowStatus.REJECTED, EventType.REJECTED, "reason", reason)
            : transitionExpense(id, guard.requireAccountant(),
                ExpenseWorkflowStatus.SUBMITTED, ExpenseWorkflowStatus.REJECTED, EventType.REJECTED, "reason", reason);
    }

    @Transactional
    public ExpenseDocumentResponse approveExpense(Long id, String comment) {
        String note = trimToNull(comment);
        return transitionExpense(id, guard.requireFinanceManager(),
            ExpenseWorkflowStatus.VERIFIED, ExpenseWorkflowStatus.APPROVED, EventType.APPROVED,
            note == null ? null : "comment", note, note);
    }

    /** Reviewer status change (rev 58) — Accountant, Finance Manager or Owner; see {@link ExpenseDocumentService#changeBusinessStatus}. */
    @Transactional
    public ExpenseDocumentResponse changeExpenseStatus(Long id, Long businessStatusId) {
        AppUser me = guard.requireStatusChanger();
        return expenseDocumentService.changeBusinessStatus(id, businessStatusId, me);
    }

    // ============================================================ FM expense pre-approval (rev 53)

    /**
     * The FM's approval requests: over-limit expense drafts cashiers sent for review, oldest
     * first, org-wide (the FM sees every branch). Drives both the card at the top of the FM
     * home and the "Approval requests" section of their Expenses tab.
     */
    @Transactional(readOnly = true)
    public List<ReviewQueueItem> fmExpenseApprovalRequests() {
        Long orgId = TenantContext.requireOrgId();
        guard.requireFinanceManager();
        return toExpenseItems(orgId, expenseDocumentRepo
            .findByOrgIdAndPreApprovalStatusOrderByApprovalRequestedAtAscIdAsc(orgId, PreApprovalStatus.PENDING));
    }

    /**
     * FM approves an over-limit draft before it's submitted. Records the total approved: the
     * Cashier may Submit up to that amount, and once the Accountant verifies it they may close
     * it without a second FM approval. The document stays DRAFT — the Cashier still submits it.
     */
    @Transactional
    public ExpenseDocumentResponse preApproveExpense(Long id, String comment) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireFinanceManager();
        ExpenseDocument doc = loadExpense(orgId, id);
        requirePendingApproval(me, doc);
        String note = trimToNull(comment);

        BigDecimal total = expenseTotal(orgId, doc.getId());
        doc.setPreApprovalStatus(PreApprovalStatus.APPROVED);
        doc.setPreApprovedAmount(total);
        doc.setPreApprovedBy(me.getId());
        doc.setPreApprovedAt(Instant.now());
        doc.setApprovalComment(note);
        expenseDocumentRepo.save(doc);
        auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), EventType.PRE_APPROVED, me.getId(),
            detail("amount", total, "comment", note));
        log.info("Expense pre-approved by FM: orgId={} branchId={} docId={} amount={} by={}",
            orgId, doc.getBranchId(), doc.getId(), total, me.getId());
        return expenseDocumentService.get(id);
    }

    /** FM sends the approval request back to the Cashier with a note; they edit and resend it. */
    @Transactional
    public ExpenseDocumentResponse queryExpenseApproval(Long id, String note) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireFinanceManager();
        ExpenseDocument doc = loadExpense(orgId, id);
        requirePendingApproval(me, doc);

        doc.setPreApprovalStatus(PreApprovalStatus.QUERIED);
        expenseDocumentRepo.save(doc);
        auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), EventType.QUERIED, me.getId(),
            detail("note", note, "preApproval", true));
        log.info("Expense approval request queried by FM: orgId={} branchId={} docId={} by={}",
            orgId, doc.getBranchId(), doc.getId(), me.getId());
        return expenseDocumentService.get(id);
    }

    private void requirePendingApproval(AppUser me, ExpenseDocument doc) {
        guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), describe(doc));
        if (doc.getWorkflowStatus() != ExpenseWorkflowStatus.DRAFT
            || doc.getPreApprovalStatus() != PreApprovalStatus.PENDING) {
            throw DamsException.conflict("Expense " + describe(doc) + " has no approval request waiting"
                + " — the cashier hasn't sent it for review, or it was already answered");
        }
    }

    private BigDecimal expenseTotal(Long orgId, Long docId) {
        return expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(orgId, docId).stream()
            .map(ExpenseLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional
    public ExpenseDocumentResponse overrideExpenseLine(Long id, Integer lineNo, BigDecimal newAmount, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        ExpenseDocument doc = loadExpense(orgId, id);
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), describe(doc),
            doc.getWorkflowStatus() == ExpenseWorkflowStatus.SUBMITTED || doc.getWorkflowStatus() == ExpenseWorkflowStatus.FM_QUERIED,
            doc.getWorkflowStatus());

        ExpenseLine line = expenseLineRepo.findByOrgIdAndExpenseDocumentIdAndLineNo(orgId, id, lineNo)
            .orElseThrow(() -> DamsException.notFound("Expense line", "lineNo", lineNo));
        BigDecimal before = line.getAmount();
        if (before.compareTo(newAmount) == 0) {
            throw DamsException.badRequest("The override amount is the same as the current amount");
        }
        boolean overLimitBefore = doc.isOverLimit();
        line.setOverriddenBy(me.getId());
        line.setOverrideReason(reason);
        line.setOverriddenAt(Instant.now());
        if (line.getOriginalAmount() == null) {
            line.setOriginalAmount(before);   // keep the first figure the cashier entered
        }
        line.setAmount(newAmount);
        expenseLineRepo.save(line);

        // Same recompute the cashier-side line edit runs — the flag must not go stale.
        expenseDocumentService.recomputeOverLimit(orgId, doc);
        expenseDocumentRepo.save(doc);

        auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), EventType.OVERRIDE, me.getId(),
            detail("lineNo", lineNo, "lineId", line.getLineId(),
                "amountBefore", before, "amountAfter", newAmount, "reason", reason,
                "overLimitBefore", overLimitBefore, "overLimitAfter", doc.isOverLimit(),
                "summary", overrideSummary(line.getLineId(), lineNo, before, newAmount, reason)));
        log.info("ExpenseLine overridden: orgId={} docId={} lineNo={} {}->{} overLimit {}->{} by={}",
            orgId, doc.getId(), lineNo, before, newAmount, overLimitBefore, doc.isOverLimit(), me.getId());
        return expenseDocumentService.get(id);
    }

    /**
     * Explicit Accountant close of an expense (AGENT.md closing-rule #2). Allowed from
     * VERIFIED or APPROVED — except an over-limit expense, which needs Finance Manager
     * APPROVED first.
     */
    @Transactional
    public ExpenseDocumentResponse closeExpense(Long id) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireAccountant();
        ExpenseDocument doc = loadExpense(orgId, id);
        String label = describe(doc);
        guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);

        ExpenseWorkflowStatus s = doc.getWorkflowStatus();
        if (s != ExpenseWorkflowStatus.VERIFIED && s != ExpenseWorkflowStatus.APPROVED) {
            throw DamsException.conflict("Only a verified or approved expense can be closed (document "
                + label + " is " + s + ")");
        }
        // rev 61: an expense marked Transfer to Claim is the Finance Manager's to close (Close
        // Claim), not the Accountant's — the Accountant's job on it ends at Verify.
        if (expenseDocumentService.statusTriggersClaim(orgId, doc)) {
            throw DamsException.conflict("Expense " + label + " is marked Transfer to Claim — the Finance Manager"
                + " closes it (Close Claim). Verify it and it goes to them.");
        }
        // rev 53: an FM pre-approval that still covers the total counts as that approval —
        // no second FM step. If the total has grown past it, the normal FM Approve applies.
        // rev 54: a status flagged requires_fm_approval needs the same approval as over-limit.
        boolean statusNeedsFm = !doc.isOverLimit() && expenseDocumentService.statusRequiresFmApproval(orgId, doc);
        if ((doc.isOverLimit() || statusNeedsFm) && s != ExpenseWorkflowStatus.APPROVED
            && !ExpenseDocumentService.preApprovalCovers(doc, expenseTotal(orgId, doc.getId()))) {
            throw DamsException.conflict("Expense " + label
                + (doc.isOverLimit() ? " is over its category limit" : " is in a status that needs Finance Manager approval")
                + " — it needs Finance Manager approval before it can be closed");
        }

        finishExpenseClose(orgId, doc, me, s, false);
        return expenseDocumentService.get(id);
    }

    /**
     * Finance Manager's Close Claim on an expense marked Transfer to Claim (rev 61) — the expense
     * twin of {@code ClaimCloseService.closeClaim}. The Accountant has verified it (VERIFIED, or
     * APPROVED); the FM records the amount actually recovered. It differs from the total → a reason
     * is mandatory and the claim is marked "Overridden · Final". Close Claim is itself the FM's
     * approval, so no over-limit / pre-approval check applies here. Maker-checker still does.
     */
    @Transactional
    public ExpenseDocumentResponse closeExpenseClaim(Long id, BigDecimal finalAmount, String reason) {
        Long orgId = TenantContext.requireOrgId();
        AppUser me = guard.requireFinanceManager();
        ExpenseDocument doc = loadExpense(orgId, id);
        String label = describe(doc);
        guard.requireCanReview(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(), label);

        if (!expenseDocumentService.statusTriggersClaim(orgId, doc)) {
            throw DamsException.conflict("Expense " + label + " is not marked Transfer to Claim — there is no claim to close");
        }
        ExpenseWorkflowStatus s = doc.getWorkflowStatus();
        if (s != ExpenseWorkflowStatus.VERIFIED && s != ExpenseWorkflowStatus.APPROVED) {
            throw DamsException.conflict("Expense " + label + " is " + s
                + " — the Accountant must verify it before the claim can be closed");
        }

        BigDecimal computedTotal = expenseTotal(orgId, doc.getId());
        boolean overridden = finalAmount.compareTo(computedTotal) != 0;
        String trimmed = reason == null ? null : reason.trim();
        if (overridden && (trimmed == null || trimmed.isBlank())) {
            throw DamsException.badRequest("A reason is required when the final amount (" + finalAmount
                + ") differs from the expense total (" + computedTotal + ")");
        }

        doc.setClaimFinalAmount(finalAmount);
        doc.setClaimComputedTotal(computedTotal);
        doc.setClaimOverridden(overridden);
        doc.setClaimOverrideReason(overridden ? trimmed : null);
        doc.setClaimClosedBy(me.getId());
        doc.setClaimClosedAt(Instant.now());
        doc.setWorkflowStatus(ExpenseWorkflowStatus.CLOSED);
        expenseDocumentRepo.save(doc);

        List<Long> lineIds = expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(orgId, doc.getId())
            .stream().map(ExpenseLine::getId).toList();
        attachmentService.freezeExpenseDocument(orgId, doc.getId(), lineIds);

        auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), EventType.CLOSED, me.getId(),
            detail("documentNo", doc.getDocumentNo(), "fromStatus", s.name(), "claim", true,
                "finalAmount", finalAmount, "computedTotal", computedTotal,
                "overridden", overridden, "reason", overridden ? trimmed : null));
        log.info("Expense claim closed: orgId={} branchId={} docId={} documentNo={} final={} computed={} overridden={} by={}",
            orgId, doc.getBranchId(), doc.getId(), doc.getDocumentNo(), finalAmount, computedTotal, overridden, me.getId());
        return expenseDocumentService.get(id);
    }

    /** Marks the expense CLOSED, freezes its files and writes the audit event (shared by manual and automatic close). */
    private void finishExpenseClose(Long orgId, ExpenseDocument doc, AppUser me, ExpenseWorkflowStatus from, boolean auto) {
        doc.setWorkflowStatus(ExpenseWorkflowStatus.CLOSED);
        expenseDocumentRepo.save(doc);

        List<Long> lineIds = expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(orgId, doc.getId())
            .stream().map(ExpenseLine::getId).toList();
        attachmentService.freezeExpenseDocument(orgId, doc.getId(), lineIds);

        auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), EventType.CLOSED, me.getId(),
            auto ? detail("documentNo", doc.getDocumentNo(), "fromStatus", from.name(), "auto", true)
                 : detail("documentNo", doc.getDocumentNo(), "fromStatus", from.name()));
        log.info("ExpenseDocument closed{}: orgId={} branchId={} docId={} documentNo={} from={} by={}",
            auto ? " (automatically)" : "", orgId, doc.getBranchId(), doc.getId(), doc.getDocumentNo(), from, me.getId());
    }

    /**
     * rev 74 — closes the expense in the same transaction as the step that completes it: a VERIFIED
     * expense that needs no Finance Manager step (in limit, ordinary status, or covered by a pre-approval),
     * or an APPROVED one. A Transfer to Claim expense is left for the FM's Close Claim. No-op otherwise.
     */
    private void autoCloseIfDone(Long orgId, ExpenseDocument doc, AppUser actor) {
        ExpenseWorkflowStatus s = doc.getWorkflowStatus();
        if (s != ExpenseWorkflowStatus.VERIFIED && s != ExpenseWorkflowStatus.APPROVED) {
            return;
        }
        if (expenseDocumentService.statusTriggersClaim(orgId, doc)) {
            return;
        }
        if (s == ExpenseWorkflowStatus.VERIFIED) {
            boolean statusNeedsFm = !doc.isOverLimit() && expenseDocumentService.statusRequiresFmApproval(orgId, doc);
            if ((doc.isOverLimit() || statusNeedsFm)
                && !ExpenseDocumentService.preApprovalCovers(doc, expenseTotal(orgId, doc.getId()))) {
                return;
            }
        }
        finishExpenseClose(orgId, doc, actor, s, true);
    }

    // ============================================================ transition core

    private ReceiveDocumentResponse transitionReceipt(Long id, AppUser me, WorkflowStatus required,
            WorkflowStatus next, EventType event, String noteKey, String noteVal, boolean refreshSettle) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = loadReceipt(orgId, id);
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(),
            describe(doc), doc.getWorkflowStatus() == required, doc.getWorkflowStatus());

        doc.setWorkflowStatus(next);
        receiveDocumentRepo.save(doc);
        if (next == WorkflowStatus.APPROVED) {
            // Approved rows freeze with the document (mirrors expense close below) —
            // the owner predicate alone would still leave already-stored rows deletable.
            List<Long> lineIds = settlementLineRepo.findByOrgIdAndReceiveDocumentIdOrderByLineNoAsc(orgId, doc.getId())
                .stream().map(SettlementLine::getId).toList();
            attachmentService.freezeReceiveDocument(orgId, doc.getId(), lineIds);
        }
        auditService.recordUserEvent(RECEIVE, doc.getId(), doc.getBranchId(), event, me.getId(),
            detail("documentNo", doc.getDocumentNo(), noteKey, noteVal));
        if (required == WorkflowStatus.SUBMITTED && next == WorkflowStatus.VERIFIED) {
            autoApproveIfNoFinanceStep(orgId, doc, me, false);   // rev 91 — cash / bank never waits for Finance
        }
        if (refreshSettle) {
            receiveDocumentService.refreshSettlement(id);
        }
        log.info("ReceiveDocument {}->{}: orgId={} branchId={} docId={} by={}",
            required, next, orgId, doc.getBranchId(), doc.getId(), me.getId());
        return receiveDocumentService.get(id);
    }

    private ExpenseDocumentResponse transitionExpense(Long id, AppUser me, ExpenseWorkflowStatus required,
            ExpenseWorkflowStatus next, EventType event, String noteKey, String noteVal) {
        return transitionExpense(id, me, required, next, event, noteKey, noteVal, null);
    }

    /** {@code fmComment} (rev 76) is the Finance Manager's optional comment on an approval; null leaves it as it was. */
    private ExpenseDocumentResponse transitionExpense(Long id, AppUser me, ExpenseWorkflowStatus required,
            ExpenseWorkflowStatus next, EventType event, String noteKey, String noteVal, String fmComment) {
        Long orgId = TenantContext.requireOrgId();
        ExpenseDocument doc = loadExpense(orgId, id);
        requireState(me, doc.getBranchId(), doc.getCreatedBy(), doc.getLastModifiedBy(),
            describe(doc), doc.getWorkflowStatus() == required, doc.getWorkflowStatus());

        if (fmComment != null) {
            doc.setApprovalComment(fmComment);
        }
        doc.setWorkflowStatus(next);
        expenseDocumentRepo.save(doc);
        if (next == ExpenseWorkflowStatus.APPROVED) {
            // Approved rows freeze with the document (mirrors the receipt transition above).
            List<Long> lineIds = expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(orgId, doc.getId())
                .stream().map(ExpenseLine::getId).toList();
            attachmentService.freezeExpenseDocument(orgId, doc.getId(), lineIds);
        }
        auditService.recordUserEvent(EXPENSE, doc.getId(), doc.getBranchId(), event, me.getId(),
            detail("documentNo", doc.getDocumentNo(), noteKey, noteVal));
        log.info("ExpenseDocument {}->{}: orgId={} branchId={} docId={} by={}",
            required, next, orgId, doc.getBranchId(), doc.getId(), me.getId());
        if (next == ExpenseWorkflowStatus.VERIFIED || next == ExpenseWorkflowStatus.APPROVED) {
            autoCloseIfDone(orgId, doc, me);
        }
        return expenseDocumentService.get(id);
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** The one query/reject endpoint serves both reviewers — dispatch on the caller's role. */
    private boolean isFinanceManager() {
        return branchScope.currentRole() == Role.FINANCE_MANAGER;
    }

    /** Branch scope + maker-checker, then the workflow-state precondition. */
    private void requireState(AppUser me, Long branchId, Long createdBy, Long lastModifiedBy,
                              String label, boolean stateOk, Object actualState) {
        guard.requireCanReview(me, branchId, createdBy, lastModifiedBy, label);
        if (!stateOk) {
            throw DamsException.conflict("Document " + label + " is " + actualState
                + " — this action needs a different state");
        }
    }

    // ============================================================ internals

    private ReceiveDocument loadReceipt(Long orgId, Long id) {
        return receiveDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Receive document", id));
    }

    private ExpenseDocument loadExpense(Long orgId, Long id) {
        return expenseDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Expense document", id));
    }

    /** Public so the on-screen list export (rev 67) shows the same party / category / amount as the queue row. */
    public List<ReviewQueueItem> toReceiptItems(Long orgId, List<ReceiveDocument> docs) {
        if (docs.isEmpty()) {
            return List.of();
        }
        Map<Long, String> branchCodes = branchCodeMap(orgId);
        Map<Long, JobCard> jobCards = jobCardsById(orgId, docs.stream().map(ReceiveDocument::getJobCardId).toList());
        Map<Long, String> customerNames = customerNamesById(orgId,
            jobCards.values().stream().map(JobCard::getCustomerId).toList());
        Map<Long, String> categoryNames = receiveCategoryNames(orgId);
        Map<Long, List<SettlementLine>> linesByDoc = groupSettlementLines(orgId, docs.stream().map(ReceiveDocument::getId).toList());
        Long creditStatusId = creditStatusId(orgId);
        Set<Long> noFinanceModeIds = noFinanceModeIds(orgId);

        Set<Long> changed = editLock.changedByCashier(orgId, RECEIVE, docs.stream().map(ReceiveDocument::getId).toList());
        List<ReviewQueueItem> out = new ArrayList<>(docs.size());
        for (ReceiveDocument d : docs) {
            JobCard jc = jobCards.get(d.getJobCardId());
            String party = jc == null ? "—" : (jc.getCustomerId() == null ? "—" : customerNames.getOrDefault(jc.getCustomerId(), "—"));
            String category = jc == null ? "—" : categoryNames.getOrDefault(jc.getCategoryId(), "—");
            List<SettlementLine> lines = linesByDoc.getOrDefault(d.getId(), List.of());
            BigDecimal lineSum = lines.stream().map(SettlementLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal amount = lineSum.signum() > 0 ? lineSum
                : (jc != null && jc.getInvoiceAmount() != null ? jc.getInvoiceAmount() : BigDecimal.ZERO);
            boolean hasOverride = lines.stream().anyMatch(l -> l.getOverriddenBy() != null);
            boolean isClaim = jc != null && jc.getClaimTypeId() != null;
            boolean isCashEligible = isDirectApproveEligible(jc, creditStatusId, noFinanceModeIds, lines);
            boolean isCredit = creditStatusId != null && jc != null && creditStatusId.equals(jc.getBusinessStatusId());

            out.add(new ReviewQueueItem("receipt", d.getId(), d.getDocumentNo(),
                d.getBranchId(), branchCode(orgId, d.getBranchId(), branchCodes),
                party, category, amount, false, hasOverride, d.getSubmittedAt(),
                d.getWorkflowStatus().name(), isClaim, isCashEligible, isCredit, false, null, d.getWorkflowStatus().name().equals("SUBMITTED") && changed.contains(d.getId())));
        }
        return out;
    }

    /** Public so the on-screen list export (rev 67) shows the same party / category / amount as the queue row. */
    public List<ReviewQueueItem> toExpenseItems(Long orgId, List<ExpenseDocument> docs) {
        if (docs.isEmpty()) {
            return List.of();
        }
        Map<Long, String> branchCodes = branchCodeMap(orgId);
        Map<Long, String> receiverNames = receiverNamesById(orgId, docs.stream().map(ExpenseDocument::getReceiverId).toList());
        Map<Long, String> categoryNames = expenseCategoryNames(orgId);
        Map<Long, List<ExpenseLine>> linesByDoc = groupExpenseLines(orgId, docs.stream().map(ExpenseDocument::getId).toList());
        Set<Long> claimStatusIds = expenseDocumentService.claimStatusIds(orgId);

        Set<Long> changed = editLock.changedByCashier(orgId, EXPENSE, docs.stream().map(ExpenseDocument::getId).toList());
        List<ReviewQueueItem> out = new ArrayList<>(docs.size());
        for (ExpenseDocument d : docs) {
            String party = receiverNames.getOrDefault(d.getReceiverId(), "—");
            String category = categoryNames.getOrDefault(d.getExpenseCategoryId(), "—");
            List<ExpenseLine> lines = linesByDoc.getOrDefault(d.getId(), List.of());
            BigDecimal amount = lines.stream().map(ExpenseLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            boolean hasOverride = lines.stream().anyMatch(l -> l.getOverriddenBy() != null);

            out.add(new ReviewQueueItem("expense", d.getId(), d.getDocumentNo(),
                d.getBranchId(), branchCode(orgId, d.getBranchId(), branchCodes),
                party, category, amount, d.isOverLimit(), hasOverride, d.getSubmittedAt(),
                d.getWorkflowStatus().name(), claimStatusIds.contains(d.getBusinessStatusId()), false, false,
                ExpenseDocumentService.preApprovalCovers(d, amount), d.getApprovalRequestedAt(), d.getWorkflowStatus().name().equals("SUBMITTED") && changed.contains(d.getId())));
        }
        return out;
    }

    private List<ReviewQueueItem> recentlyClosedClaims(Long orgId) {
        var closes = claimCloseRepo.findByOrgIdOrderByClosedAtDesc(orgId, Limit.of(RECENTLY_CLOSED_LIMIT));
        Map<Long, String> branchCodes = branchCodeMap(orgId);
        List<Long> jcIds = closes.stream().map(cc -> cc.getJobCardId()).toList();
        Map<Long, JobCard> jobCards = jobCardsById(orgId, jcIds);
        Map<Long, String> customerNames = customerNamesById(orgId,
            jobCards.values().stream().map(JobCard::getCustomerId).toList());
        Map<Long, String> categoryNames = receiveCategoryNames(orgId);

        List<ReceiveDocument> docs = jcIds.isEmpty() ? List.of()
            : receiveDocumentRepo.findByOrgIdAndJobCardIdInOrderByCreatedAtDesc(orgId, jcIds);
        Map<Long, ReceiveDocument> latestDocByJc = new HashMap<>();
        for (ReceiveDocument d : docs) {
            latestDocByJc.putIfAbsent(d.getJobCardId(), d);
        }

        List<ReviewQueueItem> out = new ArrayList<>(closes.size());
        for (var cc : closes) {
            JobCard jc = jobCards.get(cc.getJobCardId());
            if (jc == null) {
                continue;
            }
            ReceiveDocument doc = latestDocByJc.get(jc.getId());
            String party = (jc.getCustomerId() == null ? "—" : customerNames.getOrDefault(jc.getCustomerId(), "—"));
            String category = categoryNames.getOrDefault(jc.getCategoryId(), "—");
            String code = branchCodes.getOrDefault(jc.getBranchId(), "?");
            String ref = doc != null && doc.getDocumentNo() != null ? doc.getDocumentNo() : code + "-JC-" + jc.getId();
            Long docId = doc != null ? doc.getId() : jc.getId();
            out.add(new ReviewQueueItem("receipt", docId, ref, jc.getBranchId(),
                code, party, category,
                cc.getFinalAmount(), false, cc.isOverridden(), cc.getClosedAt(), "CLOSED",
                jc.getClaimTypeId() != null, false, false, false, null));
        }
        return out;
    }

    // --- batched reference-data loaders (keep the queues a fixed handful of queries) ---

    private Map<Long, String> branchCodeMap(Long orgId) {
        Map<Long, String> m = new HashMap<>();
        for (Branch b : branchRepo.findByOrgIdOrderByCodeAsc(orgId)) {
            m.put(b.getId(), b.getCode());
        }
        return m;
    }

    private Map<Long, JobCard> jobCardsById(Long orgId, List<Long> ids) {
        List<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, JobCard> m = new HashMap<>();
        for (JobCard jc : jobCardRepo.findByOrgIdAndIdIn(orgId, distinct)) {
            m.put(jc.getId(), jc);
        }
        return m;
    }

    private Map<Long, String> customerNamesById(Long orgId, List<Long> ids) {
        List<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> m = new HashMap<>();
        for (Customer c : customerRepo.findByOrgIdAndIdInOrderByNameAsc(orgId, distinct)) {
            m.put(c.getId(), c.getName());
        }
        return m;
    }

    private Map<Long, String> receiverNamesById(Long orgId, List<Long> ids) {
        List<Long> distinct = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> m = new HashMap<>();
        for (Receiver r : receiverRepo.findByOrgIdAndIdIn(orgId, distinct)) {
            m.put(r.getId(), r.getName());
        }
        return m;
    }

    private Map<Long, String> receiveCategoryNames(Long orgId) {
        Map<Long, String> m = new HashMap<>();
        for (ReceiveCategory c : receiveCategoryRepo.findByOrgIdOrderBySortOrderAscIdAsc(orgId)) {
            m.put(c.getId(), c.getName());
        }
        return m;
    }

    private Map<Long, String> expenseCategoryNames(Long orgId) {
        Map<Long, String> m = new HashMap<>();
        for (ExpenseCategory c : expenseCategoryRepo.findByOrgIdOrderBySortOrderAscIdAsc(orgId)) {
            m.put(c.getId(), c.getName());
        }
        return m;
    }

    private Map<Long, List<SettlementLine>> groupSettlementLines(Long orgId, List<Long> docIds) {
        Map<Long, List<SettlementLine>> byDoc = new HashMap<>();
        for (SettlementLine l : settlementLineRepo.findByOrgIdAndReceiveDocumentIdInOrderByLineNoAsc(orgId, docIds)) {
            byDoc.computeIfAbsent(l.getReceiveDocumentId(), k -> new ArrayList<>()).add(l);
        }
        return byDoc;
    }

    private Map<Long, List<ExpenseLine>> groupExpenseLines(Long orgId, List<Long> docIds) {
        Map<Long, List<ExpenseLine>> byDoc = new HashMap<>();
        for (ExpenseLine l : expenseLineRepo.findByOrgIdAndExpenseDocumentIdInOrderByLineNoAsc(orgId, docIds)) {
            byDoc.computeIfAbsent(l.getExpenseDocumentId(), k -> new ArrayList<>()).add(l);
        }
        return byDoc;
    }

    private String branchCode(Long orgId, Long branchId, Map<Long, String> cache) {
        return cache.computeIfAbsent(branchId,
            id -> branchRepo.findByIdAndOrgId(id, orgId).map(Branch::getCode).orElse("?"));
    }

    private static String describe(ReceiveDocument doc) {
        return doc.getDocumentNo() != null ? doc.getDocumentNo() : "#" + doc.getId();
    }

    private static String describe(ExpenseDocument doc) {
        return doc.getDocumentNo() != null ? doc.getDocumentNo() : "#" + doc.getId();
    }

    private static String overrideSummary(String lineId, Integer lineNo, BigDecimal before, BigDecimal after, String reason) {
        String where = lineId != null ? lineId : "L" + lineNo;
        return where + ": " + money(before) + " → " + money(after) + " — " + reason;
    }

    private static String money(BigDecimal n) {
        // null only happens for an invoice-amount override starting from "no invoice yet".
        return n == null ? "—" : "₹" + n.stripTrailingZeros().toPlainString();
    }

    /** Ordered detail map that drops entries with a null key or null value (audit detail is small JSON). */
    private static Map<String, Object> detail(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i] != null && kv[i + 1] != null) {
                m.put((String) kv[i], kv[i + 1]);
            }
        }
        return m;
    }
}
