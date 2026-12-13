import api from './axios'

/** One spares / lube / labour line read from an Eicher dealer PDF (rev 98 test tool). Unused fields are absent. */
export interface ExtractItem {
  page?: number
  sno?: string
  code?: string
  hsnSac?: string
  gstRate?: number
  description?: string
  qty?: number
  uom?: string
  manHr?: number
  ratePerHr?: number
  /** Net unit price (tax invoice), gross (tax-invoice labour) or rate (warranty claim). */
  unitAmount?: number
  discount?: number
  handling?: number
  taxable?: number
  cgst?: number
  sgst?: number
  igst?: number
  kfc?: number
  tds?: number
  total?: number
}

export interface InvoiceExtract {
  fileName: string
  documentType: 'TAX_INVOICE' | 'WARRANTY_CLAIM' | 'AMC_CLAIM' | 'SPARES_COUNTER'
  documentLabel: string
  header: { label: string; value: string }[]
  spares: ExtractItem[]
  lube: ExtractItem[]
  labour: ExtractItem[]
  freeItems: { sno?: number; itemCode?: string; description?: string; quantity?: number }[]
  totals: { label: string; value: number }[]
  hsnSummary: { hsn: string; taxable?: number; total?: number }[]
  /** Every figure recomputed and compared with what the document prints itself. */
  checks: { name: string; ok: boolean; detail?: string }[]
  problems: string[]
  checksPassed: number
  checksTotal: number
}

/** One row of the "Saved invoices" list (rev 102). */
export interface SavedInvoiceRow {
  id: number
  documentType: InvoiceExtract['documentType']
  documentLabel: string
  fileName: string
  docNo?: string
  jobCardNo?: string
  vehicleNo?: string
  grandTotal?: number
  checksPassed: number
  checksTotal: number
  /** True when what was saved differs from what was read from the PDF. */
  edited: boolean
  savedByName?: string
  savedAt: string
}

/** `saved` is false when the same document number is already saved and the person has not confirmed yet. */
export interface SaveInvoiceResult {
  saved: boolean
  id?: number
  duplicates: SavedInvoiceRow[]
}

export interface SavedInvoiceDetail {
  row: SavedInvoiceRow
  invoice: InvoiceExtract
  read: InvoiceExtract
}

export const invoiceExtractApi = {
  /** Read a PDF and return what was found. Saves nothing on the server. */
  extract(file: File) {
    const form = new FormData()
    form.append('file', file)
    return api.post<InvoiceExtract>('/api/v1/invoice-extract', form, { headers: { 'Content-Type': 'multipart/form-data' } })
  },
  /** Re-run the checks on an edited copy. Stores nothing. */
  recheck(doc: InvoiceExtract) {
    return api.post<InvoiceExtract>('/api/v1/invoice-extract/recheck', doc)
  },
  /** Save the document as a record. `read` is the document as first read, `invoice` what is to be saved (edited or not). */
  save(read: InvoiceExtract, invoice: InvoiceExtract, confirmDuplicate: boolean) {
    return api.post<SaveInvoiceResult>('/api/v1/invoice-extract/saved', { read, invoice, confirmDuplicate })
  },
  listSaved() {
    return api.get<SavedInvoiceRow[]>('/api/v1/invoice-extract/saved')
  },
  getSaved(id: number) {
    return api.get<SavedInvoiceDetail>(`/api/v1/invoice-extract/saved/${id}`)
  },
}
