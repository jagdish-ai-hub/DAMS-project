package com.dams.expense;

import com.dams.attachment.repository.AttachmentRepository;
import com.dams.audit.entity.EventType;
import com.dams.audit.service.AuditService;
import com.dams.branch.entity.Branch;
import com.dams.branch.entity.DocType;
import com.dams.branch.repository.BranchRepository;
import com.dams.branch.service.DocumentNumberService;
import com.dams.cash.service.CashDateLock;
import com.dams.common.exception.DamsException;
import com.dams.config.TenantContext;
import com.dams.customer.repository.CustomerRepository;
import com.dams.expense.dto.CreateExpenseRequest;
import com.dams.expense.dto.ExpenseLineInput;
import com.dams.expense.dto.ExpensePatchRequest;
import com.dams.expense.entity.ExpenseDocument;
import com.dams.expense.entity.ExpenseLine;
import com.dams.expense.entity.ExpenseWorkflowStatus;
import com.dams.expense.entity.PreApprovalStatus;
import com.dams.expense.repository.ExpenseDocumentRepository;
import com.dams.expense.repository.ExpenseLineRepository;
import com.dams.expense.service.ExpenseDocumentService;
import com.dams.expense.service.ExpensePostingGuard;
import com.dams.jobcard.entity.JobCard;
import com.dams.jobcard.repository.JobCardRepository;
import com.dams.masters.entity.ExpenseBusinessStatus;
import com.dams.masters.entity.ExpenseCategory;
import com.dams.masters.entity.ExpenseMode;
import com.dams.masters.entity.ExpenseSubCategory;
import com.dams.masters.repository.BankRepository;
import com.dams.masters.repository.ExpenseBusinessStatusRepository;
import com.dams.masters.repository.ExpenseCategoryRepository;
import com.dams.masters.repository.ExpenseModeRepository;
import com.dams.masters.repository.ExpenseSubCategoryRepository;
import com.dams.receiver.entity.Receiver;
import com.dams.receiver.repository.ReceiverRepository;
import com.dams.user.entity.AppUser;
import com.dams.user.entity.Role;
import com.dams.user.repository.AppUserRepository;
import com.dams.vehicle.repository.VehicleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Expense-document rules for Stage 5: inline receiver dedup, {@code over_limit} recompute,
 * gap-free {@code E} numbering + line-id stamping on submit, no lines once a document is
 * closed, and "Transfer to Claim" allowed only on a claim job card.
 */
@ExtendWith(MockitoExtension.class)
class ExpenseDocumentServiceTest {

    private static final long ORG = 1L;
    private static final long CASHIER_ID = 7L;
    private static final long HOME_BRANCH = 3L;
    private static final long DOC_ID = 600L;

    private static final long CATEGORY_ID = 20L;
    private static final long STATUS_ID = 30L;         // ordinary status
    private static final long CLAIM_STATUS_ID = 31L;   // triggers_claim = true
    private static final long FM_STATUS_ID = 32L;      // requires_fm_approval = true (rev 54)
    private static final long SUBCAT_ID = 40L;         // limit 1000, under CATEGORY_ID
    private static final long MODE_ID = 50L;           // Cash — no flags
    private static final long RECEIVER_ID = 60L;
    private static final long JC_CLAIM = 70L;          // claimTypeId set
    private static final long JC_PLAIN = 71L;          // claimTypeId null
    private static final long CLAIM_TYPE = 80L;

    @Mock private ExpenseDocumentRepository expenseDocumentRepo;
    @Mock private ExpenseLineRepository expenseLineRepo;
    @Mock private ReceiverRepository receiverRepo;
    @Mock private JobCardRepository jobCardRepo;
    @Mock private CustomerRepository customerRepo;
    @Mock private VehicleRepository vehicleRepo;
    @Mock private BranchRepository branchRepo;
    @Mock private ExpenseCategoryRepository expenseCategoryRepo;
    @Mock private ExpenseSubCategoryRepository subCategoryRepo;
    @Mock private ExpenseModeRepository expenseModeRepo;
    @Mock private ExpenseBusinessStatusRepository statusRepo;
    @Mock private BankRepository bankRepo;
    @Mock private AppUserRepository userRepo;
    @Mock private AttachmentRepository attachmentRepo;
    @Mock private DocumentNumberService documentNumberService;
    @Mock private ExpensePostingGuard postingGuard;
    @Mock private CashDateLock cashDateLock;
    @Mock private AuditService auditService;
    @Mock private com.dams.audit.repository.AuditEventRepository auditEventRepo;
    @Mock private com.dams.audit.service.DocumentHistoryService documentHistoryService;
    @Mock private com.dams.common.security.BranchScope branchScope;
    @Mock private com.dams.customer.service.PartyResolver partyResolver;
    @Mock private com.dams.jobcard.service.JobCardService jobCardService;

    private ExpenseDocumentService service;

    @BeforeEach
    void setUp() {
        service = new ExpenseDocumentService(expenseDocumentRepo, expenseLineRepo, receiverRepo, jobCardRepo,
            customerRepo, vehicleRepo, branchRepo, expenseCategoryRepo, subCategoryRepo, expenseModeRepo,
            statusRepo, bankRepo, userRepo, attachmentRepo, documentNumberService,
            postingGuard, cashDateLock, auditService, documentHistoryService, branchScope,
            partyResolver, jobCardService,
            new com.dams.audit.service.CashierEditLock(auditEventRepo));
        TenantContext.setOrgId(ORG);
        lenient().when(branchScope.canSeeBranch(anyLong())).thenReturn(true);
        lenient().when(partyResolver.resolve(any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(new com.dams.customer.service.PartyResolver.Party(null, null, null));

        lenient().when(postingGuard.requireCanPost(eq(ORG), any())).thenReturn(cashier());
        lenient().when(receiverRepo.findByIdAndOrgId(RECEIVER_ID, ORG)).thenReturn(Optional.of(receiver()));
        lenient().when(receiverRepo.findFirstByOrgIdAndNameIgnoreCase(eq(ORG), any()))
            .thenReturn(Optional.of(receiver()));
        lenient().when(expenseCategoryRepo.findByIdAndOrgId(CATEGORY_ID, ORG)).thenReturn(Optional.of(category()));
        lenient().when(statusRepo.findByIdAndOrgId(STATUS_ID, ORG)).thenReturn(Optional.of(status(STATUS_ID, false)));
        lenient().when(statusRepo.findByIdAndOrgId(CLAIM_STATUS_ID, ORG))
            .thenReturn(Optional.of(status(CLAIM_STATUS_ID, true)));
        lenient().when(statusRepo.findByIdAndOrgId(FM_STATUS_ID, ORG)).thenReturn(Optional.of(fmStatus()));
        lenient().when(subCategoryRepo.findByIdAndOrgId(SUBCAT_ID, ORG)).thenReturn(Optional.of(sub()));
        lenient().when(subCategoryRepo.findByOrgIdOrderBySortOrderAscIdAsc(ORG)).thenReturn(List.of(sub()));
        lenient().when(expenseModeRepo.findByIdAndOrgId(MODE_ID, ORG)).thenReturn(Optional.of(mode()));
        lenient().when(expenseModeRepo.findByOrgIdOrderBySortOrderAscIdAsc(ORG)).thenReturn(List.of(mode()));
        lenient().when(bankRepo.findByOrgIdOrderBySortOrderAscIdAsc(ORG)).thenReturn(List.of());
        lenient().when(branchRepo.findByIdAndOrgId(HOME_BRANCH, ORG)).thenReturn(Optional.of(branch()));
        lenient().when(userRepo.findById(CASHIER_ID)).thenReturn(Optional.of(cashier()));
        lenient().when(attachmentRepo.countByOrgIdAndParentTypeAndParentId(any(), any(), any())).thenReturn(0L);
        lenient().when(expenseLineRepo.maxLineNo(anyLong())).thenReturn(0);
        lenient().when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(eq(ORG), anyLong()))
            .thenReturn(List.of());
        lenient().when(expenseLineRepo.save(any(ExpenseLine.class))).thenAnswer(inv -> {
            ExpenseLine l = inv.getArgument(0);
            if (l.getId() == null) ReflectionTestUtils.setField(l, "id", 900L + l.getLineNo());
            return l;
        });
        lenient().when(expenseDocumentRepo.save(any(ExpenseDocument.class))).thenAnswer(inv -> {
            ExpenseDocument d = inv.getArgument(0);
            if (d.getId() == null) ReflectionTestUtils.setField(d, "id", DOC_ID);
            return d;
        });
        lenient().when(jobCardRepo.findByIdAndOrgId(JC_CLAIM, ORG)).thenReturn(Optional.of(jobCard(JC_CLAIM, CLAIM_TYPE)));
        lenient().when(jobCardRepo.findByIdAndOrgId(JC_PLAIN, ORG)).thenReturn(Optional.of(jobCard(JC_PLAIN, null)));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void create_reusesAnExistingReceiver_matchedByName() {
        CreateExpenseRequest req = baseRequest();
        req.setReceiverName("Sharma Auto Spares");
        req.getLines().add(lineInput(new BigDecimal("500")));

        service.create(req);

        verify(receiverRepo, never()).save(any());
        ArgumentCaptor<ExpenseDocument> doc = ArgumentCaptor.forClass(ExpenseDocument.class);
        verify(expenseDocumentRepo, atLeastOnce()).save(doc.capture());
        assertThat(doc.getValue().getReceiverId()).isEqualTo(RECEIVER_ID);
        assertThat(doc.getValue().getBranchId()).isEqualTo(HOME_BRANCH);
    }

    @Test
    void create_aVendorTypedFresh_isMappedToTheExpenseCategory_rev76() {
        CreateExpenseRequest req = baseRequest();
        req.setReceiverName("Brand New Spares");
        when(receiverRepo.findFirstByOrgIdAndNameIgnoreCase(ORG, "Brand New Spares")).thenReturn(Optional.empty());
        when(receiverRepo.save(any(Receiver.class))).thenAnswer(inv -> {
            Receiver r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", RECEIVER_ID);
            return r;
        });

        service.create(req);

        ArgumentCaptor<Receiver> saved = ArgumentCaptor.forClass(Receiver.class);
        verify(receiverRepo).save(saved.capture());
        assertThat(saved.getValue().getCategoryIds()).containsExactly(CATEGORY_ID);
    }

    @Test
    void create_anExistingVendor_keepsItsMapping_evenUnderAnotherCategory() {
        Receiver existing = receiver();
        existing.getCategoryIds().add(999L);
        when(receiverRepo.findFirstByOrgIdAndNameIgnoreCase(ORG, "Sharma Auto Spares")).thenReturn(Optional.of(existing));
        CreateExpenseRequest req = baseRequest();
        req.setReceiverName("Sharma Auto Spares");

        service.create(req);

        assertThat(existing.getCategoryIds()).containsExactly(999L);
    }

    @Test
    void create_updatesExistingReceiverPhone_whenProvided() {
        Receiver existingReceiver = receiver();
        when(receiverRepo.findFirstByOrgIdAndNameIgnoreCase(ORG, "Sharma Auto Spares"))
            .thenReturn(Optional.of(existingReceiver));
        CreateExpenseRequest req = baseRequest();
        req.setReceiverName("Sharma Auto Spares");
        req.setReceiverPhone("9876543210");

        service.create(req);

        assertThat(existingReceiver.getPhone()).isEqualTo("9876543210");
        verify(receiverRepo).save(existingReceiver);
    }

    @Test
    void create_flagsOverLimit_whenALineExceedsItsSubCategoryLimit() {
        CreateExpenseRequest req = baseRequest();
        req.setReceiverId(RECEIVER_ID);
        req.getLines().add(lineInput(new BigDecimal("1400")));   // limit is 1000
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1400"))));

        service.create(req);

        ArgumentCaptor<ExpenseDocument> doc = ArgumentCaptor.forClass(ExpenseDocument.class);
        verify(expenseDocumentRepo, atLeastOnce()).save(doc.capture());
        assertThat(doc.getValue().isOverLimit()).isTrue();
    }

    @Test
    void submit_assignsAGapFreeExpenseNumber_stampsLineIds_andAuditsSubmitted() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        ExpenseLine l1 = persistedLine(1, new BigDecimal("500"));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID)).thenReturn(List.of(l1));
        when(documentNumberService.nextNumber(eq(ORG), any(Branch.class), eq(DocType.E)))
            .thenReturn("OOR-AUG26-E-001");

        service.submit(DOC_ID);

        assertThat(draft.getDocumentNo()).isEqualTo("OOR-AUG26-E-001");
        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.SUBMITTED);
        assertThat(l1.getLineId()).isEqualTo("OOR-AUG26-E-001-L1");
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(), eq(EventType.SUBMITTED),
            eq(CASHIER_ID), any());
    }

    @Test
    void addLine_aZeroAmount_isAllowed_whenTheJobCardIsAClaim_rev83() {
        ExpenseDocument doc = draftDoc();
        doc.setJobCardId(JC_CLAIM);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));

        service.addLine(DOC_ID, lineInput(BigDecimal.ZERO));

        verify(expenseLineRepo).save(any(ExpenseLine.class));
    }

    @Test
    void addLine_aZeroAmount_isAllowed_whenTheExpenseIsOnTransferToClaim_rev83() {
        ExpenseDocument doc = draftDoc();
        doc.setBusinessStatusId(CLAIM_STATUS_ID);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));

        service.addLine(DOC_ID, lineInput(BigDecimal.ZERO));

        verify(expenseLineRepo).save(any(ExpenseLine.class));
    }

    @Test
    void addLine_aZeroAmount_isRejected_onANonClaimExpense_rev83() {
        ExpenseDocument doc = draftDoc();
        doc.setJobCardId(JC_PLAIN);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));

        assertThatThrownBy(() -> service.addLine(DOC_ID, lineInput(BigDecimal.ZERO)))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("amount must be greater than 0");
        verify(expenseLineRepo, never()).save(any());
    }

    @Test
    void patch_cannotMoveAnExpenseOffTheClaim_whileItHoldsAZeroLine_rev83() {
        ExpenseDocument doc = draftDoc();
        doc.setBusinessStatusId(CLAIM_STATUS_ID);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, BigDecimal.ZERO)));
        ExpensePatchRequest req = new ExpensePatchRequest();
        req.setBusinessStatusId(STATUS_ID);

        assertThatThrownBy(() -> service.patch(DOC_ID, req))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("₹0 line");
    }

    @Test
    void addLine_onAClosedDocument_reopensToSubmitted_rev92() {
        ExpenseDocument closed = submittedDoc(JC_PLAIN);
        closed.setWorkflowStatus(ExpenseWorkflowStatus.CLOSED);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(closed));

        service.addLine(DOC_ID, lineInput(new BigDecimal("100")));

        assertThat(closed.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.SUBMITTED);
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(), eq(EventType.LINE_ADDED),
            eq(CASHIER_ID), any());
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(), eq(EventType.SUBMITTED),
            eq(CASHIER_ID), any());
    }

    @Test
    void addLine_isRejected_onARejectedDocument() {
        ExpenseDocument rejected = draftDoc();
        rejected.setWorkflowStatus(ExpenseWorkflowStatus.REJECTED);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(rejected));

        assertThatThrownBy(() -> service.addLine(DOC_ID, lineInput(new BigDecimal("100"))))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("was rejected");
        verify(expenseLineRepo, never()).save(any());
    }

    @Test
    void addLine_isRejected_onAClaimThatWasClosed() {
        ExpenseDocument closed = submittedDoc(JC_PLAIN);
        closed.setWorkflowStatus(ExpenseWorkflowStatus.CLOSED);
        closed.setClaimClosedAt(java.time.Instant.now());
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(closed));

        assertThatThrownBy(() -> service.addLine(DOC_ID, lineInput(new BigDecimal("100"))))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("closed claim");
        verify(expenseLineRepo, never()).save(any());
    }

    @Test
    void addLine_onAVerifiedDocument_reopensToSubmitted_withAnAuditEvent() {
        ExpenseDocument doc = submittedDoc(JC_PLAIN);
        doc.setWorkflowStatus(ExpenseWorkflowStatus.VERIFIED);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));

        service.addLine(DOC_ID, lineInput(new BigDecimal("100")));

        assertThat(doc.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.SUBMITTED);
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(), eq(EventType.SUBMITTED),
            eq(CASHIER_ID), any());
    }

    @Test
    void addLine_onAnApprovedDocument_reopensToSubmitted() {
        ExpenseDocument doc = submittedDoc(JC_PLAIN);
        doc.setWorkflowStatus(ExpenseWorkflowStatus.APPROVED);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));

        service.addLine(DOC_ID, lineInput(new BigDecimal("100")));

        assertThat(doc.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.SUBMITTED);
    }

    @Test
    void addLine_onADraftDocument_isNotReopened_sinceItWasNeverSubmitted() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));

        service.addLine(DOC_ID, lineInput(new BigDecimal("100")));

        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.DRAFT);
    }

    @Test
    void submit_refusesCashLineInLockedDay_withoutConsumingNumber() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("500"))));
        ExpenseMode cashMode = mode();
        cashMode.setCash(true);
        lenient().when(expenseModeRepo.findByOrgIdOrderBySortOrderAscIdAsc(ORG))
            .thenReturn(List.of(cashMode));
        org.mockito.Mockito.doThrow(DamsException.conflict("A cash expense line dated 2026-08-30 cannot be recorded"))
            .when(cashDateLock).requireCashLineDateOpen(eq(ORG), eq(HOME_BRANCH),
                eq(java.time.LocalDate.of(2026, 8, 30)), eq(true), eq("expense"));

        assertThatThrownBy(() -> service.submit(DOC_ID))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("cash expense line");
        verify(cashDateLock).requireCashLineDateOpen(eq(ORG), eq(HOME_BRANCH),
            eq(java.time.LocalDate.of(2026, 8, 30)), eq(true), eq("expense"));
        verify(documentNumberService, never()).nextNumber(any(), any(), any());
        assertThat(draft.getDocumentNo()).isNull();
        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.DRAFT);
    }

    @Test
    void lineNumbers_neverReused_afterDelete() {
        ExpenseDocument doc = submittedDoc(JC_PLAIN);
        doc.setWorkflowStatus(ExpenseWorkflowStatus.QUERIED);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));

        service.addLine(DOC_ID, lineInput(new BigDecimal("100")));
        service.addLine(DOC_ID, lineInput(new BigDecimal("200")));

        ExpenseLine first = persistedLine(1, new BigDecimal("100"));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdAndLineNo(ORG, DOC_ID, 1))
            .thenReturn(Optional.of(first));
        service.deleteLine(DOC_ID, 1);

        service.addLine(DOC_ID, lineInput(new BigDecimal("300")));

        ArgumentCaptor<ExpenseLine> lines = ArgumentCaptor.forClass(ExpenseLine.class);
        verify(expenseLineRepo, org.mockito.Mockito.times(3)).save(lines.capture());
        assertThat(lines.getAllValues()).extracting(ExpenseLine::getLineNo).containsExactly(1, 2, 3);
        assertThat(doc.getLineNoSeq()).isEqualTo(3);
    }

    @Test
    void transferToClaim_isAllowed_whenTheJobCardIsNotAClaimJobCard() {
        ExpenseDocument doc = submittedDoc(JC_PLAIN);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));
        when(statusRepo.findByOrgIdAndTriggersClaimTrue(ORG))
            .thenReturn(List.of(status(CLAIM_STATUS_ID, true)));

        service.transferToClaim(DOC_ID);

        assertThat(doc.getBusinessStatusId()).isEqualTo(CLAIM_STATUS_ID);
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(),
            eq(EventType.TRANSFERRED_TO_CLAIM), eq(CASHIER_ID), any());
    }

    @Test
    void transferToClaim_isAllowed_whenTheExpenseHasNoJobCard() {
        ExpenseDocument doc = submittedDoc(JC_PLAIN);
        doc.setJobCardId(null);   // e.g. a promotional activity — branch overhead the OEM reimburses
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));
        when(statusRepo.findByOrgIdAndTriggersClaimTrue(ORG))
            .thenReturn(List.of(status(CLAIM_STATUS_ID, true)));

        service.transferToClaim(DOC_ID);

        assertThat(doc.getBusinessStatusId()).isEqualTo(CLAIM_STATUS_ID);
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(),
            eq(EventType.TRANSFERRED_TO_CLAIM), eq(CASHIER_ID), any());
    }

    @Test
    void transferToClaim_setsTheClaimStatus_andAudits_whenEligible() {
        ExpenseDocument doc = submittedDoc(JC_CLAIM);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));
        when(statusRepo.findByOrgIdAndTriggersClaimTrue(ORG))
            .thenReturn(List.of(status(CLAIM_STATUS_ID, true)));

        service.transferToClaim(DOC_ID);

        assertThat(doc.getBusinessStatusId()).isEqualTo(CLAIM_STATUS_ID);
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(),
            eq(EventType.TRANSFERRED_TO_CLAIM), eq(CASHIER_ID), any());
    }

    // --- rev 58: a reviewer changes an expense's business status ---

    private static final long REVIEWER_ID = 777L;

    private static AppUser reviewer() {
        AppUser u = new AppUser();
        ReflectionTestUtils.setField(u, "id", REVIEWER_ID);
        u.setName("Asha Accountant");
        u.setRole(Role.ACCOUNTANT);
        return u;
    }

    private ExpenseDocument verifiedDoc() {
        ExpenseDocument doc = submittedDoc(JC_PLAIN);
        doc.setWorkflowStatus(ExpenseWorkflowStatus.VERIFIED);
        doc.setLastModifiedBy(CASHIER_ID);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(doc));
        return doc;
    }

    @Test
    void changeBusinessStatus_movesTheStatus_andAudits_leavingWorkflowAndMakerUntouched() {
        ExpenseDocument doc = verifiedDoc();
        when(statusRepo.findByIdAndOrgId(FM_STATUS_ID, ORG)).thenReturn(Optional.of(fmStatus()));

        service.changeBusinessStatus(DOC_ID, FM_STATUS_ID, reviewer());

        assertThat(doc.getBusinessStatusId()).isEqualTo(FM_STATUS_ID);
        assertThat(doc.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.VERIFIED);
        assertThat(doc.getLastModifiedBy()).isEqualTo(CASHIER_ID);   // reviewer must not become the "maker"
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(),
            eq(EventType.STATUS_CHANGED), eq(REVIEWER_ID), any());
    }

    @Test
    void changeBusinessStatus_toTheClaimStatus_isAuditedAsTransferredToClaim() {
        verifiedDoc();

        service.changeBusinessStatus(DOC_ID, CLAIM_STATUS_ID, reviewer());

        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(),
            eq(EventType.TRANSFERRED_TO_CLAIM), eq(REVIEWER_ID), any());
    }

    @Test
    void changeBusinessStatus_isRefused_onceClosedOrStillADraft() {
        for (ExpenseWorkflowStatus wf : List.of(ExpenseWorkflowStatus.CLOSED, ExpenseWorkflowStatus.REJECTED,
            ExpenseWorkflowStatus.DRAFT, ExpenseWorkflowStatus.QUERIED)) {
            ExpenseDocument doc = verifiedDoc();
            doc.setWorkflowStatus(wf);

            assertThatThrownBy(() -> service.changeBusinessStatus(DOC_ID, CLAIM_STATUS_ID, reviewer()))
                .isInstanceOf(DamsException.class)
                .hasMessageContaining("cannot be changed");
        }
        verify(auditService, never()).recordUserEvent(any(), any(), any(), eq(EventType.STATUS_CHANGED), any(), any());
        verify(auditService, never()).recordUserEvent(any(), any(), any(), eq(EventType.TRANSFERRED_TO_CLAIM), any(), any());
    }

    @Test
    void changeBusinessStatus_isRefused_forABranchTheCallerCannotSee() {
        ExpenseDocument doc = verifiedDoc();
        when(branchScope.canSeeBranch(doc.getBranchId())).thenReturn(false);

        assertThatThrownBy(() -> service.changeBusinessStatus(DOC_ID, CLAIM_STATUS_ID, reviewer()))
            .isInstanceOf(DamsException.class);
        assertThat(doc.getBusinessStatusId()).isEqualTo(STATUS_ID);
    }

    @Test
    void changeBusinessStatus_toTheSameStatus_changesNothingAndWritesNoAudit() {
        verifiedDoc();

        service.changeBusinessStatus(DOC_ID, STATUS_ID, reviewer());

        verify(auditService, never()).recordUserEvent(any(), any(), any(), eq(EventType.STATUS_CHANGED), any(), any());
    }

    // --- rev 53: FM pre-approval of over-limit expenses (sub-category limit is 1000) ---

    @Test
    void submit_overLimitWithoutPreApproval_isRefused_withoutConsumingANumber() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1400"))));

        assertThatThrownBy(() -> service.submit(DOC_ID))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("send it to the Finance Manager");
        verify(documentNumberService, never()).nextNumber(any(), any(), any());
        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.DRAFT);
    }

    @Test
    void createAndSubmit_overLimit_isRefused_sinceOverLimitIsKnownBeforeTheSubmit() {
        CreateExpenseRequest req = baseRequest();
        req.setReceiverId(RECEIVER_ID);
        req.getLines().add(lineInput(new BigDecimal("1400")));
        req.setSubmit(true);
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1400"))));

        assertThatThrownBy(() -> service.create(req))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("send it to the Finance Manager");
        verify(documentNumberService, never()).nextNumber(any(), any(), any());
    }

    @Test
    void requestApproval_onAnOverLimitDraft_goesPending_andIsAudited() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1400"))));

        service.requestApproval(DOC_ID, "Needed for the job");

        assertThat(draft.getPreApprovalStatus()).isEqualTo(PreApprovalStatus.PENDING);
        assertThat(draft.getApprovalRequestedAt()).isNotNull();
        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.DRAFT);
        assertThat(draft.getDocumentNo()).isNull();
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(DOC_ID), any(), eq(EventType.APPROVAL_REQUESTED),
            eq(CASHIER_ID), any());
    }

    @Test
    void requestApproval_storesTheCashiersReason_rev76() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1400"))));

        service.requestApproval(DOC_ID, "  Tow truck for a stranded customer  ");

        assertThat(draft.getApprovalReason()).isEqualTo("Tow truck for a stranded customer");
        assertThat(draft.getApprovalComment()).isNull();
    }

    @Test
    void requestApproval_withoutAReason_isRefused_rev76() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> service.requestApproval(DOC_ID, "   "))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("why this expense is needed");
        assertThatThrownBy(() -> service.requestApproval(DOC_ID, null))
            .isInstanceOf(DamsException.class);
        assertThat(draft.getPreApprovalStatus()).isNull();
        assertThat(draft.getApprovalReason()).isNull();
    }

    @Test
    void requestApproval_withinEveryLimit_isRefused() {
        ExpenseDocument draft = draftDoc();
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("500"))));

        assertThatThrownBy(() -> service.requestApproval(DOC_ID, "Needed for the job"))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("just Submit it");
        assertThat(draft.getPreApprovalStatus()).isNull();
    }

    @Test
    void aPendingRequest_locksTheDraft_forEditsAndSubmit() {
        ExpenseDocument draft = draftDoc();
        draft.setPreApprovalStatus(PreApprovalStatus.PENDING);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> service.addLine(DOC_ID, lineInput(new BigDecimal("100"))))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("waiting for the Finance Manager");
        assertThatThrownBy(() -> service.submit(DOC_ID))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("waiting for the Finance Manager");
        verify(expenseLineRepo, never()).save(any());
    }

    @Test
    void submit_afterPreApproval_withinTheApprovedAmount_goesThrough() {
        ExpenseDocument draft = draftDoc();
        draft.setPreApprovalStatus(PreApprovalStatus.APPROVED);
        draft.setPreApprovedAmount(new BigDecimal("1400"));
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1300"))));   // lower than approved
        when(documentNumberService.nextNumber(eq(ORG), any(Branch.class), eq(DocType.E)))
            .thenReturn("OOR-SEP26-E-010");

        service.submit(DOC_ID);

        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.SUBMITTED);
        assertThat(draft.getDocumentNo()).isEqualTo("OOR-SEP26-E-010");
        assertThat(draft.getPreApprovalStatus()).isEqualTo(PreApprovalStatus.APPROVED);
    }

    @Test
    void submit_afterPreApproval_withTheTotalRaised_needsApprovalAgain() {
        ExpenseDocument draft = draftDoc();
        draft.setPreApprovalStatus(PreApprovalStatus.APPROVED);
        draft.setPreApprovedAmount(new BigDecimal("1400"));
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("1600"))));

        assertThatThrownBy(() -> service.submit(DOC_ID))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("send it for review again");
        verify(documentNumberService, never()).nextNumber(any(), any(), any());

        // ...and sending it again resets it to a fresh request.
        service.requestApproval(DOC_ID, "Needed for the job");
        assertThat(draft.getPreApprovalStatus()).isEqualTo(PreApprovalStatus.PENDING);
        assertThat(draft.getPreApprovedAmount()).isNull();
    }

    // --- rev 54: a status flagged requires_fm_approval takes the same path, within every limit ---

    @Test
    void submit_inAStatusThatNeedsFmApproval_isRefused_evenWithinEveryLimit() {
        ExpenseDocument draft = draftDoc();
        draft.setBusinessStatusId(FM_STATUS_ID);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("500"))));   // under the 1000 limit

        assertThatThrownBy(() -> service.submit(DOC_ID))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("status that needs Finance Manager approval");
        verify(documentNumberService, never()).nextNumber(any(), any(), any());
        assertThat(draft.isOverLimit()).isFalse();
    }

    @Test
    void requestApproval_inAStatusThatNeedsFmApproval_goesPending_evenWithinEveryLimit() {
        ExpenseDocument draft = draftDoc();
        draft.setBusinessStatusId(FM_STATUS_ID);
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("500"))));

        service.requestApproval(DOC_ID, "Needed for the job");

        assertThat(draft.getPreApprovalStatus()).isEqualTo(PreApprovalStatus.PENDING);
    }

    @Test
    void submit_inAStatusThatNeedsFmApproval_goesThrough_onceApproved() {
        ExpenseDocument draft = draftDoc();
        draft.setBusinessStatusId(FM_STATUS_ID);
        draft.setPreApprovalStatus(PreApprovalStatus.APPROVED);
        draft.setPreApprovedAmount(new BigDecimal("500"));
        when(expenseDocumentRepo.findByIdAndOrgId(DOC_ID, ORG)).thenReturn(Optional.of(draft));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdOrderByLineNoAsc(ORG, DOC_ID))
            .thenReturn(List.of(persistedLine(1, new BigDecimal("500"))));
        when(documentNumberService.nextNumber(eq(ORG), any(Branch.class), eq(DocType.E)))
            .thenReturn("OOR-SEP26-E-011");

        service.submit(DOC_ID);

        assertThat(draft.getWorkflowStatus()).isEqualTo(ExpenseWorkflowStatus.SUBMITTED);
    }

    // --- fixtures ---

    private static CreateExpenseRequest baseRequest() {
        CreateExpenseRequest r = new CreateExpenseRequest();
        r.setExpenseCategoryId(CATEGORY_ID);
        r.setBusinessStatusId(STATUS_ID);
        return r;
    }

    private static ExpenseLineInput lineInput(BigDecimal amount) {
        ExpenseLineInput in = new ExpenseLineInput();
        in.setTransactionDate(LocalDate.of(2026, 8, 30));
        in.setSubCategoryId(SUBCAT_ID);
        in.setExpenseModeId(MODE_ID);
        in.setAmount(amount);
        return in;
    }

    private static ExpenseDocument draftDoc() {
        ExpenseDocument d = new ExpenseDocument();
        ReflectionTestUtils.setField(d, "id", DOC_ID);
        d.setOrgId(ORG);
        d.setBranchId(HOME_BRANCH);
        d.setReceiverId(RECEIVER_ID);
        d.setExpenseCategoryId(CATEGORY_ID);
        d.setBusinessStatusId(STATUS_ID);
        d.setWorkflowStatus(ExpenseWorkflowStatus.DRAFT);
        d.setCreatedBy(CASHIER_ID);
        return d;
    }

    private static ExpenseDocument submittedDoc(long jobCardId) {
        ExpenseDocument d = draftDoc();
        d.setJobCardId(jobCardId);
        d.setDocumentNo("OOR-JUL26-E-002");
        d.setWorkflowStatus(ExpenseWorkflowStatus.SUBMITTED);
        return d;
    }

    private static ExpenseLine persistedLine(int no, BigDecimal amount) {
        ExpenseLine l = new ExpenseLine();
        ReflectionTestUtils.setField(l, "id", 900L + no);
        l.setOrgId(ORG);
        l.setExpenseDocumentId(DOC_ID);
        l.setLineNo(no);
        l.setAmount(amount);
        l.setSubCategoryId(SUBCAT_ID);
        l.setExpenseModeId(MODE_ID);
        l.setTransactionDate(LocalDate.of(2026, 8, 30));
        return l;
    }

    private static AppUser cashier() {
        AppUser u = new AppUser();
        ReflectionTestUtils.setField(u, "id", CASHIER_ID);
        u.setName("Bikram Nayak");
        u.setRole(Role.CASHIER);
        u.setHomeBranchId(HOME_BRANCH);
        return u;
    }

    private static Receiver receiver() {
        Receiver r = new Receiver();
        ReflectionTestUtils.setField(r, "id", RECEIVER_ID);
        r.setOrgId(ORG);
        r.setName("Sharma Auto Spares");
        return r;
    }

    private static ExpenseCategory category() {
        ExpenseCategory c = new ExpenseCategory();
        ReflectionTestUtils.setField(c, "id", CATEGORY_ID);
        c.setOrgId(ORG);
        c.setName("Service");
        c.setActive(true);
        return c;
    }

    private static ExpenseBusinessStatus fmStatus() {
        ExpenseBusinessStatus s = new ExpenseBusinessStatus();
        ReflectionTestUtils.setField(s, "id", FM_STATUS_ID);
        s.setOrgId(ORG);
        s.setName("Requires Finance Approval");
        s.setActive(true);
        s.setRequiresFmApproval(true);
        return s;
    }

    private static ExpenseBusinessStatus status(long id, boolean triggersClaim) {
        ExpenseBusinessStatus s = new ExpenseBusinessStatus();
        ReflectionTestUtils.setField(s, "id", id);
        s.setOrgId(ORG);
        s.setName(triggersClaim ? "Transfer to Claim" : "Awaiting Receipt");
        s.setActive(true);
        s.setTriggersClaim(triggersClaim);
        return s;
    }

    private static ExpenseSubCategory sub() {
        ExpenseSubCategory s = new ExpenseSubCategory();
        ReflectionTestUtils.setField(s, "id", SUBCAT_ID);
        s.setOrgId(ORG);
        s.setName("Spare Transport");
        s.setActive(true);
        s.setExpenseCategoryId(CATEGORY_ID);
        s.setLimitAmount(new BigDecimal("1000"));
        return s;
    }

    private static ExpenseMode mode() {
        ExpenseMode m = new ExpenseMode();
        ReflectionTestUtils.setField(m, "id", MODE_ID);
        m.setOrgId(ORG);
        m.setName("Cash");
        m.setActive(true);
        return m;
    }

    private static Branch branch() {
        Branch b = new Branch();
        ReflectionTestUtils.setField(b, "id", HOME_BRANCH);
        b.setOrgId(ORG);
        b.setCode("OOR");
        b.setName("Rayagada");
        b.setActive(true);
        return b;
    }

    private static JobCard jobCard(long id, Long claimTypeId) {
        JobCard jc = new JobCard();
        ReflectionTestUtils.setField(jc, "id", id);
        jc.setOrgId(ORG);
        jc.setBranchId(HOME_BRANCH);
        jc.setCustomerId(42L);
        jc.setCategoryId(1L);
        jc.setClaimTypeId(claimTypeId);
        jc.setBusinessStatusId(1L);
        return jc;
    }
}
