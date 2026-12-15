import api from './axios'

export interface VehicleRef {
  id: number
  vehicleNo: string
}

export interface Customer {
  id: number
  name: string
  phone: string | null
  vehicles: VehicleRef[]
  createdAt: string
  /** The last contact number saved on one of their receipts (rev 68) — prefills the Contact box. */
  lastContactPhone?: string | null
  /** rev 77 — optional, kept by the Owner in Masters → Customers (no form asks for it yet). */
  address?: string | null
  /** rev 84 — optional GST No, kept by the Owner in Masters → Customers. */
  gstNo?: string | null
}

export interface CustomerRequest {
  name: string
  phone?: string
  /** Omit to leave the saved address alone; an empty string clears it. */
  address?: string
  /** Omit to leave the saved GST No alone; an empty string clears it. */
  gstNo?: string
}

export interface JobCardSummary {
  id: number
  reference: string
  branchCode: string | null
  branchName: string | null
  categoryName: string | null
  isClaim: boolean
  businessStatusName: string | null
  dbmId: string | null
  invoiceNo: string | null
  invoiceAmount: number | null
  received: number
  balance: number
  workflowStatus: string | null
  canRecordPayment: boolean
  receiveDocumentId: number | null
  receiveDocumentSettled: boolean
  createdAt: string
}

export interface TimelineEntry {
  /** The payment date typed on the line ('yyyy-mm-dd') — what cash flow and day close use (rev 104). */
  date: string
  /** When the line was saved (UTC instant). */
  enteredAt: string
  description: string
  lineId: string
  mode: string | null
  amount: number
}

export interface CustomerHistory {
  customerId: number
  customerName: string
  phone: string | null
  vehicles: VehicleRef[]
  jobCardCount: number
  totalInvoiced: number
  totalReceived: number
  totalOutstanding: number
  jobCards: JobCardSummary[]
  timeline: TimelineEntry[]
}

/** One expense of a customer (on their job card, or linked to them directly) — fetched on demand, not part of CustomerHistory. */
export interface CustomerExpenseEntry {
  id: number
  documentNo: string | null
  /** null for an expense linked to the customer without a job card. */
  jobCardId: number | null
  jobCardReference: string | null
  /** Numbered Ooriba Receive IDs linked to the job card, newest first. */
  receiveDocumentNos: string[]
  branchCode: string | null
  categoryName: string
  receiverName: string
  amount: number
  workflowStatus: string
  date: string
}

export const customersApi = {
  search(q: string) {
    return api.get<Customer[]>('/api/v1/customers', { params: q ? { q } : undefined })
  },
  get(id: number) {
    return api.get<Customer>(`/api/v1/customers/${id}`)
  },
  /** A customer's vehicles, filtered by a vehicle-number fragment as the user types. */
  vehicles(id: number, q: string) {
    return api.get<VehicleRef[]>(`/api/v1/customers/${id}/vehicles`, { params: q ? { q } : undefined })
  },
  history(id: number) {
    return api.get<CustomerHistory>(`/api/v1/customers/${id}/history`)
  },
  expenses(id: number) {
    return api.get<CustomerExpenseEntry[]>(`/api/v1/customers/${id}/expenses`)
  },
  create(data: CustomerRequest) {
    return api.post<Customer>('/api/v1/customers', data)
  },
  /** Owner (rev 77) — every customer of the organisation, with vehicles and address. */
  master() {
    return api.get<Customer[]>('/api/v1/customers/master')
  },
  update(id: number, data: CustomerRequest) {
    return api.patch<Customer>(`/api/v1/customers/${id}`, data)
  },
}
