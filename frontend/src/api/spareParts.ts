import api from './axios'

/** Spare Parts module API (docs/modules/spare-parts.md). Shapes mirror SparePartsDtos on the server. */

export interface SpareBranch {
  id: number
  code: string
  name: string
}

/** What the signed-in user may do. `enabled=false` means the module is off (or the caller is Super Admin). */
export interface SpareAccess {
  enabled: boolean
  canView: boolean
  canSeeDashboard: boolean
  owner: boolean
  role: string | null
  actBranchIds: number[]
  permissions: SparePermissionKey[]
  branches: SpareBranch[]
}

/** What kind of stock a line is. FLOAT is lent to the showroom: issued and returned, never billed. */
export type PartType = 'NEW' | 'USED' | 'FLOAT' | 'OTHER'
export type PartQuality = 'NEW' | 'SAME_AS_NEW' | 'GOOD' | 'OTHERS' | 'EMERGENCY_ONLY'

export type SparePermissionKey =
  | 'FLOAT_ISSUE'
  | 'CHANGE_BIN'
  | 'BILL_PART'
  | 'RAISE_REQUEST'
  | 'SEND_RECEIVE'
  | 'UPLOAD_ADD'
  | 'CORRECT_QTY'
  | 'EXPORT'
  | 'CHANGE_PART_ID'

export interface StockCell {
  branchId: number
  quantity: number
  bin: string | null
  partType: PartType
  quality: PartQuality
}

export interface StockRow {
  partId: number
  partCode: string
  description: string
  unitPrice: number | null
  cells: StockCell[]
  totalQuantity: number
  inTransit: number
  totalValue: number
  /** IDs this part carried before (oldest first): searchable like the current one. */
  earlierCodes: string[]
  /** Float units of this part currently out with the showroom (any branch). */
  floatOut: number
}

export interface StockPage {
  rows: StockRow[]
  truncated: boolean
}

export type ImportMode = 'ADD' | 'SET'

/** A row as sent back to confirm: numbers stay text, the server re-validates everything. */
export interface ImportRowIn {
  rowNumber: number
  branchCode: string
  partCode: string
  description: string
  bin: string
  quantity: string
  unitPrice: string
  billedQty: string
  jobCard: string
  partType: string
  quality: string
}

export interface ImportRowOut extends ImportRowIn {
  currentQty: number | null
  resultQty: number | null
  newPart: boolean
  error: string | null
}

export interface ImportPreview {
  fileName: string
  mode: ImportMode
  rows: ImportRowOut[]
  total: number
  ok: number
  errors: number
  newParts: number
}

export interface ImportResult {
  importId: number
  posted: number
  rejected: number
  newParts: number
  rejectedRows: ImportRowOut[]
}

export interface ActionResult {
  partId: number
  quantityAfter: number
  movementId: number | null
}

export type MovementType =
  | 'UPLOAD_ADD'
  | 'UPLOAD_SET'
  | 'MANUAL_ADD'
  | 'CORRECTION'
  | 'BILLED'
  | 'TRANSFER_OUT'
  | 'TRANSFER_IN'
  | 'FLOAT_ISSUE'
  | 'FLOAT_RETURN'
  | 'RECLASSIFY'

export interface MovementRow {
  id: number
  createdAt: string
  branchId: number
  branchCode: string
  partId: number
  partCode: string
  description: string
  type: MovementType
  qtyChange: number
  qtyAfter: number
  reference: string | null
  vehicleNo: string | null
  note: string | null
  userName: string
  actingRole: string | null
  partType: PartType
  quality: PartQuality
}

export type TransferStatus = 'REQUESTED' | 'SENT' | 'RECEIVED' | 'DECLINED' | 'CANCELLED'

export interface TransferRow {
  id: number
  requestNo: string
  status: TransferStatus
  fromBranchId: number
  fromBranchCode: string
  toBranchId: number
  toBranchCode: string
  partId: number
  partCode: string
  description: string
  qtyRequested: number
  qtySent: number | null
  jobCardNo: string | null
  note: string | null
  declineReason: string | null
  requestedByName: string | null
  requestedAt: string
  sentByName: string | null
  sentAt: string | null
  receivedByName: string | null
  receivedAt: string | null
  canSend: boolean
  canReceive: boolean
  canDecline: boolean
  canCancel: boolean
  partEarlierCodes: string[]
  /** Sum of the transport cost lines that are not voided. */
  transportTotal: number
  /** Units already used on job cards from this request. */
  qtyUsed: number
  canEdit: boolean
  /** Quantity, supplying branch and job card may change too (not just the note). */
  canEditAll: boolean
  canUse: boolean
  canAddCost: boolean
  partType: PartType
  quality: PartQuality
}

export interface TransferCostRow {
  id: number
  costDate: string
  amount: number
  carrier: string | null
  note: string | null
  createdByName: string
  createdAt: string
  voided: boolean
  voidedByName: string | null
  voidedAt: string | null
  voidReason: string | null
}

export interface TransferEventRow {
  id: number
  type: 'EDITED' | 'COST_ADDED' | 'COST_VOIDED' | 'USED'
  detail: string | null
  userName: string
  createdAt: string
}

export interface TransferDetail {
  request: TransferRow
  costs: TransferCostRow[]
  events: TransferEventRow[]
  uses: MovementRow[]
}

export interface PartCodeHistoryRow {
  oldCode: string
  newCode: string
  reason: string
  userName: string
  changedAt: string
}

export interface PermissionGrid {
  permissions: { key: SparePermissionKey; label: string }[]
  roles: { role: 'INVENTORY_MANAGER' | 'STORE_KEEPER'; label: string; values: Record<string, boolean> }[]
}

export interface BranchTotal {
  branchId: number
  code: string
  name: string
  partsHeld: number
  units: number
  value: number
  billsThisMonth: number
  unitsBilledThisMonth: number
}

export interface SpareDashboard {
  branches: BranchTotal[]
  partCount: number
  totalUnits: number
  totalValue: number
  requestCounts: Record<TransferStatus, number>
  recent: MovementRow[]
  floatUnitsOut: number
  floatsOverdue: number
}

export interface BinChangeRow {
  id: number
  branchCode: string
  partType: PartType
  quality: PartQuality
  oldBin: string | null
  newBin: string | null
  userName: string
  changedAt: string
}

export interface FloatRow {
  id: number
  floatNo: string
  branchId: number
  branchCode: string
  partId: number
  partCode: string
  description: string
  quality: PartQuality
  quantity: number
  qtyReturned: number
  qtyLost: number
  qtyOut: number
  issuedTo: string
  purpose: string | null
  expectedReturn: string | null
  issuedByName: string | null
  issuedAt: string
  lostReason: string | null
  closedByName: string | null
  closedAt: string | null
  overdue: boolean
  canReturn: boolean
  canClose: boolean
}

const BASE = '/api/v1/spare-parts'

export const sparePartsApi = {
  access() {
    return api.get<SpareAccess>(`${BASE}/access`)
  },

  stock(params: { q?: string; branchId?: number | null; inStockOnly?: boolean; type?: PartType | '' }) {
    return api.get<StockPage>(`${BASE}/stock`, {
      params: {
        q: params.q || undefined, branchId: params.branchId ?? undefined, inStockOnly: params.inStockOnly || undefined,
        type: params.type || undefined,
      },
    })
  },

  movements(params: { branchId?: number | null; type?: MovementType | ''; q?: string; reference?: string; limit?: number }) {
    return api.get<MovementRow[]>(`${BASE}/movements`, {
      params: {
        branchId: params.branchId ?? undefined,
        type: params.type || undefined,
        q: params.q || undefined,
        reference: params.reference || undefined,
        limit: params.limit,
      },
    })
  },

  previewImport(file: File, mode: ImportMode) {
    const form = new FormData()
    form.append('file', file)
    form.append('mode', mode)
    // override the axios JSON default, or axios sends the form as JSON and the file is lost
    return api.post<ImportPreview>(`${BASE}/imports/preview`, form, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })
  },

  confirmImport(fileName: string, mode: ImportMode, rows: ImportRowIn[]) {
    return api.post<ImportResult>(`${BASE}/imports`, { fileName, mode, rows })
  },

  addPart(body: {
    branchId: number; partCode: string; description: string; bin?: string; unitPrice?: number | null; quantity: number
    partType: PartType; quality: PartQuality
  }) {
    return api.post<ActionResult>(`${BASE}/parts`, body)
  },

  correct(body: { branchId: number; partId: number; newQuantity: number; reason: string; partType: PartType; quality: PartQuality }) {
    return api.post<ActionResult>(`${BASE}/stock/correct`, body)
  },

  bill(body: {
    branchId: number; partId: number; quantity: number; jobCardNo: string; vehicleNo?: string; note?: string
    partType: PartType; quality: PartQuality
  }) {
    return api.post<ActionResult>(`${BASE}/bills`, body)
  },

  changeBin(body: { branchId: number; partId: number; partType: PartType; quality: PartQuality; bin: string }) {
    return api.post<ActionResult>(`${BASE}/stock/bin`, body)
  },

  reclassify(body: {
    branchId: number; partId: number; partType: PartType; quality: PartQuality
    toType: PartType; toQuality: PartQuality; quantity: number; reason: string; bin?: string
  }) {
    return api.post<ActionResult>(`${BASE}/stock/reclassify`, body)
  },

  binHistory(partId: number) {
    return api.get<BinChangeRow[]>(`${BASE}/parts/${partId}/bin-history`)
  },

  floats(open: boolean) {
    return api.get<FloatRow[]>(`${BASE}/float-issues`, { params: { open: open || undefined } })
  },

  issueFloat(body: {
    branchId: number; partId: number; quality: PartQuality; quantity: number
    issuedTo: string; purpose?: string; expectedReturn?: string
  }) {
    return api.post<FloatRow>(`${BASE}/float-issues`, body)
  },

  returnFloat(id: number, body: { quantity: number; bin?: string; note?: string }) {
    return api.post<FloatRow>(`${BASE}/float-issues/${id}/return`, body)
  },

  closeFloat(id: number, reason: string) {
    return api.post<FloatRow>(`${BASE}/float-issues/${id}/close-not-returned`, { reason })
  },

  transfers(params: { status?: TransferStatus | ''; branchId?: number | null } = {}) {
    return api.get<TransferRow[]>(`${BASE}/transfers`, {
      params: { status: params.status || undefined, branchId: params.branchId ?? undefined },
    })
  },

  createTransfer(body: {
    fromBranchId: number; toBranchId: number; partId: number; quantity: number; jobCardNo?: string; note?: string
    partType: PartType; quality: PartQuality
  }) {
    return api.post<TransferRow>(`${BASE}/transfers`, body)
  },

  sendTransfer(id: number, quantity?: number) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/send`, quantity ? { quantity } : {})
  },

  receiveTransfer(id: number) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/receive`)
  },

  declineTransfer(id: number, reason: string) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/decline`, { reason })
  },

  cancelTransfer(id: number, reason: string) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/cancel`, { reason })
  },

  transfer(id: number) {
    return api.get<TransferDetail>(`${BASE}/transfers/${id}`)
  },

  /** quantity / fromBranchId null = unchanged; jobCardNo and note replace what is there (blank clears). */
  editTransfer(id: number, body: { quantity?: number | null; fromBranchId?: number | null; jobCardNo: string; note: string }) {
    return api.patch<TransferRow>(`${BASE}/transfers/${id}`, body)
  },

  addTransferCost(id: number, body: { costDate: string; amount: number; carrier?: string; note?: string }) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/costs`, body)
  },

  voidTransferCost(id: number, costId: number, reason: string) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/costs/${costId}/void`, { reason })
  },

  useTransfer(id: number, body: { quantity: number; jobCardNo?: string; vehicleNo?: string; note?: string }) {
    return api.post<TransferRow>(`${BASE}/transfers/${id}/use`, body)
  },

  changePartCode(partId: number, body: { newCode: string; reason: string }) {
    return api.post<{ partId: number; oldCode: string; newCode: string }>(`${BASE}/parts/${partId}/change-code`, body)
  },

  partHistory(partId: number) {
    return api.get<PartCodeHistoryRow[]>(`${BASE}/parts/${partId}/history`)
  },

  dashboard() {
    return api.get<SpareDashboard>(`${BASE}/dashboard`)
  },

  permissions() {
    return api.get<PermissionGrid>(`${BASE}/permissions`)
  },

  updatePermissions(grid: Record<string, Record<string, boolean>>) {
    return api.put<PermissionGrid>(`${BASE}/permissions`, { grid })
  },

  /** Downloads the stock of every branch as an Excel-friendly CSV in the owner's sheet layout. */
  async downloadStock() {
    let response
    try {
      response = await api.get(`${BASE}/export/stock`, { responseType: 'blob' })
    } catch (e) {
      // A blob response hides the server's JSON error: unwrap it so the caller can show it.
      const data = (e as { response?: { data?: unknown } })?.response?.data
      if (data instanceof Blob) {
        try {
          const parsed = JSON.parse(await data.text()) as { message?: string }
          if (parsed.message) throw new Error(parsed.message)
        } catch (inner) {
          if (inner instanceof Error && inner.message && !(inner instanceof SyntaxError)) throw inner
        }
      }
      throw e
    }
    const blob = new Blob([response.data], { type: 'text/csv;charset=utf-8;' })
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.setAttribute('download', 'spare-parts-stock.csv')
    document.body.appendChild(link)
    link.click()
    link.remove()
    window.URL.revokeObjectURL(url)
  },
}

/** The server's own message for a failed call, or the fallback. */
export function apiMessage(err: unknown, fallback: string): string {
  if (err instanceof Error && !(err as { response?: unknown }).response && err.message && err.name !== 'AxiosError') {
    return err.message
  }
  return (err as { response?: { data?: { message?: string } } })?.response?.data?.message ?? fallback
}
