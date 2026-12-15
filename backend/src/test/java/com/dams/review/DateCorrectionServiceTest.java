package com.dams.review;

import com.dams.audit.entity.EventType;
import com.dams.audit.service.AuditService;
import com.dams.cash.entity.CashDirection;
import com.dams.cash.entity.CashDocument;
import com.dams.cash.entity.CashWorkflowStatus;
import com.dams.cash.repository.CashDocumentRepository;
import com.dams.cash.service.CashDateLock;
import com.dams.cash.service.CashDocumentService;
import com.dams.common.exception.DamsException;
import com.dams.common.time.OrgTime;
import com.dams.config.TenantContext;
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
import com.dams.receive.entity.ReceiveDocument;
import com.dams.receive.entity.SettlementLine;
import com.dams.receive.entity.WorkflowStatus;
import com.dams.receive.repository.ReceiveDocumentRepository;
import com.dams.receive.repository.SettlementLineRepository;
import com.dams.receive.service.ReceiveDocumentService;
import com.dams.review.service.DateCorrectionService;
import com.dams.review.service.ReviewGuard;
import com.dams.user.entity.AppUser;
import com.dams.user.entity.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** rev 103 "Correct date": who, which states, which dates, and what the audit row keeps. */
@ExtendWith(MockitoExtension.class)
class DateCorrectionServiceTest {

    private static final long ORG = 1L;
    private static final long ACTOR_ID = 50L;
    private static final long BRANCH = 3L;
    private static final long R_ID = 500L;
    private static final long E_ID = 600L;
    private static final long C_ID = 700L;
    private static final LocalDate WRONG = LocalDate.of(2026, 12, 16);
    private static final LocalDate RIGHT = LocalDate.of(2026, 11, 16);

    @Mock private ReviewGuard guard;
    @Mock private AuditService auditService;
    @Mock private CashDateLock cashDateLock;
    @Mock private ReceiveDocumentRepository receiveDocumentRepo;
    @Mock private SettlementLineRepository settlementLineRepo;
    @Mock private SettlementModeRepository settlementModeRepo;
    @Mock private ExpenseDocumentRepository expenseDocumentRepo;
    @Mock private ExpenseLineRepository expenseLineRepo;
    @Mock private ExpenseModeRepository expenseModeRepo;
    @Mock private CashDocumentRepository cashDocumentRepo;
    @Mock private ReceiveDocumentService receiveDocumentService;
    @Mock private ExpenseDocumentService expenseDocumentService;
    @Mock private CashDocumentService cashDocumentService;

    private DateCorrectionService service;

    @BeforeEach
    void setUp() {
        service = new DateCorrectionService(guard, auditService, cashDateLock, receiveDocumentRepo, settlementLineRepo,
            settlementModeRepo, expenseDocumentRepo, expenseLineRepo, expenseModeRepo, cashDocumentRepo,
            receiveDocumentService, expenseDocumentService, cashDocumentService);
        TenantContext.setOrgId(ORG);
        lenient().when(guard.requireAccountantOrFinanceManager()).thenReturn(actor());
        lenient().when(cashDateLock.branchCode(ORG, BRANCH)).thenReturn("OOJ");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    // ------------------------------------------------------------- receipts

    @Test
    void receiptLine_dateMoved_andAuditKeepsOldDateNewDateAndReason() {
        ReceiveDocument doc = receiveDoc(WorkflowStatus.APPROVED);
        SettlementLine line = settlementLine(WRONG, true);
        stubReceipt(doc, line);
        when(cashDateLock.lockedThrough(ORG, BRANCH)).thenReturn(LocalDate.of(2026, 11, 10));

        service.correctReceiptLineDate(R_ID, 1, RIGHT, "Cashier typed Dec for Nov");

        assertThat(line.getTransactionDate()).isEqualTo(RIGHT);
        verify(settlementLineRepo).save(line);
        verify(receiveDocumentService).refreshSettlement(R_ID);
        ArgumentCaptor<Map<String, Object>> detail = captor();
        verify(auditService).recordUserEvent(eq("ReceiveDocument"), eq(R_ID), eq(BRANCH),
            eq(EventType.DATE_CORRECTED), eq(ACTOR_ID), detail.capture());
        assertThat(detail.getValue())
            .containsEntry("dateBefore", "2026-12-16")
            .containsEntry("dateAfter", "2026-11-16")
            .containsEntry("reason", "Cashier typed Dec for Nov")
            .containsEntry("lineNo", 1);
        assertThat((String) detail.getValue().get("summary")).contains("2026-12-16 → 2026-11-16");
    }

    @Test
    void receiptLine_allowedInEveryReviewedState() {
        for (WorkflowStatus s : new WorkflowStatus[]{WorkflowStatus.SUBMITTED, WorkflowStatus.VERIFIED,
            WorkflowStatus.FM_QUERIED, WorkflowStatus.APPROVED}) {
            ReceiveDocument doc = receiveDoc(s);
            SettlementLine line = settlementLine(WRONG, false);
            stubReceipt(doc, line);
            service.correctReceiptLineDate(R_ID, 1, RIGHT, "typo");
            assertThat(line.getTransactionDate()).as(s.name()).isEqualTo(RIGHT);
        }
    }

    @Test
    void receiptLine_refused_whileCashierStillOwnsIt_orRejected() {
        for (WorkflowStatus s : new WorkflowStatus[]{WorkflowStatus.DRAFT, WorkflowStatus.QUERIED, WorkflowStatus.REJECTED}) {
            when(receiveDocumentRepo.findByIdAndOrgId(R_ID, ORG)).thenReturn(Optional.of(receiveDoc(s)));
            assertThatThrownBy(() -> service.correctReceiptLineDate(R_ID, 1, RIGHT, "typo"))
                .isInstanceOf(DamsException.class).hasMessageContaining(s.name());
        }
        verify(settlementLineRepo, never()).save(any());
        verify(auditService, never()).recordUserEvent(any(), any(), any(), any(), any(), any());
    }

    @Test
    void receiptLine_refused_futureDate() {
        stubReceipt(receiveDoc(WorkflowStatus.APPROVED), settlementLine(WRONG, false));
        LocalDate tomorrow = OrgTime.today().plusDays(30);   // well past the line's own date, so only the future rule can fire
        assertThatThrownBy(() -> service.correctReceiptLineDate(R_ID, 1, tomorrow, "typo"))
            .isInstanceOf(DamsException.class).hasMessageContaining("future");
        verify(settlementLineRepo, never()).save(any());
    }

    @Test
    void receiptLine_refused_sameDate() {
        stubReceipt(receiveDoc(WorkflowStatus.APPROVED), settlementLine(WRONG, false));
        assertThatThrownBy(() -> service.correctReceiptLineDate(R_ID, 1, WRONG, "typo"))
            .isInstanceOf(DamsException.class).hasMessageContaining("same");
    }

    @Test
    void cashLine_refused_whenNewDateIsInAClosedDay() {
        stubReceipt(receiveDoc(WorkflowStatus.APPROVED), settlementLine(WRONG, true));
        when(cashDateLock.lockedThrough(ORG, BRANCH)).thenReturn(LocalDate.of(2026, 11, 18));
        assertThatThrownBy(() -> service.correctReceiptLineDate(R_ID, 1, RIGHT, "typo"))
            .isInstanceOf(DamsException.class)
            .hasMessageContaining("closed through 2026-11-18")
            .hasMessageContaining("OOJ");
        verify(settlementLineRepo, never()).save(any());
        verify(auditService, never()).recordUserEvent(any(), any(), any(), any(), any(), any());
    }

    @Test
    void cashLine_refused_whenOldDateIsInAClosedDay() {
        SettlementLine line = settlementLine(LocalDate.of(2026, 11, 5), true);
        stubReceipt(receiveDoc(WorkflowStatus.APPROVED), line);
        when(cashDateLock.lockedThrough(ORG, BRANCH)).thenReturn(LocalDate.of(2026, 11, 8));
        // new date is open (after the lock) but the old one sits inside a closed day
        assertThatThrownBy(() -> service.correctReceiptLineDate(R_ID, 1, LocalDate.of(2026, 11, 20), "typo"))
            .isInstanceOf(DamsException.class).hasMessageContaining("closed cash days");
        assertThat(line.getTransactionDate()).isEqualTo(LocalDate.of(2026, 11, 5));
    }

    @Test
    void nonCashLine_ignoresTheClosedDayLock() {
        SettlementLine line = settlementLine(WRONG, false);
        stubReceipt(receiveDoc(WorkflowStatus.APPROVED), line);

        service.correctReceiptLineDate(R_ID, 1, RIGHT, "UPI dated wrong");

        assertThat(line.getTransactionDate()).isEqualTo(RIGHT);
        verify(cashDateLock, never()).lockedThrough(any(), any());
    }

    @Test
    void makerCheckerFailure_isPropagated_andNothingChanges() {
        stubReceipt(receiveDoc(WorkflowStatus.APPROVED), settlementLine(WRONG, false));
        doThrow(DamsException.conflict("you created or last modified it"))
            .when(guard).requireCanReview(any(), eq(BRANCH), any(), any(), any());
        assertThatThrownBy(() -> service.correctReceiptLineDate(R_ID, 1, RIGHT, "typo"))
            .isInstanceOf(DamsException.class);
        verify(settlementLineRepo, never()).save(any());
    }

    // ------------------------------------------------------------- expenses

    @Test
    void expenseLine_dateMoved_andAudited_evenWhenClosed() {
        ExpenseDocument doc = expenseDoc(ExpenseWorkflowStatus.CLOSED);
        ExpenseLine line = expenseLine(WRONG);
        when(expenseDocumentRepo.findByIdAndOrgId(E_ID, ORG)).thenReturn(Optional.of(doc));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdAndLineNo(ORG, E_ID, 1)).thenReturn(Optional.of(line));
        ExpenseMode mode = new ExpenseMode();
        mode.setCash(false);
        when(expenseModeRepo.findByIdAndOrgId(1L, ORG)).thenReturn(Optional.of(mode));

        service.correctExpenseLineDate(E_ID, 1, RIGHT, "typo");

        assertThat(line.getTransactionDate()).isEqualTo(RIGHT);
        verify(expenseLineRepo).save(line);
        verify(auditService).recordUserEvent(eq("ExpenseDocument"), eq(E_ID), eq(BRANCH),
            eq(EventType.DATE_CORRECTED), eq(ACTOR_ID), any());
    }

    @Test
    void expenseCashLine_refused_intoClosedDay() {
        ExpenseDocument doc = expenseDoc(ExpenseWorkflowStatus.APPROVED);
        when(expenseDocumentRepo.findByIdAndOrgId(E_ID, ORG)).thenReturn(Optional.of(doc));
        when(expenseLineRepo.findByOrgIdAndExpenseDocumentIdAndLineNo(ORG, E_ID, 1)).thenReturn(Optional.of(expenseLine(WRONG)));
        ExpenseMode mode = new ExpenseMode();
        mode.setCash(true);
        when(expenseModeRepo.findByIdAndOrgId(1L, ORG)).thenReturn(Optional.of(mode));
        when(cashDateLock.lockedThrough(ORG, BRANCH)).thenReturn(LocalDate.of(2026, 11, 30));

        assertThatThrownBy(() -> service.correctExpenseLineDate(E_ID, 1, RIGHT, "typo"))
            .isInstanceOf(DamsException.class).hasMessageContaining("closed through");
        verify(expenseLineRepo, never()).save(any());
    }

    // ------------------------------------------------------------- cash movements

    @Test
    void cashMovement_dateMoved_andAudited() {
        CashDocument doc = cashDoc(CashWorkflowStatus.APPROVED);
        when(cashDocumentRepo.findByIdAndOrgId(C_ID, ORG)).thenReturn(Optional.of(doc));
        when(cashDateLock.lockedThrough(ORG, BRANCH)).thenReturn(null);

        service.correctCashDate(C_ID, RIGHT, "typo");

        assertThat(doc.getTransactionDate()).isEqualTo(RIGHT);
        ArgumentCaptor<Map<String, Object>> detail = captor();
        verify(auditService).recordUserEvent(eq("CashDocument"), eq(C_ID), eq(BRANCH),
            eq(EventType.DATE_CORRECTED), eq(ACTOR_ID), detail.capture());
        assertThat(detail.getValue()).containsEntry("dateBefore", "2026-12-16").doesNotContainKey("lineNo");
    }

    @Test
    void cashMovement_refused_intoClosedDay_andWhenStillADraft() {
        CashDocument doc = cashDoc(CashWorkflowStatus.APPROVED);
        when(cashDocumentRepo.findByIdAndOrgId(C_ID, ORG)).thenReturn(Optional.of(doc));
        when(cashDateLock.lockedThrough(ORG, BRANCH)).thenReturn(LocalDate.of(2026, 11, 30));
        assertThatThrownBy(() -> service.correctCashDate(C_ID, RIGHT, "typo"))
            .isInstanceOf(DamsException.class).hasMessageContaining("closed through");

        when(cashDocumentRepo.findByIdAndOrgId(C_ID, ORG)).thenReturn(Optional.of(cashDoc(CashWorkflowStatus.DRAFT)));
        assertThatThrownBy(() -> service.correctCashDate(C_ID, RIGHT, "typo"))
            .isInstanceOf(DamsException.class).hasMessageContaining("DRAFT");
        verify(cashDocumentRepo, never()).save(any());
    }

    // ------------------------------------------------------------- helpers

    private void stubReceipt(ReceiveDocument doc, SettlementLine line) {
        lenient().when(receiveDocumentRepo.findByIdAndOrgId(R_ID, ORG)).thenReturn(Optional.of(doc));
        lenient().when(settlementLineRepo.findByOrgIdAndReceiveDocumentIdAndLineNo(ORG, R_ID, 1)).thenReturn(Optional.of(line));
        SettlementMode mode = new SettlementMode();
        mode.setCash(line.getSettlementModeId() != null && line.getSettlementModeId() == 1L);
        lenient().when(settlementModeRepo.findByIdAndOrgId(line.getSettlementModeId(), ORG)).thenReturn(Optional.of(mode));
    }

    private static AppUser actor() {
        AppUser u = new AppUser();
        ReflectionTestUtils.setField(u, "id", ACTOR_ID);
        u.setRole(Role.ACCOUNTANT);
        return u;
    }

    private static ReceiveDocument receiveDoc(WorkflowStatus status) {
        ReceiveDocument d = new ReceiveDocument();
        ReflectionTestUtils.setField(d, "id", R_ID);
        d.setOrgId(ORG);
        d.setBranchId(BRANCH);
        d.setDocumentNo("OOJ-NOV26-R-164");
        d.setWorkflowStatus(status);
        d.setCreatedBy(7L);
        d.setLastModifiedBy(7L);
        return d;
    }

    /** Mode 1 = a cash mode, mode 2 = a non-cash mode (see {@link #stubReceipt}). */
    private static SettlementLine settlementLine(LocalDate date, boolean cashMode) {
        SettlementLine l = new SettlementLine();
        ReflectionTestUtils.setField(l, "id", 901L);
        l.setOrgId(ORG);
        l.setReceiveDocumentId(R_ID);
        l.setLineNo(1);
        l.setLineId("OOJ-NOV26-R-164-L1");
        l.setTransactionDate(date);
        l.setSettlementModeId(cashMode ? 1L : 2L);
        l.setAmount(new BigDecimal("1650"));
        l.setCreatedBy(7L);
        l.setCreatedAt(Instant.now());
        return l;
    }

    private static ExpenseDocument expenseDoc(ExpenseWorkflowStatus status) {
        ExpenseDocument d = new ExpenseDocument();
        ReflectionTestUtils.setField(d, "id", E_ID);
        d.setOrgId(ORG);
        d.setBranchId(BRANCH);
        d.setReceiverId(21L);
        d.setExpenseCategoryId(31L);
        d.setBusinessStatusId(41L);
        d.setDocumentNo("OOJ-NOV26-E-005");
        d.setWorkflowStatus(status);
        d.setCreatedBy(7L);
        d.setLastModifiedBy(7L);
        return d;
    }

    private static ExpenseLine expenseLine(LocalDate date) {
        ExpenseLine l = new ExpenseLine();
        ReflectionTestUtils.setField(l, "id", 701L);
        l.setOrgId(ORG);
        l.setExpenseDocumentId(E_ID);
        l.setLineNo(1);
        l.setLineId("OOJ-NOV26-E-005-L1");
        l.setTransactionDate(date);
        l.setSubCategoryId(1L);
        l.setExpenseModeId(1L);
        l.setAmount(new BigDecimal("300"));
        l.setCreatedBy(7L);
        l.setCreatedAt(Instant.now());
        return l;
    }

    private static CashDocument cashDoc(CashWorkflowStatus status) {
        CashDocument d = new CashDocument();
        ReflectionTestUtils.setField(d, "id", C_ID);
        d.setOrgId(ORG);
        d.setBranchId(BRANCH);
        d.setDocumentNo("OOJ-NOV26-C-005");
        d.setDirection(CashDirection.IN);
        d.setTransactionDate(WRONG);
        d.setAmount(new BigDecimal("5000"));
        d.setWorkflowStatus(status);
        d.setCreatedBy(7L);
        d.setLastModifiedBy(7L);
        return d;
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Map<String, Object>> captor() {
        return ArgumentCaptor.forClass((Class<Map<String, Object>>) (Class<?>) Map.class);
    }
}
