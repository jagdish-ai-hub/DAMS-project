import api from './axios'
import type { JobCardSearchHit } from './jobCards'

/** Receipt auto-fill from an Eicher invoice PDF — a trial behind a per-organization flag (rev 107). */

const BASE = '/api/v1/receipt-autofill'

export interface AutofillFields {
  customerName: string | null
  phone: string | null
  vehicleNo: string | null
  chassisNo: string | null
  gstNo: string | null
  jobCardNo: string | null
  invoiceNo: string | null
  invoiceAmount: number | null
  claimKind: 'WARRANTY' | 'AMC' | null
  /** A counter sale prints name and address together: shown, never filled. */
  billToText: string | null
  /** A counter sale's PO number when it does not look like a vehicle number. */
  poNumber: string | null
}

export interface AutofillRead {
  readId: number
  documentType: string
  documentLabel: string
  fields: AutofillFields
  checksPassed: number
  checksTotal: number
  problems: string[]
}

export interface VehicleMatch {
  vehicleId: number
  vehicleNo: string
  customerId: number
  customerName: string
  phone: string | null
  gstNo: string | null
  sameName: boolean
}

export interface CustomerCandidate {
  customerId: number
  name: string
  phone: string | null
  gstNo: string | null
  matchedOn: 'MOBILE' | 'NAME'
  sameName: boolean
}

export interface AutofillMatch {
  vehicle: VehicleMatch | null
  candidates: CustomerCandidate[]
  jobCard: JobCardSearchHit | null
  jobCardNote: string | null
  invoiceOn: string[]
}

export const autofillApi = {
  status() {
    return api.get<{ enabled: boolean }>(`${BASE}/status`)
  },
  read(file: File) {
    const form = new FormData()
    form.append('file', file)
    return api.post<AutofillRead>(`${BASE}/read`, form, { headers: { 'Content-Type': 'multipart/form-data' } })
  },
  match(body: { customerName: string; phone: string; vehicleNo: string; jobCardNo: string; invoiceNo: string }) {
    return api.post<AutofillMatch>(`${BASE}/match`, body)
  },
  outcome(readId: number, confirmed: boolean, changed: string[]) {
    return api.post<void>(`${BASE}/read/${readId}/outcome`, { confirmed, changed })
  },
}
