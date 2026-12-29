import api from './axios'
import type { ReceiveDocument } from './receipts'
import type { ExpenseDocument } from './expenses'
import type { CashDocument } from './cash'

/** rev 110 — what the reviewer had on screen; the server refuses to approve if the cashier changed it since. */
export interface Seen {
  submittedAt: string | null
  amount: number
}

const seenParams = (seen?: Seen) =>
  seen ? { params: { seenSubmittedAt: seen.submittedAt ?? undefined, seenAmount: seen.amount } } : undefined

export type ReviewType = 'receipt' | 'expense' | 'cash'

/** One row of a review queue — the overview panel is derived from a list of these. */
export interface ReviewQueueItem {
  type: ReviewType
  id: number
  documentNo: string | null
  branchId: number
  branchCode: string
  partyName: string
  categoryName: string
  amount: number
  overLimit: boolean
  hasOverride: boolean
  submittedAt: string | null
  workflowStatus: string
  /** Receipts only — job card carries a claim type. */
  isClaim: boolean
  /** Receipts only — the direct-approve rule: no claim, status isn't "Credit", every
   * settlement line is cash-mode. Powers the Cash/Credit/Claim Transaction split. */
  isCashEligible: boolean
  /** Receipts only (rev 69) — the job card's business status is "Credit". The Credit bucket;
   * it clears as soon as the status is changed (or the Cashier flips it to Received). */
  isCredit: boolean
  /** Expenses only (rev 53) — FM pre-approved it and the total is still within it: the
   * Accountant may close it without a second FM approval. */
  preApproved: boolean
  /** Expenses only (rev 53) — when the Cashier sent it for the FM's review. */
  approvalRequestedAt: string | null
  /** rev 110 — changed and resubmitted by the cashier, not yet verified. */
  changedByCashier?: boolean
}

/** The Finance Manager's queue for one document type (open claims / recently closed are receipts only). */
export interface FmQueue {
  awaitingApproval: ReviewQueueItem[]
  openClaims: ReviewQueueItem[]
  recentlyClosed: ReviewQueueItem[]
}

type AnyReviewDoc = ReceiveDocument | ExpenseDocument | CashDocument

const SEGMENT: Record<ReviewType, string> = {
  receipt: 'receipts',
  expense: 'expenses',
  cash: 'cash-documents',
}

const base = (t: ReviewType) => `/api/v1/${SEGMENT[t]}`
const fmSegment = (t: ReviewType) => (t === 'expense' ? 'expenses' : t === 'cash' ? 'cash' : 'receipts')

export interface BulkVerifyResponse {
  verifiedCount: number
  skippedCount: number
  verifiedIds: number[]
  skippedIds: number[]
}

export interface BulkApproveResponse {
  approvedCount: number
  approvedIds: number[]
  skippedReasons: string[]
}

/** Someone who can clear a maker-checker-blocked entry (rev 59). */
export interface Reviewer {
  id: number
  name: string
}

export const reviewApi = {
  receiptQueue() {
    return api.get<ReviewQueueItem[]>('/api/v1/review/receipts')
  },
  expenseQueue() {
    return api.get<ReviewQueueItem[]>('/api/v1/review/expenses')
  },
  cashQueue() {
    return api.get<ReviewQueueItem[]>('/api/v1/review/cash')
  },
  queue(t: ReviewType) {
    return api.get<ReviewQueueItem[]>(`/api/v1/review/${SEGMENT[t] === 'cash-documents' ? 'cash' : SEGMENT[t]}`)
  },
  /** What this accountant has already verified or later (VERIFIED/APPROVED[/CLOSED]) — the
   * "goes missing once reviewed" gap: this is what lets it show up again. */
  verifiedQueue(t: ReviewType) {
    const segment = SEGMENT[t] === 'cash-documents' ? 'cash' : SEGMENT[t]
    return api.get<ReviewQueueItem[]>(`/api/v1/review/${segment}/verified`)
  },
  /** Owner (rev 60) — every non-draft expense in every branch, newest first. Oversight + status change only. */
  ownerExpenses() {
    return api.get<ReviewQueueItem[]>('/api/v1/review/owner/expenses')
  },
  fmQueue(t: ReviewType) {
    return api.get<FmQueue>(`/api/v1/review/fm/${fmSegment(t)}`)
  },

  verify(t: ReviewType, id: number, seen?: Seen) {
    return api.post<AnyReviewDoc>(`${base(t)}/${id}/verify`, undefined, seenParams(seen))
  },
  bulkVerify(t: 'receipt' | 'expense', ids: number[], seen?: Record<number, Seen>) {
    return api.post<BulkVerifyResponse>(`${base(t)}/bulk-verify`, { ids, seen })
  },
  /** `comment` (rev 76) is the Finance Manager's optional "approved because …" — used for expenses. */
  approve(t: ReviewType, id: number, comment?: string) {
    return api.post<AnyReviewDoc>(`${base(t)}/${id}/approve`, comment?.trim() ? { comment: comment.trim() } : undefined)
  },
  query(t: ReviewType, id: number, note: string) {
    return api.post<AnyReviewDoc>(`${base(t)}/${id}/query`, { note })
  },
  /** Accountant: resend an FM-queried entry straight back to the FM — skips the Cashier. */
  resubmitToFm(t: ReviewType, id: number) {
    return api.post<AnyReviewDoc>(`${base(t)}/${id}/resubmit-to-fm`)
  },
  reject(t: ReviewType, id: number, reason: string) {
    return api.post<AnyReviewDoc>(`${base(t)}/${id}/reject`, { reason })
  },
  overrideLine(t: ReviewType, id: number, lineNo: number, amount: number, reason: string) {
    return api.post<ReceiveDocument | ExpenseDocument>(`${base(t)}/${id}/lines/${lineNo}/override`, { amount, reason })
  },
  /**
   * rev 103 "Correct date" — Accountant / Finance Manager fix a payment (or expense) line's date on a
   * reviewed document. The server keeps the old date + reason in the audit trail and refuses a future
   * date or one inside a closed cash day.
   */
  correctLineDate(t: 'receipt' | 'expense', id: number, lineNo: number, newDate: string, reason: string) {
    return api.post<ReceiveDocument | ExpenseDocument>(`${base(t)}/${id}/lines/${lineNo}/correct-date`, { newDate, reason })
  },
  /** rev 103 — the same for a cash movement's single date. */
  correctCashDate(id: number, newDate: string, reason: string) {
    return api.post<AnyReviewDoc>(`/api/v1/cash-documents/${id}/correct-date`, { newDate, reason })
  },
  /** Receipts only — the job card's invoice amount, not a settlement line. */
  overrideInvoiceAmount(id: number, amount: number, reason: string) {
    return api.post<ReceiveDocument>(`/api/v1/receipts/${id}/override-invoice-amount`, { amount, reason })
  },
  /** SUBMITTED receipts an Accountant may approve directly (org opt-in) — no claim, status ≠ Credit, all-cash lines. */
  directApproveEligibleReceipts() {
    return api.get<ReviewQueueItem[]>('/api/v1/review/receipts/direct-approve-eligible')
  },
  directApproveReceipt(id: number) {
    return api.post<ReceiveDocument>(`/api/v1/receipts/${id}/direct-approve`)
  },
  bulkDirectApproveReceipts(ids: number[], seen?: Record<number, Seen>) {
    return api.post<BulkApproveResponse>('/api/v1/receipts/direct-approve', { ids, seen })
  },
  /** FM (rev 53) — over-limit expense drafts cashiers sent for pre-approval, oldest first. */
  fmExpenseRequests() {
    return api.get<ReviewQueueItem[]>('/api/v1/review/fm/expense-requests')
  },
  preApproveExpense(id: number, comment?: string) {
    return api.post<ExpenseDocument>(`/api/v1/expenses/${id}/pre-approve`, comment?.trim() ? { comment: comment.trim() } : undefined)
  },
  queryExpenseApproval(id: number, note: string) {
    return api.post<ExpenseDocument>(`/api/v1/expenses/${id}/query-approval`, { note })
  },
  /** rev 58 — Accountant / Finance Manager / Owner change an expense's business status from review. */
  changeExpenseStatus(id: number, businessStatusId: number) {
    return api.post<ExpenseDocument>(`/api/v1/expenses/${id}/status`, { businessStatusId })
  },
  /** rev 61 — Finance Manager closes a Transfer-to-Claim expense with the amount actually recovered (reason if it differs). */
  closeExpenseClaim(id: number, finalAmount: number, reason?: string) {
    return api.post<ExpenseDocument>(`/api/v1/expenses/${id}/close-claim`, { finalAmount, reason })
  },
  closeExpense(id: number) {
    return api.post<ExpenseDocument>(`/api/v1/expenses/${id}/close`)
  },
  /**
   * rev 59 - who can verify (`ACCOUNTANT`) or approve (`FINANCE_MANAGER`) an entry at a branch,
   * minus the people who made it. `exclude` goes as one comma-separated value: axios would send
   * an array as `exclude[]=...`, which Spring does not bind to a List.
   */
  reviewers(branchId: number, step: 'ACCOUNTANT' | 'FINANCE_MANAGER', exclude: number[]) {
    return api.get<Reviewer[]>('/api/v1/review/reviewers', {
      params: { branchId, step, exclude: exclude.length > 0 ? exclude.join(',') : undefined },
    })
  },
}
