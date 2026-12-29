import api from './axios'
import type { DocumentHistoryEntry } from './receipts'
import type { MoneyMovementItem } from './dashboard'

export type { DocumentHistoryEntry }
export type { MoneyMovementItem }

export type CashDirection = 'IN' | 'OUT'
export type CashWorkflowStatus =
  | 'DRAFT'
  | 'SUBMITTED'
  | 'VERIFIED'
  | 'APPROVED'
  | 'QUERIED'
  | 'FM_QUERIED'
  | 'REJECTED'

export interface CashDocument {
  id: number
  documentNo: string | null
  direction: CashDirection
  transactionDate: string
  amount: number
  bankId: number | null
  bankName: string | null
  transactionRef: string | null
  remark: string | null
  workflowStatus: CashWorkflowStatus
  branchId: number
  branchCode: string | null
  branchName: string | null
  createdBy: number
  createdByName: string | null
  lastModifiedBy: number | null
  createdAt: string
  submittedAt: string | null
  history: DocumentHistoryEntry[]
}

export interface CashDayClose {
  id: number
  branchId: number
  branchCode: string | null
  closeDate: string
  openingAmount: number
  computedClosing: number
  countedAmount: number
  variance: number
  varianceRemark: string | null
  closedBy: number
  closedByName: string | null
  closedAt: string
}

export interface CashDrawer {
  branchId: number
  branchCode: string | null
  branchName: string | null
  date: string
  opening: number
  openingSet: boolean
  cashReceipts: number
  cashIn: number
  cashExpenses: number
  cashOut: number
  computedPosition: number
  closed: boolean
  close: CashDayClose | null
  /** The close is the branch's latest — the Owner may reopen it (rev 60). */
  reopenable: boolean
  movements: CashDocument[]
  cashReceiptLines: MoneyMovementItem[]
  cashExpenseLines: MoneyMovementItem[]
}

export interface CreateCashDocumentRequest {
  direction: CashDirection
  transactionDate: string
  amount: number
  bankId?: number | null
  transactionRef?: string
  remark?: string
  submit?: boolean
}

export interface CashDocumentPatchRequest {
  direction?: CashDirection
  transactionDate?: string
  amount?: number
  bankId?: number | null
  clearBank?: boolean
  transactionRef?: string
  remark?: string
}

export interface CloseDayRequest {
  branchId?: number
  closeDate: string
  countedAmount: number
  varianceRemark?: string
}

export interface CashOpeningRequest {
  branchId: number
  openingDate: string
  amount: number
}

/** One branch's one-time opening cash balance (rev 97) — the Accountant's "Branch opening" screen. */
export interface BranchOpening {
  branchId: number
  branchCode: string
  branchName: string
  set: boolean
  amount: number | null
  openingDate: string | null
  /** Set already, or the branch has closed a day: the opening can no longer be recorded. */
  locked: boolean
}

export interface ReopenDayRequest {
  branchId: number
  closeDate: string
  reason: string
}

export const cashApi = {
  drawer(date: string, branchId?: number) {
    return api.get<CashDrawer>('/api/v1/cash/drawer', { params: { date, branchId } })
  },
  get(id: number) {
    return api.get<CashDocument>(`/api/v1/cash-documents/${id}`)
  },
  create(data: CreateCashDocumentRequest) {
    return api.post<CashDocument>('/api/v1/cash-documents', data)
  },
  patch(id: number, data: CashDocumentPatchRequest) {
    return api.patch<CashDocument>(`/api/v1/cash-documents/${id}`, data)
  },
  submit(id: number) {
    return api.post<CashDocument>(`/api/v1/cash-documents/${id}/submit`)
  },
  /** rev 110 — correct a submitted cash movement, with a reason. */
  revise(id: number, reason: string, changes: object) {
    return api.post<CashDocument>(`/api/v1/cash-documents/${id}/revise`, { reason, changes })
  },
  resubmit(id: number) {
    return api.post<CashDocument>(`/api/v1/cash-documents/${id}/resubmit`)
  },
  remove(id: number) {
    return api.delete(`/api/v1/cash-documents/${id}`)
  },
  closeDay(data: CloseDayRequest) {
    return api.post<CashDayClose>('/api/v1/cash/close-day', data)
  },
  /** Owner only (rev 60) — reopen a branch's latest closed day; the reason is kept in the audit trail. */
  reopenDay(data: ReopenDayRequest) {
    return api.post<CashDrawer>('/api/v1/cash/reopen-day', data)
  },
  openings() {
    return api.get<BranchOpening[]>('/api/v1/cash/openings')
  },
  setOpening(data: CashOpeningRequest) {
    return api.post<CashDrawer>('/api/v1/cash/opening', data)
  },
}
