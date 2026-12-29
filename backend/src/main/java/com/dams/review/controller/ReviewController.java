package com.dams.review.controller;

import com.dams.review.dto.Seen;
import java.math.BigDecimal;
import java.time.Instant;
import com.dams.cash.dto.CashDocumentResponse;
import com.dams.expense.dto.ExpenseDocumentResponse;
import com.dams.jobcard.dto.CloseClaimRequest;
import com.dams.receive.dto.ReceiveDocumentResponse;
import com.dams.review.dto.BulkApproveResponse;
import com.dams.review.dto.BulkVerifyRequest;
import com.dams.review.dto.BulkVerifyResponse;
import com.dams.review.dto.ChangeStatusRequest;
import com.dams.review.dto.DateCorrectionRequest;
import com.dams.review.dto.FmQueue;
import com.dams.review.dto.LineOverrideRequest;
import com.dams.review.dto.QueryRequest;
import com.dams.review.dto.RejectRequest;
import com.dams.review.dto.ReviewerResponse;
import com.dams.review.dto.ReviewQueueItem;
import com.dams.review.service.DateCorrectionService;
import com.dams.review.service.ReviewService;
import com.dams.review.service.ReviewerLookupService;
import com.dams.user.entity.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * The Accountant review step (Stage 7). Two read endpoints for the queue, and the
 * per-document actions on the {@code /receipts} and {@code /expenses} paths (AGENT.md REST
 * naming: {@code POST /receipts/{id}/verify}). Every action is ACCOUNTANT-only, branch-scoped,
 * and refused on a document the caller created or last modified (maker-checker) — enforced
 * in {@link com.dams.review.service.ReviewGuard}.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Review", description = "Accountant verify / query / reject / override / close")
@SecurityRequirement(name = "bearerAuth")
public class ReviewController {

    private final ReviewService reviewService;
    private final ReviewerLookupService reviewerLookupService;
    private final DateCorrectionService dateCorrectionService;

    public ReviewController(ReviewService reviewService, ReviewerLookupService reviewerLookupService,
                            DateCorrectionService dateCorrectionService) {
        this.reviewService = reviewService;
        this.reviewerLookupService = reviewerLookupService;
        this.dateCorrectionService = dateCorrectionService;
    }

    // ---- who can clear a maker-checker-blocked entry (rev 59) ----

    @GetMapping("/review/reviewers")
    @Operation(summary = "People who can verify (ACCOUNTANT) or approve (FINANCE_MANAGER) an entry at a branch, "
        + "minus the excluded ids — names for the 'blocked by maker-checker' note")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public List<ReviewerResponse> reviewers(@RequestParam Long branchId,
                                            @RequestParam Role step,
                                            @RequestParam(required = false) List<Long> exclude) {
        return reviewerLookupService.reviewersFor(branchId, step, exclude);
    }

    // ---- queue ----

    @GetMapping("/review/receipts")
    @Operation(summary = "Receipts awaiting this accountant's review (SUBMITTED, in their branches)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> receiptQueue() {
        return reviewService.receiptQueue();
    }

    @GetMapping("/review/expenses")
    @Operation(summary = "Expenses awaiting this accountant's review (SUBMITTED, in their branches)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> expenseQueue() {
        return reviewService.expenseQueue();
    }

    @GetMapping("/review/receipts/verified")
    @Operation(summary = "Receipts this accountant has already verified or later (VERIFIED/APPROVED, in their branches)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> verifiedReceiptQueue() {
        return reviewService.verifiedReceiptQueue();
    }

    @GetMapping("/review/expenses/verified")
    @Operation(summary = "Expenses this accountant has already verified or later (VERIFIED/APPROVED/CLOSED, in their branches)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> verifiedExpenseQueue() {
        return reviewService.verifiedExpenseQueue();
    }

    @GetMapping("/review/cash/verified")
    @Operation(summary = "Cash movements this accountant has already verified or later (VERIFIED/APPROVED, in their branches)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> verifiedCashQueue() {
        return reviewService.verifiedCashQueue();
    }

    @GetMapping("/review/receipts/direct-approve-eligible")
    @Operation(summary = "SUBMITTED receipts an Accountant may approve directly — no claim, status ≠ Credit, all-cash lines (org opt-in required)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> directApproveEligibleReceipts() {
        return reviewService.directApproveEligibleReceipts();
    }

    @GetMapping("/review/fm/receipts")
    @Operation(summary = "Finance Manager receipt queue — awaiting approval, open claims, recently closed")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public FmQueue fmReceiptQueue() {
        return reviewService.fmReceiptQueue();
    }

    @GetMapping("/review/fm/expense-requests")
    @Operation(summary = "Finance Manager: over-limit expense drafts cashiers sent for pre-approval (rev 53)")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public List<ReviewQueueItem> fmExpenseApprovalRequests() {
        return reviewService.fmExpenseApprovalRequests();
    }

    @GetMapping("/review/fm/expenses")
    @Operation(summary = "Finance Manager expense queue — expenses awaiting final approval")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public FmQueue fmExpenseQueue() {
        return reviewService.fmExpenseQueue();
    }

    @GetMapping("/review/owner/expenses")
    @Operation(summary = "Owner: every non-draft expense in every branch, newest first — oversight + status change only (rev 60)")
    @PreAuthorize("hasAuthority('OWNER')")
    public List<ReviewQueueItem> ownerExpenseList() {
        return reviewService.ownerExpenseList();
    }

    @GetMapping("/review/cash")
    @Operation(summary = "Cash movements awaiting this accountant's review (SUBMITTED, in their branches)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public List<ReviewQueueItem> cashQueue() {
        return reviewService.cashQueue();
    }

    @GetMapping("/review/fm/cash")
    @Operation(summary = "Finance Manager cash queue — movements awaiting final approval")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public FmQueue fmCashQueue() {
        return reviewService.fmCashQueue();
    }

    // ---- receipt actions ----

    @PostMapping("/receipts/{id}/verify")
    @Operation(summary = "Verify a submitted receipt — moves it to Finance Manager approval")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ReceiveDocumentResponse verifyReceipt(@PathVariable Long id,
                                          @RequestParam(required = false) Instant seenSubmittedAt,
                                          @RequestParam(required = false) BigDecimal seenAmount) {
        return reviewService.verifyReceipt(id, new Seen(seenSubmittedAt, seenAmount));
    }

    @PostMapping("/receipts/bulk-verify")
    @Operation(summary = "Bulk-verify submitted receipts — moves them to Finance Manager approval")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public BulkVerifyResponse bulkVerifyReceipts(@Valid @RequestBody BulkVerifyRequest request) {
        return reviewService.bulkVerifyReceipts(request.ids(), request.seen());
    }

    @PostMapping("/receipts/{id}/direct-approve")
    @Operation(summary = "Accountant: approve an eligible submitted receipt directly, skipping the Finance Manager (org opt-in required)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ReceiveDocumentResponse directApproveReceipt(@PathVariable Long id,
                                          @RequestParam(required = false) Instant seenSubmittedAt,
                                          @RequestParam(required = false) BigDecimal seenAmount) {
        return reviewService.directApproveReceipt(id, new Seen(seenSubmittedAt, seenAmount));
    }

    @PostMapping("/receipts/direct-approve")
    @Operation(summary = "Accountant: bulk direct-approve eligible submitted receipts (org opt-in required)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public BulkApproveResponse bulkDirectApproveReceipts(@Valid @RequestBody BulkVerifyRequest request) {
        return reviewService.bulkDirectApproveReceipts(request.ids(), request.seen());
    }

    @PostMapping("/receipts/{id}/query")
    @Operation(summary = "Query a receipt — Accountant (submitted, goes to the Cashier) or FM (verified, goes to the Accountant)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public ReceiveDocumentResponse queryReceipt(@PathVariable Long id, @Valid @RequestBody QueryRequest request) {
        return reviewService.queryReceipt(id, request.note().trim());
    }

    @PostMapping("/receipts/{id}/resubmit-to-fm")
    @Operation(summary = "Accountant: resend an FM-queried receipt straight back to the Finance Manager (skips the Cashier)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ReceiveDocumentResponse resubmitReceiptToFm(@PathVariable Long id) {
        return reviewService.resubmitReceiptToFm(id);
    }

    @PostMapping("/receipts/{id}/reject")
    @Operation(summary = "Reject a receipt with a reason — Accountant (submitted) or FM (verified)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public ReceiveDocumentResponse rejectReceipt(@PathVariable Long id, @Valid @RequestBody RejectRequest request) {
        return reviewService.rejectReceipt(id, request.reason().trim());
    }

    @PostMapping("/receipts/{id}/lines/{lineNo}/override")
    @Operation(summary = "Override one settlement line's amount (provisional — reason required)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ReceiveDocumentResponse overrideReceiptLine(@PathVariable Long id, @PathVariable Integer lineNo,
                                                       @Valid @RequestBody LineOverrideRequest request) {
        return reviewService.overrideReceiptLine(id, lineNo, request.amount(), request.reason().trim());
    }

    @PostMapping("/receipts/{id}/lines/{lineNo}/correct-date")
    @Operation(summary = "Correct one payment line's date on a reviewed receipt (reason required, audited)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public ReceiveDocumentResponse correctReceiptLineDate(@PathVariable Long id, @PathVariable Integer lineNo,
                                                          @Valid @RequestBody DateCorrectionRequest request) {
        return dateCorrectionService.correctReceiptLineDate(id, lineNo, request.newDate(), request.reason().trim());
    }

    @PostMapping("/expenses/{id}/lines/{lineNo}/correct-date")
    @Operation(summary = "Correct one expense line's date on a reviewed expense (reason required, audited)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public ExpenseDocumentResponse correctExpenseLineDate(@PathVariable Long id, @PathVariable Integer lineNo,
                                                          @Valid @RequestBody DateCorrectionRequest request) {
        return dateCorrectionService.correctExpenseLineDate(id, lineNo, request.newDate(), request.reason().trim());
    }

    @PostMapping("/cash-documents/{id}/correct-date")
    @Operation(summary = "Correct a reviewed cash movement's date (reason required, audited)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public CashDocumentResponse correctCashDate(@PathVariable Long id, @Valid @RequestBody DateCorrectionRequest request) {
        return dateCorrectionService.correctCashDate(id, request.newDate(), request.reason().trim());
    }

    @PostMapping("/receipts/{id}/override-invoice-amount")
    @Operation(summary = "Override the job card's invoice amount (provisional — reason required)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ReceiveDocumentResponse overrideInvoiceAmount(@PathVariable Long id, @Valid @RequestBody LineOverrideRequest request) {
        return reviewService.overrideInvoiceAmount(id, request.amount(), request.reason().trim());
    }

    @PostMapping("/receipts/{id}/approve")
    @Operation(summary = "Finance Manager: give a verified receipt final approval")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public ReceiveDocumentResponse approveReceipt(@PathVariable Long id) {
        return reviewService.approveReceipt(id);
    }

    // ---- expense actions ----

    @PostMapping("/expenses/{id}/verify")
    @Operation(summary = "Verify a submitted expense — moves it to Finance Manager approval")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ExpenseDocumentResponse verifyExpense(@PathVariable Long id,
                                          @RequestParam(required = false) Instant seenSubmittedAt,
                                          @RequestParam(required = false) BigDecimal seenAmount) {
        return reviewService.verifyExpense(id, new Seen(seenSubmittedAt, seenAmount));
    }

    @PostMapping("/expenses/bulk-verify")
    @Operation(summary = "Bulk-verify submitted expenses — moves them to Finance Manager approval")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public BulkVerifyResponse bulkVerifyExpenses(@Valid @RequestBody BulkVerifyRequest request) {
        return reviewService.bulkVerifyExpenses(request.ids(), request.seen());
    }

    @PostMapping("/expenses/{id}/query")
    @Operation(summary = "Query an expense — Accountant (submitted, goes to the Cashier) or FM (verified, goes to the Accountant)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public ExpenseDocumentResponse queryExpense(@PathVariable Long id, @Valid @RequestBody QueryRequest request) {
        return reviewService.queryExpense(id, request.note().trim());
    }

    @PostMapping("/expenses/{id}/resubmit-to-fm")
    @Operation(summary = "Accountant: resend an FM-queried expense straight back to the Finance Manager (skips the Cashier)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ExpenseDocumentResponse resubmitExpenseToFm(@PathVariable Long id) {
        return reviewService.resubmitExpenseToFm(id);
    }

    @PostMapping("/expenses/{id}/reject")
    @Operation(summary = "Reject an expense with a reason — Accountant (submitted) or FM (verified)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public ExpenseDocumentResponse rejectExpense(@PathVariable Long id, @Valid @RequestBody RejectRequest request) {
        return reviewService.rejectExpense(id, request.reason().trim());
    }

    @PostMapping("/expenses/{id}/lines/{lineNo}/override")
    @Operation(summary = "Override one expense line's amount (provisional — reason required)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ExpenseDocumentResponse overrideExpenseLine(@PathVariable Long id, @PathVariable Integer lineNo,
                                                       @Valid @RequestBody LineOverrideRequest request) {
        return reviewService.overrideExpenseLine(id, lineNo, request.amount(), request.reason().trim());
    }

    @PostMapping("/expenses/{id}/close")
    @Operation(summary = "Close an expense (VERIFIED/APPROVED; an over-limit expense needs FM approval — up front via pre-approval, or FM Approve)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public ExpenseDocumentResponse closeExpense(@PathVariable Long id) {
        return reviewService.closeExpense(id);
    }

    @PostMapping("/expenses/{id}/close-claim")
    @Operation(summary = "Finance Manager: close an expense marked Transfer to Claim — final amount actually recovered, reason if it differs (rev 61)")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public ExpenseDocumentResponse closeExpenseClaim(@PathVariable Long id, @Valid @RequestBody CloseClaimRequest request) {
        return reviewService.closeExpenseClaim(id, request.finalAmount(), request.reason());
    }

    @PostMapping("/expenses/{id}/status")
    @Operation(summary = "Change an expense's business status from review (SUBMITTED / VERIFIED / APPROVED / FM_QUERIED) — Accountant, FM or Owner (rev 58)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER','OWNER')")
    public ExpenseDocumentResponse changeExpenseStatus(@PathVariable Long id, @Valid @RequestBody ChangeStatusRequest request) {
        return reviewService.changeExpenseStatus(id, request.businessStatusId());
    }

    @PostMapping("/expenses/{id}/pre-approve")
    @Operation(summary = "Finance Manager: approve an over-limit expense before the Cashier submits it (rev 53)")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public ExpenseDocumentResponse preApproveExpense(@PathVariable Long id,
                                                     @Valid @RequestBody(required = false) com.dams.review.dto.ApproveRequest request) {
        return reviewService.preApproveExpense(id, request == null ? null : request.comment());
    }

    @PostMapping("/expenses/{id}/query-approval")
    @Operation(summary = "Finance Manager: send an expense approval request back to the Cashier with a note (rev 53)")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public ExpenseDocumentResponse queryExpenseApproval(@PathVariable Long id, @Valid @RequestBody QueryRequest request) {
        return reviewService.queryExpenseApproval(id, request.note().trim());
    }

    @PostMapping("/expenses/{id}/approve")
    @Operation(summary = "Finance Manager: give a verified expense final approval")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public ExpenseDocumentResponse approveExpense(@PathVariable Long id,
                                                  @Valid @RequestBody(required = false) com.dams.review.dto.ApproveRequest request) {
        return reviewService.approveExpense(id, request == null ? null : request.comment());
    }

    // ---- cash actions ----

    @PostMapping("/cash-documents/{id}/verify")
    @Operation(summary = "Verify a submitted cash movement — moves it to Finance Manager approval")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public CashDocumentResponse verifyCash(@PathVariable Long id,
                                          @RequestParam(required = false) Instant seenSubmittedAt,
                                          @RequestParam(required = false) BigDecimal seenAmount) {
        return reviewService.verifyCash(id, new Seen(seenSubmittedAt, seenAmount));
    }

    @PostMapping("/cash-documents/{id}/approve")
    @Operation(summary = "Finance Manager: give a verified cash movement final approval")
    @PreAuthorize("hasAuthority('FINANCE_MANAGER')")
    public CashDocumentResponse approveCash(@PathVariable Long id) {
        return reviewService.approveCash(id);
    }

    @PostMapping("/cash-documents/{id}/query")
    @Operation(summary = "Query a cash movement — Accountant (submitted, goes to the Cashier) or FM (verified, goes to the Accountant)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public CashDocumentResponse queryCash(@PathVariable Long id, @Valid @RequestBody QueryRequest request) {
        return reviewService.queryCash(id, request.note().trim());
    }

    @PostMapping("/cash-documents/{id}/resubmit-to-fm")
    @Operation(summary = "Accountant: resend an FM-queried cash movement straight back to the Finance Manager (skips the Cashier)")
    @PreAuthorize("hasAuthority('ACCOUNTANT')")
    public CashDocumentResponse resubmitCashToFm(@PathVariable Long id) {
        return reviewService.resubmitCashToFm(id);
    }

    @PostMapping("/cash-documents/{id}/reject")
    @Operation(summary = "Reject a cash movement with a reason — Accountant (submitted) or FM (verified)")
    @PreAuthorize("hasAnyAuthority('ACCOUNTANT','FINANCE_MANAGER')")
    public CashDocumentResponse rejectCash(@PathVariable Long id, @Valid @RequestBody RejectRequest request) {
        return reviewService.rejectCash(id, request.reason().trim());
    }
}
