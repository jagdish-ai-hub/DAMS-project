package com.dams.receive.service;

import com.dams.audit.service.CashierEditLock;
import com.dams.receive.dto.ReviseReceiptRequest;
import com.dams.attachment.service.AttachmentService;
import com.dams.audit.entity.EventType;
import com.dams.audit.service.AuditService;
import com.dams.audit.service.DocumentHistoryService;
import com.dams.branch.entity.Branch;
import com.dams.branch.entity.DocType;
import com.dams.branch.repository.BranchRepository;
import com.dams.branch.service.DocumentNumberService;
import com.dams.cash.service.CashDateLock;
import com.dams.common.exception.DamsException;
import com.dams.common.security.BranchScope;
import com.dams.config.TenantContext;
import com.dams.customer.entity.Customer;
import com.dams.customer.repository.CustomerRepository;
import com.dams.jobcard.dto.JobCardCreateRequest;
import com.dams.jobcard.dto.JobCardResponse;
import com.dams.jobcard.entity.ClaimClose;
import com.dams.jobcard.entity.JobCard;
import com.dams.jobcard.repository.ClaimCloseRepository;
import com.dams.jobcard.repository.JobCardRepository;
import com.dams.jobcard.service.JobCardService;
import com.dams.jobcard.service.PendingAmountCalculator;
import com.dams.masters.entity.ClaimType;
import com.dams.masters.entity.ReceiveBusinessStatus;
import com.dams.masters.entity.ReceiveCategory;
import com.dams.masters.entity.SettlementMode;
import com.dams.masters.repository.BankRepository;
import com.dams.masters.repository.ClaimTypeRepository;
import com.dams.masters.repository.ReceiveBusinessStatusRepository;
import com.dams.masters.repository.ReceiveCategoryRepository;
import com.dams.masters.repository.SettlementModeRepository;
import com.dams.receive.dto.CreateReceiptRequest;
import com.dams.receive.dto.ReceiveDocumentResponse;
import com.dams.receive.dto.SettlementLineInput;
import com.dams.receive.dto.SettlementLineResponse;
import com.dams.receive.entity.ReceiveDocument;
import com.dams.receive.entity.SettlementLine;
import com.dams.receive.entity.WorkflowStatus;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receive.repository.SettlementLineRepository;
import com.dams.attachment.entity.ParentType;
import com.dams.attachment.repository.AttachmentRepository;
import com.dams.user.entity.AppUser;
import com.dams.user.entity.Role;
import com.dams.user.repository.AppUserRepository;
import com.dams.vehicle.entity.Vehicle;
import com.dams.vehicle.repository.VehicleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Receive documents and their settlement lines — the cashier side of Stage 4.
 *
 * Key rules (AGENT.md / plan.md):
 *  - "Add Payment" appends a line to the job card's one open (settled = false) document; it
 *    never creates a second — enforced here and, as a backstop, by a partial unique index.
 *  - The document always posts under the job card's branch; a cashier can only touch job
 *    cards in their own home branch ({@link ReceivePaymentGuard}).
 *  - The number is assigned on submit, gap-free ({@link DocumentNumberService}); line ids
 *    ({@code {docNo}-L{n}}) are stamped then too and never reused.
 *  - After any line change the job-card-wide Pending Amount is recomputed; at 0 (with an
 *    invoice, no closed claim) the document auto-settles and a SYSTEM audit event is written.
 *  - No new document may be opened on a job card that has a ClaimClose (409).
 *  - Adding a line (Add Payment) to a VERIFIED/APPROVED document reopens it to SUBMITTED —
 *    a payment nobody has reviewed should never sit under an already-approved status.
 *  - Adding a line to a settled (auto-closed) document un-settles it the same way — and, if
 *    it was VERIFIED/APPROVED when it settled, also reopens it to SUBMITTED as above.
 */
@Service
public class ReceiveDocumentService {

    private static final Logger log = LoggerFactory.getLogger(ReceiveDocumentService.class);
    private static final String ENTITY = "ReceiveDocument";

    private final CashierEditLock editLock;

    private final ReceiveDocumentRepository receiveDocumentRepo;
    private final SettlementLineRepository settlementLineRepo;
    private final JobCardRepository jobCardRepo;
    private final JobCardService jobCardService;
    private final CustomerRepository customerRepo;
    private final VehicleRepository vehicleRepo;
    private final BranchRepository branchRepo;
    private final ReceiveCategoryRepository categoryRepo;
    private final ReceiveBusinessStatusRepository statusRepo;
    private final ClaimTypeRepository claimTypeRepo;
    private final SettlementModeRepository settlementModeRepo;
    private final BankRepository bankRepo;
    private final AppUserRepository userRepo;
    private final ClaimCloseRepository claimCloseRepo;
    private final AttachmentRepository attachmentRepo;
    private final DocumentNumberService documentNumberService;
    private final PendingAmountCalculator pendingAmountCalculator;
    private final ReceivePaymentGuard paymentGuard;
    private final CashDateLock cashDateLock;
    private final AuditService auditService;
    private final AttachmentService attachmentService;
    private final DocumentHistoryService documentHistoryService;
    private final BranchScope branchScope;

    public ReceiveDocumentService(ReceiveDocumentRepository receiveDocumentRepo,
                                  SettlementLineRepository settlementLineRepo,
                                  JobCardRepository jobCardRepo,
                                  JobCardService jobCardService,
                                  CustomerRepository customerRepo,
                                  VehicleRepository vehicleRepo,
                                  BranchRepository branchRepo,
                                  ReceiveCategoryRepository categoryRepo,
                                  ReceiveBusinessStatusRepository statusRepo,
                                  ClaimTypeRepository claimTypeRepo,
                                  SettlementModeRepository settlementModeRepo,
                                  BankRepository bankRepo,
                                  AppUserRepository userRepo,
                                  ClaimCloseRepository claimCloseRepo,
                                  AttachmentRepository attachmentRepo,
                                  DocumentNumberService documentNumberService,
                                  PendingAmountCalculator pendingAmountCalculator,
                                  ReceivePaymentGuard paymentGuard,
                                  CashDateLock cashDateLock,
                                  AuditService auditService,
                                  AttachmentService attachmentService,
                                  DocumentHistoryService documentHistoryService,
                                  BranchScope branchScope,
                                  CashierEditLock editLock) {
        this.editLock = editLock;
        this.receiveDocumentRepo = receiveDocumentRepo;
        this.settlementLineRepo = settlementLineRepo;
        this.jobCardRepo = jobCardRepo;
        this.jobCardService = jobCardService;
        this.customerRepo = customerRepo;
        this.vehicleRepo = vehicleRepo;
        this.branchRepo = branchRepo;
        this.categoryRepo = categoryRepo;
        this.statusRepo = statusRepo;
        this.claimTypeRepo = claimTypeRepo;
        this.settlementModeRepo = settlementModeRepo;
        this.bankRepo = bankRepo;
        this.userRepo = userRepo;
        this.claimCloseRepo = claimCloseRepo;
        this.attachmentRepo = attachmentRepo;
        this.documentNumberService = documentNumberService;
        this.pendingAmountCalculator = pendingAmountCalculator;
        this.paymentGuard = paymentGuard;
        this.cashDateLock = cashDateLock;
        this.auditService = auditService;
        this.attachmentService = attachmentService;
        this.documentHistoryService = documentHistoryService;
        this.branchScope = branchScope;
    }

    @Transactional(readOnly = true)
    public ReceiveDocumentResponse get(Long id) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, id);
        // Detail reads are branch-scoped for every role: a cashier sees only their home
        // branch (org-wide with the multi-branch toggle), an accountant their assigned
        // branches, FM / Owner everything. See BranchScope.
        if (!branchScope.canSeeBranch(doc.getBranchId())) {
            throw DamsException.forbidden("You do not have access to the branch of receive document " + id);
        }
        return assemble(doc);
    }

    /**
     * Re-run the auto-settle check after a change made outside this service — an Accountant
     * settlement-line override (Stage 7) shifts the job-card-wide Pending Amount.
     */
    @Transactional
    public void refreshSettlement(Long documentId) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = loadJobCardFor(orgId, doc);
        settleIfFullyPaid(orgId, jobCard, doc);
        receiveDocumentRepo.save(doc);
    }

    /** Resolve a document's {@code lineNo} to the settlement-line id — for the line attachment endpoints. */
    @Transactional(readOnly = true)
    public Long settlementLineId(Long documentId, Integer lineNo) {
        Long orgId = TenantContext.requireOrgId();
        load(orgId, documentId); // 404s / org check
        return settlementLineRepo.findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, documentId, lineNo)
            .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", lineNo))
            .getId();
    }

    /**
     * Create a receipt (with inline job-card create) or, if the job card already has an open
     * document, append the given lines to it — "Add Payment" via the full form.
     */
    @Transactional
    public ReceiveDocumentResponse create(CreateReceiptRequest request) {
        Long orgId = TenantContext.requireOrgId();

        JobCard jobCard = request.hasJobCardId()
            ? jobCardRepo.findByIdAndOrgId(request.getJobCardId(), orgId)
                .orElseThrow(() -> DamsException.notFound("Job card", request.getJobCardId()))
            : createJobCardInline(orgId, request);

        // A job card opened from an Expense has no customer yet: this receipt attaches it (rev 56).
        if (request.hasJobCardId() && jobCard.getCustomerId() == null) {
            String typedVehicle = com.dams.vehicle.entity.Vehicle.normalise(request.getVehicleNo());
            if (jobCard.getVehicleId() == null && jobCard.getVehicleNoText() == null
                && typedVehicle != null && !typedVehicle.isBlank()) {
                jobCard.setVehicleNoText(typedVehicle); // becomes a real Vehicle when the customer is attached
            }
            jobCardService.attachCustomerInternal(orgId, jobCard, request.getCustomerId(),
                request.getCustomerName(), request.getCustomerPhone());
        }

        // Linking an existing job card (rev 68): a contact / chassis typed on this receipt fills the
        // card's blank ones but never overwrites what is already recorded — editing those is the
        // job-card edit's job, and a stray paste here must not rewrite an earlier receipt's detail.
        if (request.hasJobCardId()) {
            String contact = blankToNull(request.getContactPhone());
            if (contact != null && jobCard.getContactPhone() == null) {
                jobCard.setContactPhone(contact);
            }
            String chassis = JobCard.normaliseChassis(request.getChassisNo());
            if (chassis != null && jobCard.getChassisNo() == null) {
                jobCard.setChassisNo(chassis);
            }
        }

        AppUser me = paymentGuard.requireCanPost(orgId, jobCard);

        if (claimCloseRepo.existsByOrgIdAndJobCardId(orgId, jobCard.getId())) {
            throw DamsException.conflict("Job card " + referenceOf(orgId, jobCard)
                + " has a closed claim — no new receipt can be opened against it");
        }

        ReceiveDocument doc = receiveDocumentRepo
            .findByOrgIdAndJobCardIdAndSettledFalseAndWorkflowStatusNot(orgId, jobCard.getId(), WorkflowStatus.REJECTED)
            .orElse(null);
        boolean opened = false;
        if (doc == null) {
            doc = openDraft(orgId, jobCard, me.getId());
            opened = true;
        }

        List<SettlementLine> added = appendLines(orgId, doc, request.getLines(), me.getId(), jobCard.getClaimTypeId() != null);
        doc.setLastModifiedBy(me.getId());

        if (opened) {
            auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.CREATED, me.getId(),
                Map.of("jobCardId", jobCard.getId()));
        }
        for (SettlementLine l : added) {
            auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.LINE_ADDED, me.getId(),
                orderedDetail("lineNo", l.getLineNo(), "amount", l.getAmount()));
        }

        if (request.isSubmit()) {
            submitInternal(orgId, doc, me.getId(), false);
        }

        settleIfFullyPaid(orgId, jobCard, doc);
        receiveDocumentRepo.save(doc);
        log.info("Receipt {}: orgId={} docId={} jobCardId={} linesAdded={} submitted={}",
            opened ? "created" : "appended", orgId, doc.getId(), jobCard.getId(), added.size(), request.isSubmit());
        return assemble(doc);
    }

    /**
     * "Add Payment" — one line onto the job card's open document. Never a second document.
     * Normally the Cashier, in their own home branch. An Accountant may also add one (rev 49)
     * while they're actively reviewing the document (SUBMITTED or FM_QUERIED) — branch-scoped
     * by their assigned branches, not a home branch.
     * <p>
     * {@code last_modified_by} only moves for the <b>Cashier</b> — the maker whose entry the
     * Accountant/FM must still check fresh. An Accountant's own Add Payment leaves it alone,
     * same as every other review action ({@code ReviewService}/{@code ReviewGuard}): the
     * three-role chain (Cashier → Accountant → Finance Manager) is the maker-checker, not a
     * second person in the same role — an Accountant may fix a line and still verify or
     * resend-to-FM the same document, exactly as they already can with a line override.
     */
    @Transactional
    public ReceiveDocumentResponse addLine(Long documentId, SettlementLineInput input) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = jobCardRepo.findByIdAndOrgId(doc.getJobCardId(), orgId)
            .orElseThrow(() -> DamsException.notFound("Job card", doc.getJobCardId()));
        boolean asAccountant = branchScope.currentRole() == Role.ACCOUNTANT;
        AppUser me = asAccountant
            ? requireAccountantCanAddLine(orgId, jobCard, doc)
            : paymentGuard.requireCanPost(orgId, jobCard);

        if (doc.getWorkflowStatus() == WorkflowStatus.REJECTED) {
            throw DamsException.conflict("Document " + describe(doc) + " was rejected — add the payment to a new receipt");
        }
        if (claimCloseRepo.existsByOrgIdAndJobCardId(orgId, jobCard.getId())) {
            throw DamsException.conflict("Job card " + referenceOf(orgId, jobCard)
                + " already has a closed claim — no new receipts or payments can be recorded against it");
        }

        // A settled (auto-closed) document reopens the same way a VERIFIED/APPROVED one does:
        // un-settle it here and let the new line through. Every existing line stays locked
        // (appendLines only ever adds); if it was VERIFIED/APPROVED it also drops back to
        // SUBMITTED below, same as the unsettled reopen case.
        boolean wasSettled = doc.isSettled();
        if (wasSettled) {
            doc.setSettled(false);
        }

        SettlementLine line = appendLines(orgId, doc, List.of(input), me.getId(), jobCard.getClaimTypeId() != null).get(0);
        // Cashier: this is the maker's own edit, same as any other line — last_modified_by
        // moves to them so the Accountant/FM checks it fresh. Accountant: same rule as every
        // other review action (ReviewService/ReviewGuard) — never touch last_modified_by, so
        // the same Accountant can still verify or resend-to-FM their own fix afterward. The
        // FM's later look stays the genuine third pair of eyes; it was never meant to require
        // a second Accountant.
        if (!asAccountant) {
            doc.setLastModifiedBy(me.getId());
        }
        Map<String, Object> lineAddedDetail = new LinkedHashMap<>();
        lineAddedDetail.put("lineNo", line.getLineNo());
        lineAddedDetail.put("amount", line.getAmount());
        if (asAccountant) {
            lineAddedDetail.put("addedByAccountant", true);
        }
        auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.LINE_ADDED, me.getId(), lineAddedDetail);

        if (wasSettled) {
            auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.SETTLED, me.getId(),
                orderedDetail("documentNo", doc.getDocumentNo(), "unsettled", true));
        }

        // A new payment on an already-reviewed document means the Accountant/FM approved a
        // smaller picture than what's now on record — reopen it for re-review rather than
        // leaving a payment nobody has checked sitting under an APPROVED/VERIFIED status.
        if (doc.getWorkflowStatus() == WorkflowStatus.VERIFIED || doc.getWorkflowStatus() == WorkflowStatus.APPROVED) {
            WorkflowStatus reopenedFrom = doc.getWorkflowStatus();
            doc.setWorkflowStatus(WorkflowStatus.SUBMITTED);
            doc.setSubmittedAt(Instant.now());
            auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.SUBMITTED, me.getId(),
                orderedDetail("documentNo", doc.getDocumentNo(), "reopenedFrom", reopenedFrom.name()));
        }

        settleIfFullyPaid(orgId, jobCard, doc);
        receiveDocumentRepo.save(doc);
        log.info("Settlement line added: orgId={} docId={} {} amount={}",
            orgId, doc.getId(), line.getLineId() != null ? line.getLineId() : "L" + line.getLineNo(), line.getAmount());
        return assemble(doc);
    }

    @Transactional
    public ReceiveDocumentResponse submit(Long documentId) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = loadJobCardFor(orgId, doc);
        AppUser me = paymentGuard.requireCanPost(orgId, jobCard);

        if (doc.getWorkflowStatus() != WorkflowStatus.DRAFT) {
            throw DamsException.conflict("Only a draft can be submitted (document " + describe(doc)
                + " is " + doc.getWorkflowStatus() + ")");
        }
        submitInternal(orgId, doc, me.getId(), false);
        settleIfFullyPaid(orgId, jobCard, doc);
        receiveDocumentRepo.save(doc);
        return assemble(doc);
    }

    /** Fix-and-resubmit: a QUERIED document goes back to SUBMITTED after the cashier's edits. */
    @Transactional
    public ReceiveDocumentResponse resubmit(Long documentId) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = loadJobCardFor(orgId, doc);
        AppUser me = paymentGuard.requireCanPost(orgId, jobCard);

        if (doc.getWorkflowStatus() != WorkflowStatus.QUERIED) {
            throw DamsException.conflict("Only a queried document can be resubmitted (document "
                + describe(doc) + " is " + doc.getWorkflowStatus() + ")");
        }
        submitInternal(orgId, doc, me.getId(), true);
        settleIfFullyPaid(orgId, jobCard, doc);
        receiveDocumentRepo.save(doc);
        return assemble(doc);
    }

    /**
     * rev 110 — the Cashier corrects a SUBMITTED receipt that nobody has verified yet. Header, changed, new and
     * removed payments are saved together, with a reason; it stays SUBMITTED and the history keeps old → new.
     */
    @Transactional
    public ReceiveDocumentResponse revise(Long documentId, ReviseReceiptRequest request) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = loadJobCardFor(orgId, doc);
        AppUser me = paymentGuard.requireCanPost(orgId, jobCard);
        requireRevisable(orgId, doc, jobCard);

        CashierEditLock.Lock lock = editLock.forDocument(orgId, ENTITY, doc.getId());
        List<String> changes = new java.util.ArrayList<>();
        if (request.getHeader() != null) {
            Map<String, String> before = headerSnapshot(orgId, jobCard);
            jobCardService.patch(jobCard.getId(), request.getHeader());
            jobCard = loadJobCardFor(orgId, doc);
            headerSnapshot(orgId, jobCard).forEach((label, now) -> {
                if (!now.equals(before.get(label))) {
                    changes.add(label + " " + before.get(label) + " → " + now);
                }
            });
        }
        boolean isClaim = jobCard.getClaimTypeId() != null;
        for (Integer lineNo : request.getRemovedLineNos()) {
            SettlementLine line = revisableLine(orgId, doc, lock, lineNo);
            requireCashDayOpen(orgId, doc, line);
            changes.add("Payment " + lineNo + " removed (" + describeLine(orgId, line) + ")");
            settlementLineRepo.delete(line);
        }
        for (ReviseReceiptRequest.Line input : request.getLines()) {
            if (input.getLineNo() == null) {
                SettlementLine added = appendLines(orgId, doc, List.of(input), me.getId(), isClaim).get(0);
                changes.add("Payment " + added.getLineNo() + " added (" + describeLine(orgId, added) + ")");
                auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.LINE_ADDED, me.getId(),
                    orderedDetail("lineNo", added.getLineNo(), "amount", added.getAmount()));
                continue;
            }
            SettlementLine line = settlementLineRepo
                .findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, documentId, input.getLineNo())
                .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", input.getLineNo()));
            if (sameAs(line, input)) {
                continue;
            }
            revisableLine(orgId, doc, lock, input.getLineNo());
            requireCashDayOpen(orgId, doc, line);
            String before = describeLine(orgId, line);
            applyLineInput(orgId, doc.getBranchId(), line, input, isClaim);
            settlementLineRepo.save(line);
            changes.add("Payment " + input.getLineNo() + ": " + before + " → " + describeLine(orgId, line));
        }
        if (changes.isEmpty()) {
            throw DamsException.badRequest("Nothing was changed on " + describe(doc));
        }
        if (settlementLineRepo.findByOrgIdAndReceiveDocumentIdOrderByLineNoAsc(orgId, doc.getId()).isEmpty()) {
            throw DamsException.badRequest("A submitted receipt needs at least one payment (document " + describe(doc) + ")");
        }

        doc.setSubmittedAt(Instant.now());
        doc.setLastModifiedBy(me.getId());
        auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.SUBMITTED, me.getId(),
            changeDetail(doc.getDocumentNo(), request.getReason(), changes));
        // A lower payment or a higher invoice can leave money pending again.
        if (doc.isSettled() && (jobCard.getInvoiceAmount() == null
                || pendingAmountCalculator.forJobCard(jobCard).signum() != 0)) {
            doc.setSettled(false);
        }
        settleIfFullyPaid(orgId, jobCard, doc);
        receiveDocumentRepo.save(doc);
        log.info("ReceiveDocument changed by cashier: orgId={} branchId={} docId={} documentNo={} by={} changes={}",
            orgId, doc.getBranchId(), doc.getId(), doc.getDocumentNo(), me.getId(), changes.size());
        return assemble(doc);
    }

    private void requireRevisable(Long orgId, ReceiveDocument doc, JobCard jobCard) {
        if (doc.getWorkflowStatus() != WorkflowStatus.SUBMITTED) {
            throw DamsException.conflict("Document " + describe(doc) + " is " + doc.getWorkflowStatus()
                + " — it can only be changed while it is waiting for the accountant");
        }
        if (pendingAmountCalculator.hasClaimClose(orgId, jobCard.getId())) {
            throw DamsException.conflict("The claim on the job card of " + describe(doc) + " is closed — it can't be changed");
        }
    }

    private SettlementLine revisableLine(Long orgId, ReceiveDocument doc, CashierEditLock.Lock lock, Integer lineNo) {
        SettlementLine line = settlementLineRepo
            .findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, doc.getId(), lineNo)
            .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", lineNo));
        if (lock.isLocked(line.getLineNo(), line.getCreatedAt(), line.getOverriddenBy())) {
            throw DamsException.conflict("Payment " + lineNo + " of " + describe(doc)
                + " has already been checked — it can't be changed");
        }
        return line;
    }

    private void requireCashDayOpen(Long orgId, ReceiveDocument doc, SettlementLine line) {
        SettlementMode mode = settlementModeRepo.findByIdAndOrgId(line.getSettlementModeId(), orgId).orElse(null);
        cashDateLock.requireCashLineDateOpen(orgId, doc.getBranchId(), line.getTransactionDate(),
            mode != null && mode.isCash(), "settlement");
    }

    private static boolean sameAs(SettlementLine line, SettlementLineInput in) {
        return line.getAmount().compareTo(in.getAmount()) == 0
            && line.getTransactionDate().equals(in.getTransactionDate())
            && line.getSettlementModeId().equals(in.getSettlementModeId())
            && java.util.Objects.equals(line.getBankId(), in.getBankId())
            && java.util.Objects.equals(line.getTransactionRef(), blankToNull(in.getTransactionRef()))
            && java.util.Objects.equals(line.getRemark(), blankToNull(in.getRemark()));
    }

    /** One payment in words, for the change history. */
    private String describeLine(Long orgId, SettlementLine line) {
        String mode = settlementModeRepo.findByIdAndOrgId(line.getSettlementModeId(), orgId)
            .map(SettlementMode::getName).orElse("?");
        String bank = line.getBankId() == null ? ""
            : " " + bankRepo.findByIdAndOrgId(line.getBankId(), orgId).map(b -> b.getName()).orElse("?");
        return "₹" + line.getAmount().stripTrailingZeros().toPlainString() + " " + mode + bank + " " + line.getTransactionDate()
            + (line.getTransactionRef() == null ? "" : " ref " + line.getTransactionRef())
            + (line.getRemark() == null ? "" : " (" + line.getRemark() + ")");
    }

    private Map<String, String> headerSnapshot(Long orgId, JobCard jc) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("Invoice no", text(jc.getInvoiceNo()));
        m.put("Invoice amount", jc.getInvoiceAmount() == null ? "—" : "₹" + jc.getInvoiceAmount().stripTrailingZeros().toPlainString());
        m.put("Vehicle", text(jc.getVehicleId() == null ? jc.getVehicleNoText()
            : vehicleRepo.findByIdAndOrgId(jc.getVehicleId(), orgId).map(Vehicle::getVehicleNo).orElse(null)));
        m.put("Contact", text(jc.getContactPhone()));
        m.put("Chassis", text(jc.getChassisNo()));
        m.put("Job ID", text(jc.getDbmId()));
        m.put("Customer type", jc.isB2b() ? "B2B" : "B2C");
        m.put("GST no", text(jc.getGstNo()));
        m.put("Category", text(categoryRepo.findByIdAndOrgId(jc.getCategoryId(), orgId).map(c -> c.getName()).orElse(null)));
        m.put("Claim type", text(jc.getClaimTypeId() == null ? null
            : claimTypeRepo.findByIdAndOrgId(jc.getClaimTypeId(), orgId).map(c -> c.getName()).orElse(null)));
        m.put("Status", text(statusRepo.findByIdAndOrgId(jc.getBusinessStatusId(), orgId).map(s -> s.getName()).orElse(null)));
        return m;
    }

    private static String text(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }

    @Transactional
    public ReceiveDocumentResponse updateLine(Long documentId, Integer lineNo, SettlementLineInput input) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = loadJobCardFor(orgId, doc);
        AppUser me = paymentGuard.requireCanPost(orgId, jobCard);
        requireEditableLines(doc);

        SettlementLine line = settlementLineRepo
            .findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, documentId, lineNo)
            .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", lineNo));

        // Editing a cash-mode line on an already-closed cash day would rewrite its drawer — refuse.
        SettlementMode existingMode = settlementModeRepo.findByIdAndOrgId(line.getSettlementModeId(), orgId).orElse(null);
        cashDateLock.requireCashLineDateOpen(orgId, doc.getBranchId(), line.getTransactionDate(),
            existingMode != null && existingMode.isCash(), "settlement");

        applyLineInput(orgId, doc.getBranchId(), line, input, jobCard.getClaimTypeId() != null);
        settlementLineRepo.save(line);
        doc.setLastModifiedBy(me.getId());
        receiveDocumentRepo.save(doc);
        settleIfFullyPaid(orgId, jobCard, doc);
        return assemble(doc);
    }

    @Transactional
    public ReceiveDocumentResponse deleteLine(Long documentId, Integer lineNo) {
        Long orgId = TenantContext.requireOrgId();
        ReceiveDocument doc = load(orgId, documentId);
        JobCard jobCard = loadJobCardFor(orgId, doc);
        AppUser me = paymentGuard.requireCanPost(orgId, jobCard);
        requireEditableLines(doc);

        SettlementLine line = settlementLineRepo
            .findByOrgIdAndReceiveDocumentIdAndLineNo(orgId, documentId, lineNo)
            .orElseThrow(() -> DamsException.notFound("Settlement line", "lineNo", lineNo));
        // Removing a cash-mode line from an already-closed cash day would rewrite its drawer — refuse.
        SettlementMode existingMode = settlementModeRepo.findByIdAndOrgId(line.getSettlementModeId(), orgId).orElse(null);
        cashDateLock.requireCashLineDateOpen(orgId, doc.getBranchId(), line.getTransactionDate(),
            existingMode != null && existingMode.isCash(), "settlement");
        // line_no is not renumbered — the number (and later the line id) is never reused.
        settlementLineRepo.delete(line);
        doc.setLastModifiedBy(me.getId());
        receiveDocumentRepo.save(doc);
        return assemble(doc);
    }

    // ------------------------------------------------------------------ internals

    private JobCard createJobCardInline(Long orgId, CreateReceiptRequest r) {
        if (r.getCategoryId() == null || r.getBusinessStatusId() == null) {
            throw DamsException.badRequest(
                "categoryId and businessStatusId are required when creating a job card inline");
        }
        if (r.getCustomerId() == null && (r.getCustomerName() == null || r.getCustomerName().isBlank())) {
            // A receipt always has a customer; only an Expense may open a job card without one.
            throw DamsException.badRequest("Customer name is required");
        }
        JobCardCreateRequest jc = new JobCardCreateRequest();
        jc.setCustomerId(r.getCustomerId());
        jc.setCustomerName(r.getCustomerName());
        jc.setCustomerPhone(r.getCustomerPhone());
        jc.setContactPhone(r.getContactPhone());
        jc.setChassisNo(r.getChassisNo());
        jc.setVehicleId(r.getVehicleId());
        jc.setVehicleNo(r.getVehicleNo());
        jc.setDbmId(r.getDbmId());
        jc.setInvoiceNo(r.getInvoiceNo());
        jc.setInvoiceAmount(r.getInvoiceAmount());
        jc.setB2b(r.getB2b());
        jc.setGstNo(r.getGstNo());
        jc.setCategoryId(r.getCategoryId());
        jc.setClaimTypeId(r.getClaimTypeId());
        jc.setBusinessStatusId(r.getBusinessStatusId());
        // JobCardService forces a cashier's branch to their home branch and validates B2B/GST.
        JobCardResponse created = jobCardService.create(jc);
        return jobCardRepo.findByIdAndOrgId(created.id(), orgId).orElseThrow();
    }

    private ReceiveDocument openDraft(Long orgId, JobCard jobCard, Long userId) {
        ReceiveDocument doc = new ReceiveDocument();
        doc.setOrgId(orgId);
        doc.setBranchId(jobCard.getBranchId());   // never from the request
        doc.setJobCardId(jobCard.getId());
        doc.setWorkflowStatus(WorkflowStatus.DRAFT);
        doc.setCreatedBy(userId);
        doc.setLastModifiedBy(userId);
        return receiveDocumentRepo.save(doc);
    }

    private List<SettlementLine> appendLines(Long orgId, ReceiveDocument doc,
                                             List<SettlementLineInput> inputs, Long createdByUserId, boolean isClaim) {
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        // Monotonic counter, never max(line_no)+1: deletes are physical, so the max
        // would re-stamp a voided line's {documentNo}-L{n} id. Callers persist doc.
        int nextLineNo = doc.getLineNoSeq() + 1;
        List<SettlementLine> saved = new java.util.ArrayList<>();
        for (SettlementLineInput input : inputs) {
            SettlementLine line = new SettlementLine();
            line.setOrgId(orgId);
            line.setReceiveDocumentId(doc.getId());
            line.setLineNo(nextLineNo);
            // If the document already has a number (Add Payment onto a submitted doc), stamp
            // the line id now; otherwise it is stamped at submit.
            if (doc.getDocumentNo() != null) {
                line.setLineId(doc.getDocumentNo() + "-L" + nextLineNo);
            }
            line.setCreatedBy(createdByUserId);
            applyLineInput(orgId, doc.getBranchId(), line, input, isClaim);
            saved.add(settlementLineRepo.save(line));
            nextLineNo++;
        }
        doc.setLineNoSeq(nextLineNo - 1);
        return saved;
    }

    /**
     * {@code isClaim} lets a Warranty/AMC/CGW job card record a ₹0 line — the whole amount
     * may be covered by the OEM claim rather than collected from the customer at all, and the
     * final figure is only known at Close Claim time. A non-claim line still must be > 0.
     */
    private void applyLineInput(Long orgId, Long branchId, SettlementLine line, SettlementLineInput input, boolean isClaim) {
        if (!isClaim && input.getAmount().signum() <= 0) {
            throw DamsException.badRequest("amount must be greater than 0");
        }
        SettlementMode mode = settlementModeRepo.findByIdAndOrgId(input.getSettlementModeId(), orgId)
            .orElseThrow(() -> DamsException.notFound("Settlement mode", input.getSettlementModeId()));
        if (!mode.isActive()) {
            throw DamsException.badRequest("Settlement mode '" + mode.getName() + "' is inactive");
        }
        if (mode.isRequiresBank() && input.getBankId() == null) {
            throw DamsException.badRequest("Settlement mode '" + mode.getName() + "' needs a bank");
        }
        // A cash-mode line dated into an already-closed cash day would silently change that
        // day's drawer position — refuse it (Stage 6).
        cashDateLock.requireCashLineDateOpen(orgId, branchId, input.getTransactionDate(), mode.isCash(), "settlement");
        Long bankId = null;
        if (input.getBankId() != null) {
            bankId = bankRepo.findByIdAndOrgId(input.getBankId(), orgId)
                .orElseThrow(() -> DamsException.notFound("Bank", input.getBankId()))
                .getId();
        }
        line.setTransactionDate(input.getTransactionDate());
        line.setSettlementModeId(mode.getId());
        line.setAmount(input.getAmount());
        line.setBankId(bankId);
        line.setTransactionRef(blankToNull(input.getTransactionRef()));
        line.setRemark(blankToNull(input.getRemark()));
    }

    private void submitInternal(Long orgId, ReceiveDocument doc, Long actorId, boolean resubmit) {
        List<SettlementLine> lines = settlementLineRepo
            .findByOrgIdAndReceiveDocumentIdOrderByLineNoAsc(orgId, doc.getId());
        if (lines.isEmpty()) {
            throw DamsException.badRequest("Add at least one settlement line before submitting");
        }
        // A cash-mode line added before the day-close must not slip into the locked
        // day on submit — line-add time checks are not enough. Before numbering, so a
        // refusal never consumes a document number.
        Map<Long, SettlementMode> modes = new HashMap<>();
        for (SettlementMode mode : settlementModeRepo.findByOrgIdOrderBySortOrderAscIdAsc(orgId)) {
            modes.put(mode.getId(), mode);
        }
        for (SettlementLine l : lines) {
            SettlementMode mode = modes.get(l.getSettlementModeId());
            if (mode == null) {
                throw DamsException.notFound("Settlement mode", l.getSettlementModeId());
            }
            cashDateLock.requireCashLineDateOpen(orgId, doc.getBranchId(), l.getTransactionDate(),
                mode.isCash(), "settlement");
        }
        if (doc.getDocumentNo() == null) {
            Branch branch = branchRepo.findByIdAndOrgId(doc.getBranchId(), orgId)
                .orElseThrow(() -> DamsException.notFound("Branch", doc.getBranchId()));
            doc.setDocumentNo(documentNumberService.nextNumber(orgId, branch, DocType.R));
        }
        for (SettlementLine l : lines) {
            if (l.getLineId() == null) {
                l.setLineId(doc.getDocumentNo() + "-L" + l.getLineNo());
            }
        }
        settlementLineRepo.saveAll(lines);

        doc.setWorkflowStatus(WorkflowStatus.SUBMITTED);
        doc.setSubmittedAt(Instant.now());
        doc.setLastModifiedBy(actorId);
        auditService.recordUserEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.SUBMITTED, actorId,
            orderedDetail("documentNo", doc.getDocumentNo(), "resubmit", resubmit));
        log.info("ReceiveDocument {}: orgId={} docId={} documentNo={}",
            resubmit ? "resubmitted" : "submitted", orgId, doc.getId(), doc.getDocumentNo());
    }

    /**
     * Recompute the job-card-wide Pending Amount; if it is 0 (invoice present, no closed
     * claim) flip the open document to settled and record a SYSTEM event. The
     * claim-close-forces-settled path is added in Stage 8.
     */
    private void settleIfFullyPaid(Long orgId, JobCard jobCard, ReceiveDocument doc) {
        if (doc.isSettled()
            || doc.getWorkflowStatus() == WorkflowStatus.DRAFT
            || doc.getWorkflowStatus() == WorkflowStatus.REJECTED) {
            return;
        }
        if (jobCard.getInvoiceAmount() == null || pendingAmountCalculator.hasClaimClose(orgId, jobCard.getId())) {
            return;
        }
        if (pendingAmountCalculator.forJobCard(jobCard).signum() != 0) {
            return;
        }
        doc.setSettled(true);
        auditService.recordSystemEvent(ENTITY, doc.getId(), doc.getBranchId(), EventType.SETTLED,
            orderedDetail("pendingAmount", BigDecimal.ZERO, "invoiceAmount", jobCard.getInvoiceAmount()));

        // rev 72: settling does NOT freeze the document's files any more — it is still under
        // review, and a query for a missing bill must be answerable. They freeze on approval.
        log.info("ReceiveDocument auto-settled at pending 0: orgId={} docId={} documentNo={}",
            orgId, doc.getId(), doc.getDocumentNo());
    }

    private void requireEditableLines(ReceiveDocument doc) {
        if (doc.getWorkflowStatus() != WorkflowStatus.DRAFT && doc.getWorkflowStatus() != WorkflowStatus.QUERIED) {
            throw DamsException.conflict("Settlement lines can only be edited while the document is a draft"
                + " or queried (document " + describe(doc) + " is " + doc.getWorkflowStatus() + ")."
                + " Use Add Payment to add a new line to an open document.");
        }
    }

    private ReceiveDocument load(Long orgId, Long id) {
        return receiveDocumentRepo.findByIdAndOrgId(id, orgId)
            .orElseThrow(() -> DamsException.notFound("Receive document", id));
    }

    private JobCard loadJobCardFor(Long orgId, ReceiveDocument doc) {
        return jobCardRepo.findByIdAndOrgId(doc.getJobCardId(), orgId)
            .orElseThrow(() -> DamsException.notFound("Job card", doc.getJobCardId()));
    }

    // ------------------------------------------------------------------ read model

    private ReceiveDocumentResponse assemble(ReceiveDocument doc) {
        Long orgId = doc.getOrgId();
        JobCard jc = jobCardRepo.findByIdAndOrgId(doc.getJobCardId(), orgId).orElseThrow();
        Branch branch = branchRepo.findByIdAndOrgId(doc.getBranchId(), orgId).orElse(null);
        Customer customer = customerRepo.findByIdAndOrgId(jc.getCustomerId(), orgId).orElse(null);
        Vehicle vehicle = jc.getVehicleId() == null ? null
            : vehicleRepo.findByIdAndOrgId(jc.getVehicleId(), orgId).orElse(null);
        ReceiveCategory category = categoryRepo.findByIdAndOrgId(jc.getCategoryId(), orgId).orElse(null);
        ClaimType claimType = jc.getClaimTypeId() == null ? null
            : claimTypeRepo.findByIdAndOrgId(jc.getClaimTypeId(), orgId).orElse(null);
        ReceiveBusinessStatus status = statusRepo.findByIdAndOrgId(jc.getBusinessStatusId(), orgId).orElse(null);
        ClaimClose claimClose = claimCloseRepo.findByOrgIdAndJobCardId(orgId, jc.getId()).orElse(null);

        List<SettlementLine> lines = settlementLineRepo
            .findByOrgIdAndReceiveDocumentIdOrderByLineNoAsc(orgId, doc.getId());
        List<SettlementLineResponse> lineDtos = toLineDtos(orgId, lines,
            editLock.forDocument(orgId, ENTITY, doc.getId()));

        BigDecimal totalReceived = lines.stream()
            .map(SettlementLine::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean claimClosed = claimClose != null;
        BigDecimal pending = pendingAmountCalculator.forJobCard(jc, claimClosed);

        String createdByName = userRepo.findNameByIdAndOrganization_Id(doc.getCreatedBy(), orgId).orElse(null);
        String branchCode = branch != null ? branch.getCode() : "?";

        return new ReceiveDocumentResponse(
            doc.getId(),
            doc.getDocumentNo(),
            doc.getWorkflowStatus().name(),
            doc.isSettled(),
            jc.getId(),
            JobCardResponse.reference(branchCode, jc.getId()),
            doc.getBranchId(),
            branch != null ? branch.getCode() : null,
            branch != null ? branch.getName() : null,
            jc.getCustomerId(),
            customer != null ? customer.getName() : null,
            customer != null ? customer.getPhone() : null,
            vehicle != null ? vehicle.getVehicleNo() : null,
            jc.getContactPhone(),
            jc.getChassisNo(),
            jc.getDbmId(),
            jc.getInvoiceNo(),
            jc.getInvoiceAmount(),
            jc.isB2b(),
            jc.getGstNo(),
            jc.getCategoryId(),
            category != null ? category.getName() : null,
            jc.getClaimTypeId(),
            claimType != null ? claimType.getName() : null,
            jc.getClaimTypeId() != null,
            jc.getBusinessStatusId(),
            status != null ? status.getName() : null,
            pending,
            claimClosed,
            claimClose != null ? claimClose.getFinalAmount() : null,
            claimClose != null && claimClose.isOverridden(),
            claimClose != null ? claimClose.getOverrideReason() : null,
            totalReceived,
            paymentGuard.canRecordPayment(orgId, jc, pending, claimClosed) && !doc.isSettled(),
            doc.getCreatedBy(),
            createdByName,
            doc.getLastModifiedBy(),
            doc.getCreatedAt(),
            doc.getSubmittedAt(),
            lineDtos,
            documentHistoryService.forDocument(ENTITY, doc.getId()));
    }

    private List<SettlementLineResponse> toLineDtos(Long orgId, List<SettlementLine> lines, CashierEditLock.Lock lock) {
        Map<Long, String> modeNames = settlementModeRepo.findByOrgIdOrderBySortOrderAscIdAsc(orgId).stream()
            .collect(Collectors.toMap(SettlementMode::getId, SettlementMode::getName));
        Map<Long, String> bankNames = bankRepo.findByOrgIdOrderBySortOrderAscIdAsc(orgId).stream()
            .collect(Collectors.toMap(b -> b.getId(), b -> b.getName()));

        // One grouped count instead of one query per line.
        Map<Long, Integer> attachmentCounts = new HashMap<>();
        if (!lines.isEmpty()) {
            for (Object[] row : attachmentRepo.countByParentIdIn(
                    orgId, ParentType.SETTLEMENT_LINE, lines.stream().map(SettlementLine::getId).toList())) {
                attachmentCounts.put((Long) row[0], ((Number) row[1]).intValue());
            }
        }

        return lines.stream().map(l -> new SettlementLineResponse(
            l.getId(),
            l.getLineNo(),
            l.getLineId(),
            l.getTransactionDate(),
            l.getSettlementModeId(),
            modeNames.get(l.getSettlementModeId()),
            l.getAmount(),
            l.getOriginalAmount(),
            l.getBankId(),
            l.getBankId() != null ? bankNames.get(l.getBankId()) : null,
            l.getTransactionRef(),
            l.getRemark(),
            l.getOverriddenBy() != null,
            l.getOverrideReason(),
            l.getOverriddenAt(),
            attachmentCounts.getOrDefault(l.getId(), 0),
            l.getCreatedAt(),
            lock.isLocked(l.getLineNo(), l.getCreatedAt(), l.getOverriddenBy())
        )).toList();
    }

    private String referenceOf(Long orgId, JobCard jc) {
        String code = branchRepo.findByIdAndOrgId(jc.getBranchId(), orgId).map(Branch::getCode).orElse("?");
        return JobCardResponse.reference(code, jc.getId());
    }

    /**
     * An Accountant may add a settlement line (rev 49) only while they're actively reviewing
     * the document — SUBMITTED or FM_QUERIED — and only in one of their assigned branches
     * ({@link BranchScope#canSeeBranch}, not a single home branch like the Cashier).
     */
    private AppUser requireAccountantCanAddLine(Long orgId, JobCard jobCard, ReceiveDocument doc) {
        AppUser me = userRepo.findByIdAndOrganization_Id(branchScope.currentUserId(), orgId)
            .orElseThrow(() -> DamsException.forbidden("The signed-in user is not part of this organization"));
        if (!branchScope.canSeeBranch(jobCard.getBranchId())) {
            throw DamsException.forbidden("You are not assigned to the branch of job card " + referenceOf(orgId, jobCard));
        }
        if (doc.getWorkflowStatus() != WorkflowStatus.SUBMITTED && doc.getWorkflowStatus() != WorkflowStatus.FM_QUERIED) {
            throw DamsException.conflict("Document " + describe(doc) + " is " + doc.getWorkflowStatus()
                + " — an Accountant can only add a payment while a document is awaiting their review");
        }
        return me;
    }

    private static String describe(ReceiveDocument doc) {
        return doc.getDocumentNo() != null ? doc.getDocumentNo() : "#" + doc.getId();
    }

    private static Map<String, Object> orderedDetail(String k1, Object v1, String k2, Object v2) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(k1, v1);
        m.put(k2, v2);
        return m;
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    /** History detail of a cashier's change to a submitted entry (rev 110). */
    private static Map<String, Object> changeDetail(String documentNo, String reason, List<String> changes) {
        Map<String, Object> d = new java.util.LinkedHashMap<>();
        d.put("documentNo", documentNo);
        d.put("resubmit", true);
        d.put("changedByCashier", true);
        d.put("note", reason.trim() + " — " + String.join("; ", changes));
        return d;
    }

}
