import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { mastersApi, type MasterRow } from '../api/masters'
import { customersApi } from '../api/customers'
import { jobCardsApi, type JobCardSearchHit } from '../api/jobCards'
import { receiptsApi, type CreateReceiptRequest, type DocumentHistoryEntry, type ReceiveDocument } from '../api/receipts'
import { card, ErrorBanner, inr, primaryBtn, ghostBtn, inputStyle, Spinner, istToday, statusText, Badge } from '../shell/ui'
import { BusinessStatusSelect } from '../shared/BusinessStatusSelect'
import { CustomerCombobox, JobCardSearch, VehicleCombobox } from '../shared/PartyPickers'
import { useVehicleOwnerCheck } from '../shared/VehicleOwnerCheck'
import AttachmentsPanel, { type LineTarget } from './AttachmentsPanel'
import { Printer, QrCode } from 'lucide-react'
import PrintReceiptModal from './PrintReceiptModal'
import UpiQrModal from './UpiQrModal'
import AutofillPanel from './AutofillPanel'
import type { AutofillChoice } from './AutofillDialog'

/** The most recent accountant question / rejection reason, for the fix-and-resubmit banner. */
function queryNote(history: DocumentHistoryEntry[]): string | null {
  for (let i = history.length - 1; i >= 0; i--) {
    const h = history[i]
    if ((h.action === 'Queried' || h.action === 'Rejected') && h.note) return h.note
  }
  return null
}

/**
 * Receive Entry (intial ui prototypes/cashier-home.html). One continuous flow: the header
 * creates/points at a job card, the lines are the settlement payments. Save Draft keeps it
 * editable with no number; Submit assigns the gap-free DAMS-Receive-ID.
 *
 * When opened with ?editDoc= (a QUERIED document) it loads that document for fix-and-resubmit.
 */

type LineRow = {
  lineNo: number | null // null = not yet saved to the server (a new row added on this page)
  transactionDate: string
  settlementModeId: number | ''
  amount: string
  bankId: number | ''
  transactionRef: string
  remark: string
}

const freshLine = (modeId: number | ''): LineRow => ({
  lineNo: null, transactionDate: istToday(), settlementModeId: modeId, amount: '', bankId: '', transactionRef: '', remark: '',
})

function apiError(err: unknown, fallback: string) {
  return (err as { response?: { data?: { message?: string } } })?.response?.data?.message ?? fallback
}

export default function NewReceiptPage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const editDocId = params.get('editDoc') ? Number(params.get('editDoc')) : null
  const prefillCustomerId = params.get('customerId') ? Number(params.get('customerId')) : null
  const clearRequested = useRef(false)

  const [categories, setCategories] = useState<MasterRow[]>([])
  const [statuses, setStatuses] = useState<MasterRow[]>([])
  const [modes, setModes] = useState<MasterRow[]>([])
  const [banks, setBanks] = useState<MasterRow[]>([])
  const [claimTypes, setClaimTypes] = useState<MasterRow[]>([])

  // header
  const [customerId, setCustomerId] = useState<number | null>(prefillCustomerId)
  const [customerName, setCustomerName] = useState('')
  const [vehicleNo, setVehicleNo] = useState('')
  const [vehicleId, setVehicleId] = useState<number | null>(null)
  const [vehicleTouched, setVehicleTouched] = useState(false)
  // Optional details (rev 68). Contact follows the picked customer's last saved number until the
  // cashier types their own, so a number prefilled for one customer never rides along to another.
  const [contactPhone, setContactPhone] = useState('')
  const [contactTouched, setContactTouched] = useState(false)
  const [chassisNo, setChassisNo] = useState('')
  // What the linked job card already has on record — shown read-only, because the server only
  // ever fills a blank one and would silently ignore an edit.
  const [jcContact, setJcContact] = useState<string | null>(null)
  const [jcChassis, setJcChassis] = useState<string | null>(null)
  // An existing job card this receipt is recorded against (rev 56) — e.g. one opened from an Expense.
  const [jcPick, setJcPick] = useState<JobCardSearchHit | null>(null)
  const [linkOpen, setLinkOpen] = useState(false)   // the "Link an existing job" picker is collapsed until asked for
  // The linked job card's own status name — it may be a retired one the Status list no longer offers (rev 65).
  const [linkedStatusName, setLinkedStatusName] = useState<string | null>(null)
  const [dbmId, setDbmId] = useState('')
  const [invoiceNo, setInvoiceNo] = useState('')
  const [invoiceAmount, setInvoiceAmount] = useState('')
  const [categoryId, setCategoryId] = useState<number | ''>('')
  const [claimTypeId, setClaimTypeId] = useState<number | ''>('')
  const [businessStatusId, setBusinessStatusId] = useState<number | ''>('')
  const [b2b, setB2b] = useState(false)
  const [gstNo, setGstNo] = useState('')

  const [lines, setLines] = useState<LineRow[]>([freshLine('')])
  const [loadedDoc, setLoadedDoc] = useState<ReceiveDocument | null>(null)
  // rev 107 — auto-fill from an invoice PDF: the file to attach on save, what was filled (to mark those boxes) and a
  // name update the cashier chose in the popup, applied only when the receipt is saved.
  const [invoicePdf, setInvoicePdf] = useState<File | null>(null)
  const [filled, setFilled] = useState<Record<string, string>>({})
  const pendingRename = useRef<{ id: number; name: string } | null>(null)

  const [changeReason, setChangeReason] = useState('')
  // rev 110 — the header exactly as it loaded, to tell whether a submitted entry's header was touched.
  const submittedHeader = useRef('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [showPrintModal, setShowPrintModal] = useState(false)
  const [upiModal, setUpiModal] = useState<{ amount: number; customerName: string; docRef?: string } | null>(null)

  // masters + optional prefill / edit-load
  useEffect(() => {
    let live = true
    Promise.all([
      mastersApi.list('receive-categories'),
      // Role-filtered: a cashier only ever sees the statuses they may set.
      mastersApi.listSelectable('receive-statuses'),
      mastersApi.list('settlement-modes'),
      mastersApi.list('banks'),
      mastersApi.list('claim-types'),
    ])
      .then(([c, s, m, bk, ct]) => {
        if (!live) return
        setCategories(c.data.filter((x) => x.active))
        setStatuses(s.data.filter((x) => x.active))
        setModes(m.data.filter((x) => x.active))
        setBanks(bk.data.filter((x) => x.active))
        setClaimTypes(ct.data.filter((x) => x.active))
        const firstMode = m.data.find((x) => x.active)?.id ?? ''
        setLines((prev) => prev.map((l) => (l.settlementModeId === '' ? { ...l, settlementModeId: firstMode } : l)))
        if (!editDocId) {
          setCategoryId(c.data.find((x) => x.active)?.id ?? '')
          setBusinessStatusId(s.data.find((x) => x.active)?.id ?? '')
        }
      })
      .catch((e) => live && setError(apiError(e, 'Could not load the form options.')))
    return () => {
      live = false
    }
  }, [editDocId])

  useEffect(() => {
    if (prefillCustomerId && !editDocId) {
      customersApi.get(prefillCustomerId)
        .then(({ data }) => {
          if (clearRequested.current) return
          setCustomerName(data.name)
          setVehicleNo(data.vehicles[0]?.vehicleNo ?? '')
          setContactPhone(data.lastContactPhone ?? data.phone ?? '')
          if (data.gstNo) { setB2b(true); setGstNo(data.gstNo) }
          setNotice(`New receipt for ${data.name} — customer pre-filled from their record.`)
        })
        .catch(() => {})
    }
  }, [prefillCustomerId, editDocId])

  useEffect(() => {
    if (!editDocId) return
    if (loadedDoc?.id === editDocId) return
    receiptsApi.get(editDocId)
      .then(({ data }) => {
        setLoadedDoc(data)
        setCustomerId(data.customerId)
        setCustomerName(data.customerName ?? '')
        setVehicleNo(data.vehicleNo ?? '')
        setContactPhone(data.contactPhone ?? '')
        setChassisNo(data.chassisNo ?? '')
        setContactTouched(true)   // the saved value is the cashier's own — never overwrite it with a prefill
        setDbmId(data.dbmId ?? '')
        setInvoiceNo(data.invoiceNo ?? '')
        setInvoiceAmount(data.invoiceAmount != null ? String(data.invoiceAmount) : '')
        setCategoryId(data.categoryId)
        setClaimTypeId(data.claimTypeId ?? '')
        setBusinessStatusId(data.businessStatusId)
        setB2b(data.b2b)
        setGstNo(data.gstNo ?? '')
        setLines(
          data.lines.length
            ? data.lines.map((l) => ({
                lineNo: l.lineNo,
                transactionDate: l.transactionDate,
                settlementModeId: l.settlementModeId,
                amount: String(l.amount),
                bankId: l.bankId ?? '',
                transactionRef: l.transactionRef ?? '',
                remark: l.remark ?? '',
              }))
            : [freshLine('')],
        )
        setNotice(
          data.workflowStatus === 'QUERIED'
            ? `This entry was queried — fix it and resubmit. ${data.documentNo ?? ''}`
            : `Editing ${data.documentNo ?? 'draft'}.`,
        )
      })
      .catch((e) => setError(apiError(e, 'Could not load this document.')))
  }, [editDocId, loadedDoc?.id])

  const totalReceived = useMemo(
    () => lines.reduce((a, l) => a + (Number(l.amount) || 0), 0),
    [lines],
  )
  const pending = useMemo(() => {
    const inv = Number(invoiceAmount) || 0
    return inv ? Math.max(0, inv - totalReceived) : 0
  }, [invoiceAmount, totalReceived])

  // Documents can be tagged to the whole receipt or to one saved settlement line.
  const attachLineTargets: LineTarget[] = useMemo(
    () => (loadedDoc?.lines ?? []).map((l, i) => ({
      lineNo: l.lineNo,
      label: `Line ${i + 1} · ${modes.find((m) => m.id === l.settlementModeId)?.name ?? 'payment'} · ${inr(l.amount)}`,
    })),
    [loadedDoc, modes],
  )
  // rev 72: frozen only once approved or rejected. "Settled" (fully paid) is still in review, and a
  // queried receipt must be able to take the bill it was queried for.
  const attachFrozen = loadedDoc != null
    && (loadedDoc.workflowStatus === 'APPROVED' || loadedDoc.workflowStatus === 'REJECTED')

  const modeById = (id: number | '') => modes.find((m) => m.id === id)

  /** With an existing job card linked, its own category / status / invoice / claim fields are the truth. */
  const jcLinked = jcPick != null
  const contactLocked = jcLinked && !!jcContact
  const chassisLocked = jcLinked && !!jcChassis

  async function pickJobCard(hit: JobCardSearchHit | null) {
    setJcPick(hit)
    if (!hit) { setLinkedStatusName(null); setJcContact(null); setJcChassis(null); return }
    setError('')
    try {
      const { data: j } = await jobCardsApi.get(hit.id)
      setLinkedStatusName(j.businessStatusName)
      setCustomerId(j.customerId)
      setCustomerName(j.customerName ?? '')
      setVehicleId(j.vehicleId)
      setVehicleNo(j.vehicleNo ?? '')
      setContactPhone(j.contactPhone ?? '')
      setChassisNo(j.chassisNo ?? '')
      setJcContact(j.contactPhone)
      setJcChassis(j.chassisNo)
      setContactTouched(true)
      setDbmId(j.dbmId ?? '')
      setInvoiceNo(j.invoiceNo ?? '')
      setInvoiceAmount(j.invoiceAmount != null ? String(j.invoiceAmount) : '')
      setCategoryId(j.categoryId)
      setClaimTypeId(j.claimTypeId ?? '')
      setBusinessStatusId(j.businessStatusId)
      setB2b(j.b2b)
      setGstNo(j.gstNo ?? '')
      if (j.customerId == null) {
        setNotice(`${j.reference} has no customer yet — pick or type the customer below to link it.`)
      }
    } catch (e) {
      setJcPick(null)
      setError(apiError(e, 'Could not load that job card.'))
    }
  }

  function setLine(i: number, patch: Partial<LineRow>) {
    setLines((prev) => prev.map((l, idx) => (idx === i ? { ...l, ...patch } : l)))
  }
  function addLine() {
    setLines((prev) => [...prev, freshLine(modes.find((m) => m.active)?.id ?? '')])
  }
  function removeLine(i: number) {
    setLines((prev) => (prev.length > 1 ? prev.filter((_, idx) => idx !== i) : [freshLine('')]))
  }

  function clearForm() {
    if (editDocId || loadedDoc || busy) return
    clearRequested.current = true
    setCustomerId(null)
    setCustomerName('')
    setVehicleNo('')
    setVehicleId(null)
    setVehicleTouched(false)
    setContactPhone('')
    setContactTouched(false)
    setChassisNo('')
    setJcContact(null)
    setJcChassis(null)
    setJcPick(null)
    setLinkOpen(false)
    setLinkedStatusName(null)
    setDbmId('')
    setInvoiceNo('')
    setInvoiceAmount('')
    setCategoryId(categories[0]?.id ?? '')
    setClaimTypeId('')
    setBusinessStatusId(statuses[0]?.id ?? '')
    setB2b(false)
    setGstNo('')
    setLines([freshLine(modes.find((m) => m.active)?.id ?? '')])
    setError('')
    setNotice('')
    setInvoicePdf(null)
    setFilled({})
    pendingRename.current = null
  }

  /** Fill the form from what the cashier confirmed in the popup. Payment rows are never touched. */
  async function applyAutofill(choice: AutofillChoice, file: File) {
    const v = choice.values
    setInvoicePdf(file)
    setError('')
    pendingRename.current = null
    if (choice.jobCard) {
      setLinkOpen(true)
      await pickJobCard(choice.jobCard)
      if (choice.jobCard.customerId != null) { setFilled({}); return }
    } else if (jcPick) {
      await pickJobCard(null)
    }

    const marks: Record<string, string> = {}
    // A value from the popup replaces what is in the box; a blank one only clears a box filled by an earlier PDF.
    const put = (key: string, value: string, set: (x: string) => void) => {
      if (value) { set(value); marks[key] = value } else if (filled[key] !== undefined) set('')
    }
    const { id, name, rename } = choice.customer
    setCustomerId(id)
    setCustomerName(name)
    if (name) marks.customerName = name
    if (id != null && rename) pendingRename.current = { id, name }
    if (choice.jobCard?.vehicleId == null) {   // a linked job's own vehicle stays
      setVehicleId(choice.vehicleId)
      setVehicleNo(v.vehicleNo)
      setVehicleTouched(true)
      if (v.vehicleNo) marks.vehicleNo = v.vehicleNo
    }

    // The customer on record supplies the contact and GST number the invoice does not print.
    let record: { phone: string | null; lastContactPhone?: string | null; gstNo?: string | null } | null = null
    if (id != null && (!v.phone || !v.gstNo)) record = await customersApi.get(id).then((r) => r.data).catch(() => null)
    const phone = v.phone || record?.lastContactPhone || record?.phone || ''
    setContactPhone(phone)
    setContactTouched(phone !== '')
    if (phone) marks.phone = phone
    if (!choice.jobCard) {
      put('chassisNo', v.chassisNo, setChassisNo)
      put('dbmId', v.jobCardNo, setDbmId)
      put('invoiceNo', v.invoiceNo, setInvoiceNo)
      put('invoiceAmount', v.invoiceAmount, setInvoiceAmount)
      const gst = v.gstNo || record?.gstNo || ''
      if (gst) { setB2b(true); setGstNo(gst); marks.gstNo = gst } else if (filled.gstNo !== undefined) { setB2b(false); setGstNo('') }
      if (v.claimTypeId !== '') { changeClaimType(v.claimTypeId); marks.claimTypeId = String(v.claimTypeId) }
      else if (filled.claimTypeId !== undefined) changeClaimType('')
    }
    setFilled(marks)
    setNotice('Filled from the invoice. Check the marked boxes, then enter the payment.')
  }

  const fromPdf = (key: string, current: string | number) => filled[key] !== undefined && filled[key] === String(current)

  /** The name update chosen in the popup — only if that customer and name are still on the form. */
  async function applyRename() {
    const r = pendingRename.current
    if (!r || customerId !== r.id || customerName !== r.name) return
    const { data: current } = await customersApi.get(r.id)
    await customersApi.update(r.id, { name: r.name, phone: current.phone ?? undefined })
    pendingRename.current = null
  }

  /** Attach the invoice PDF to the saved receipt. False when the upload failed (the receipt is saved either way). */
  async function attachInvoice(docId: number): Promise<boolean> {
    if (!invoicePdf) return true
    try {
      await receiptsApi.attachToDocument(docId, invoicePdf, 'Invoice')
      setInvoicePdf(null)
      return true
    } catch {
      return false
    }
  }

  const NOT_ATTACHED = 'The receipt is saved, but the invoice PDF could not be attached. Add it under Documents.'

  // A Warranty/AMC/CGW claim may have nothing collected from the customer at all — the
  // OEM covers it, and the real figure is only known at Close Claim time — so a claim
  // line may be entered at ₹0. A plain (non-claim) line must still be > 0.
  const isClaim = claimTypeId !== ''

  // rev 87 — a customer with a GST No on file fills the GST# box and makes the receipt B2B, like their phone number.
  function applyCustomerGst(c: { gstNo?: string | null } | null | undefined) {
    if (jcLinked || !c?.gstNo) return
    setB2b(true)
    setGstNo(c.gstNo)
  }

  // rev 87 — picking a Claim Type moves the status to "Awaiting Claim"; going back to "Not a claim" puts back the
  // status the cashier had before (only if it is still on Awaiting Claim — a status they picked themselves stays).
  const awaitingClaimId = statuses.find((x) => x.active && x.name.trim().toLowerCase() === 'awaiting claim')?.id ?? null
  const statusBeforeClaim = useRef<number | ''>('')
  function changeClaimType(next: number | '') {
    if (next !== '' && claimTypeId === '' && awaitingClaimId != null) {
      statusBeforeClaim.current = businessStatusId
      setBusinessStatusId(awaitingClaimId)
    } else if (next === '' && claimTypeId !== '' && businessStatusId === awaitingClaimId && statusBeforeClaim.current !== '') {
      setBusinessStatusId(statusBeforeClaim.current)
      statusBeforeClaim.current = ''
    }
    setClaimTypeId(next)
  }

  function lineHasAmount(l: LineRow) {
    if (l.amount === '') return false
    const n = Number(l.amount)
    return isClaim ? n >= 0 : n > 0
  }

  function buildLines() {
    return lines
      .filter((l) => lineHasAmount(l) && l.settlementModeId !== '')
      .map((l) => ({
        transactionDate: l.transactionDate,
        settlementModeId: Number(l.settlementModeId),
        amount: Number(l.amount),
        bankId: l.bankId === '' ? null : Number(l.bankId),
        transactionRef: l.transactionRef || undefined,
        remark: l.remark || undefined,
      }))
  }

  function validate(requireLine: boolean): string | null {
    if (!editDocId && !customerId && !customerName.trim()) return 'Customer name is required'
    if (b2b && !gstNo.trim()) return 'GST# is mandatory for B2B'
    if (categoryId === '' || businessStatusId === '') return 'Category and status are required'
    if (requireLine && buildLines().length === 0) return 'Add at least one settlement row with an amount'
    for (const l of lines) {
      if (l.amount !== '' && !(isClaim ? Number(l.amount) >= 0 : Number(l.amount) > 0)) {
        return isClaim ? 'Line amount cannot be negative' : 'Line amount must be greater than 0'
      }
      if (lineHasAmount(l)) {
        if (l.settlementModeId === '') return 'Select a settlement mode for each payment row with an amount'
        const m = modeById(l.settlementModeId)
        if (m?.requiresBank && l.bankId === '') return `${m.name} needs a bank`
      }
    }
    return null
  }

  const { check: checkOwner, dialog: ownerDialog } = useVehicleOwnerCheck()

  /**
   * rev 70 — at save/submit only: if the typed vehicle number is on record under a different
   * customer, ask which is right instead of letting the server switch silently. Returns the body
   * fields to override, or null when the cashier cancelled.
   */
  async function resolveOwner(): Promise<Partial<CreateReceiptRequest> | null> {
    if (jcPick?.customerId != null) return {} // the linked job card already fixes the customer
    const out = await checkOwner({ customerId, customerName, vehicleId, vehicleNo })
    if (out === 'cancel') return null
    if (out == null) return {}
    setCustomerId(out.customerId)
    setCustomerName(out.customerName)
    setVehicleId(out.vehicleId)
    return {
      customerId: out.customerId, customerName: undefined, customerPhone: undefined,
      vehicleId: out.vehicleId, vehicleNo: undefined,
    }
  }

  function buildBody(submit: boolean): CreateReceiptRequest {
    return {
      // Linking an existing job card: the customer is only sent when that card has none yet
      // (the server then attaches it, once).
      jobCardId: jcPick?.id,
      customerId: customerId ?? undefined,
      customerName: customerId ? undefined : customerName.trim(),
      // A brand-new customer also gets this as their saved phone; an existing customer's is never rewritten.
      customerPhone: customerId ? undefined : contactPhone.trim() || undefined,
      contactPhone: contactPhone.trim() || undefined,
      chassisNo: chassisNo.trim() || undefined,
      vehicleId: vehicleId ?? undefined,
      vehicleNo: vehicleId == null ? vehicleNo.trim() || undefined : undefined,
      dbmId: dbmId.trim() || undefined,
      invoiceNo: invoiceNo.trim() || undefined,
      invoiceAmount: invoiceAmount ? Number(invoiceAmount) : undefined,
      b2b,
      gstNo: b2b ? gstNo.trim() : undefined,
      categoryId: Number(categoryId),
      claimTypeId: claimTypeId === '' ? undefined : Number(claimTypeId),
      businessStatusId: Number(businessStatusId),
      lines: buildLines(),
      submit,
    }
  }

  async function saveNew(submit: boolean) {
    const problem = validate(submit)
    if (problem) {
      setError(problem)
      return
    }
    setBusy(true)
    setError('')
    try {
      const owner = await resolveOwner()
      if (!owner) return
      await applyRename()
      const { data } = await receiptsApi.create({ ...buildBody(submit), ...owner })
      const attached = await attachInvoice(data.id)
      if (submit) {
        finish(true, data, attached ? '' : ' — the invoice PDF was not attached, add it from My Entries')
      } else {
        setLoadedDoc(data)
        if (data.lines.length) {
          setLines(
            data.lines.map((l) => ({
              lineNo: l.lineNo,
              transactionDate: l.transactionDate,
              settlementModeId: l.settlementModeId,
              amount: String(l.amount),
              bankId: l.bankId ?? '',
              transactionRef: l.transactionRef ?? '',
              remark: l.remark ?? '',
            }))
          )
        }
        setNotice(`Saved as draft ${data.documentNo ?? `#${data.id}`}. Add documents below, then Submit when ready.`)
        if (!attached) setError(NOT_ATTACHED)
        navigate(`/app/new-receipt?editDoc=${data.id}`, { replace: true })
      }
    } catch (e) {
      setError(apiError(e, 'Could not save the receipt.'))
    } finally {
      setBusy(false)
    }
  }

  /**
   * Save the form as a draft so the Documents panel has an id to attach to. Returns the new
   * receipt id, or null if it could not be saved (validation, server error) — the error is
   * already shown. Used only by AttachmentsPanel; a normal Save Draft still navigates home.
   */
  async function ensureDraft(): Promise<number | null> {
    if (loadedDoc) return loadedDoc.id
    const problem = validate(false)
    if (problem) {
      setError(problem)
      return null
    }
    setBusy(true)
    setError('')
    try {
      const owner = await resolveOwner()
      if (!owner) return null
      await applyRename()
      const { data } = await receiptsApi.create({ ...buildBody(false), ...owner })
      if (!(await attachInvoice(data.id))) setError(NOT_ATTACHED)
      setLoadedDoc(data)
      if (data.lines.length) {
        setLines(
          data.lines.map((l) => ({
            lineNo: l.lineNo,
            transactionDate: l.transactionDate,
            settlementModeId: l.settlementModeId,
            amount: String(l.amount),
            bankId: l.bankId ?? '',
            transactionRef: l.transactionRef ?? '',
            remark: l.remark ?? '',
          }))
        )
      }
      setNotice(`Saved as draft ${data.documentNo ?? `#${data.id}`}. Add documents below, then Submit when ready.`)
      navigate(`/app/new-receipt?editDoc=${data.id}`, { replace: true })
      return data.id
    } catch (e) {
      setError(apiError(e, 'Could not save the draft.'))
      return null
    } finally {
      setBusy(false)
    }
  }

  /**
   * Reconcile the on-screen rows against the server for an already-saved document — by
   * lineNo, never by array position, so rows added or removed on this visit don't get
   * silently dropped or matched to the wrong existing line.
   *
   * Editing or removing an *existing* line is only allowed while the document is a draft
   * or queried (the backend's requireEditableLines) — once it's VERIFIED/APPROVED those
   * calls are guaranteed to fail, and doing so here would let a spurious "settlement
   * lines can only be edited…" error mask a header patch that already succeeded (e.g. a
   * Category change). So on a non-editable document we skip the update/delete calls
   * entirely — nothing here was going to be a legal edit anyway. Adding a brand-new line
   * ("Add Payment") stays allowed regardless of status; the server reopens the document
   * for re-review when that happens.
   */
  async function syncLines(docId: number) {
    if (!loadedDoc) return
    const existingByLineNo = new Map(loadedDoc.lines.map((l) => [l.lineNo, l]))
    const keptLineNos = new Set<number>()

    for (const current of lines) {
      if (current.lineNo != null) {
        keptLineNos.add(current.lineNo)
        const existing = existingByLineNo.get(current.lineNo)
        if (linesEditable && existing && (
          Number(current.amount) !== existing.amount ||
          Number(current.settlementModeId) !== existing.settlementModeId ||
          (current.bankId === '' ? null : Number(current.bankId)) !== existing.bankId ||
          (current.transactionRef || null) !== existing.transactionRef ||
          (current.remark || null) !== existing.remark ||
          current.transactionDate !== existing.transactionDate
        )) {
          await receiptsApi.updateLine(docId, current.lineNo, {
            transactionDate: current.transactionDate,
            settlementModeId: Number(current.settlementModeId),
            amount: Number(current.amount),
            bankId: current.bankId === '' ? null : Number(current.bankId),
            transactionRef: current.transactionRef || undefined,
            remark: current.remark || undefined,
          })
        }
      } else if (lineHasAmount(current) && current.settlementModeId !== '') {
        // A row added on this visit — never sent to the server before. Always allowed
        // (this is "Add Payment"), even once the document is verified/approved.
        await receiptsApi.addLine(docId, {
          transactionDate: current.transactionDate,
          settlementModeId: Number(current.settlementModeId),
          amount: Number(current.amount),
          bankId: current.bankId === '' ? null : Number(current.bankId),
          transactionRef: current.transactionRef || undefined,
          remark: current.remark || undefined,
        })
      }
    }

    if (linesEditable) {
      for (const existing of loadedDoc.lines) {
        if (!keptLineNos.has(existing.lineNo)) {
          await receiptsApi.deleteLine(docId, existing.lineNo)
        }
      }
    }
  }

  function headerPayload() {
    return {
      invoiceNo: invoiceNo.trim(),
      invoiceAmount: invoiceAmount ? Number(invoiceAmount) : undefined,
      clearInvoiceAmount: invoiceAmount ? false : true,
      vehicleNo: vehicleNo.trim(),
      contactPhone: contactPhone.trim(),
      chassisNo: chassisNo.trim(),
      dbmId: dbmId.trim(),
      b2b,
      gstNo: b2b ? gstNo.trim() : '',
      categoryId: Number(categoryId),
      // 0 clears the claim type; JobCardPatchRequest treats 0 as "not a claim".
      claimTypeId: claimTypeId === '' ? 0 : Number(claimTypeId),
      businessStatusId: Number(businessStatusId),
    }
  }

  async function patchHeader() {
    if (!loadedDoc) return
    await jobCardsApi.patch(loadedDoc.jobCardId, headerPayload())
  }

  /** rev 110 — the existing rows that differ from what was submitted, and the ones taken out. */
  function submittedChanges() {
    if (!loadedDoc) return { changed: [], added: [], removedLineNos: [] as number[] }
    const before = new Map(loadedDoc.lines.map((l) => [l.lineNo, l]))
    const changed = lines.filter((c) => {
      const e = c.lineNo == null ? undefined : before.get(c.lineNo)
      return e != null && (
        Number(c.amount) !== e.amount ||
        Number(c.settlementModeId) !== e.settlementModeId ||
        (c.bankId === '' ? null : Number(c.bankId)) !== e.bankId ||
        (c.transactionRef || null) !== e.transactionRef ||
        (c.remark || null) !== e.remark ||
        c.transactionDate !== e.transactionDate
      )
    })
    const added = lines.filter((c) => c.lineNo == null && lineHasAmount(c) && c.settlementModeId !== '')
    const kept = new Set(lines.map((c) => c.lineNo))
    return { changed, added, removedLineNos: loadedDoc.lines.map((l) => l.lineNo).filter((n) => !kept.has(n)) }
  }

  async function reviseSubmitted() {
    if (!loadedDoc) return
    const problem = validate(true)
    if (problem) {
      setError(problem)
      return
    }
    if (!changeReason.trim()) {
      setError('Say why you are changing it')
      return
    }
    setBusy(true)
    setError('')
    try {
      const { changed, added, removedLineNos } = submittedChanges()
      const { data } = await receiptsApi.revise(loadedDoc.id, {
        reason: changeReason.trim(),
        header: headerChanged ? headerPayload() : undefined,
        removedLineNos,
        lines: [...changed, ...added].map((c) => ({
          lineNo: c.lineNo ?? null,
          transactionDate: c.transactionDate,
          settlementModeId: Number(c.settlementModeId),
          amount: Number(c.amount),
          bankId: c.bankId === '' ? null : Number(c.bankId),
          transactionRef: c.transactionRef || undefined,
          remark: c.remark || undefined,
        })),
      })
      finish(true, data)
    } catch (e) {
      setError(apiError(e, 'Could not resubmit.'))
    } finally {
      setBusy(false)
    }
  }

  async function resubmitEdited() {
    if (!loadedDoc) return
    const problem = validate(true)
    if (problem) {
      setError(problem)
      return
    }
    setBusy(true)
    setError('')
    try {
      await patchHeader()
      await syncLines(loadedDoc.id)
      const { data } = await receiptsApi.resubmit(loadedDoc.id)
      finish(true, data)
    } catch (e) {
      setError(apiError(e, 'Could not resubmit.'))
    } finally {
      setBusy(false)
    }
  }

  async function submitDraft() {
    if (!loadedDoc) return
    const problem = validate(true)
    if (problem) {
      setError(problem)
      return
    }
    setBusy(true)
    setError('')
    try {
      await patchHeader()
      await syncLines(loadedDoc.id)
      const { data } = await receiptsApi.submit(loadedDoc.id)
      finish(true, data)
    } catch (e) {
      setError(apiError(e, 'Could not submit.'))
    } finally {
      setBusy(false)
    }
  }

  async function saveDraftExisting() {
    if (!loadedDoc) return
    const problem = validate(false)
    if (problem) {
      setError(problem)
      return
    }
    setBusy(true)
    setError('')
    try {
      await patchHeader()
      await syncLines(loadedDoc.id)
      const { data } = await receiptsApi.get(loadedDoc.id)
      setLoadedDoc(data)
      setLines(
        data.lines.length
          ? data.lines.map((l) => ({
              lineNo: l.lineNo,
              transactionDate: l.transactionDate,
              settlementModeId: l.settlementModeId,
              amount: String(l.amount),
              bankId: l.bankId ?? '',
              transactionRef: l.transactionRef ?? '',
              remark: l.remark ?? '',
            }))
          : [freshLine('')],
      )
      setNotice(data.workflowStatus === 'DRAFT'
        ? `Draft ${data.documentNo ?? `#${data.id}`} saved successfully. Continue editing, attach documents, or Submit when ready.`
        : `${data.documentNo ?? `#${data.id}`} saved.`)
    } catch (e) {
      setError(apiError(e, 'Could not save draft.'))
    } finally {
      setBusy(false)
    }
  }

  function finish(submitted: boolean, doc: ReceiveDocument, warning = '') {
    const ref = doc.documentNo ?? `draft #${doc.id}`
    navigate(`/app?flash=${encodeURIComponent((submitted ? `${ref} submitted for checking` : `${ref} saved as draft`) + warning)}`)
  }

  const isQueried = loadedDoc?.workflowStatus === 'QUERIED'
  const inEditMode = editDocId != null
  // Once VERIFIED/APPROVED (or SUBMITTED again after a reopen), the accountant/FM has
  // already checked what's on record — an existing line stays locked for the cashier.
  // A brand-new row (lineNo == null) is always addable; the server reopens the document
  // for re-review when that happens (see ReceiveDocumentService.addLine).
  // rev 110 — submitted but not verified: still the cashier's to correct, with a reason.
  const revising = loadedDoc?.workflowStatus === 'SUBMITTED'
  const linesEditable = !loadedDoc || loadedDoc.workflowStatus === 'DRAFT' || loadedDoc.workflowStatus === 'QUERIED' || revising

  useEffect(() => {
    submittedHeader.current = loadedDoc ? JSON.stringify(headerPayload()) : ''
    setChangeReason('')
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only when a document (re)loads
  }, [loadedDoc])

  // Adding a new row is a plain Save; touching what was already submitted needs a reason and a resubmit.
  const headerChanged = revising && submittedHeader.current !== ''
    && JSON.stringify(headerPayload()) !== submittedHeader.current
  const edits = revising ? submittedChanges() : null
  const mustResubmit = headerChanged || (edits != null && (edits.changed.length > 0 || edits.removedLineNos.length > 0))

  return (
    <div style={{ maxWidth: 900, margin: '0 auto' }}>
      <button
        type="button"
        onClick={() => navigate(-1)}
        style={{ background: 'none', border: 'none', color: 'var(--navy)', fontSize: '0.82rem', fontWeight: 600, cursor: 'pointer', padding: '4px 0', marginBottom: 12 }}
      >
        ← Back
      </button>

      {notice && (
        <div className="dams-anim-notice" style={{
          background: 'var(--navy3)', border: '1px solid #C9D8F2', color: 'var(--navy)',
          borderRadius: 9, padding: '10px 14px', fontSize: '0.82rem', marginBottom: 14,
        }}>
          {notice}
        </div>
      )}
      <ErrorBanner message={error} />

      {loadedDoc?.workflowStatus === 'QUERIED' && queryNote(loadedDoc.history) && (
        <div style={{ background: 'var(--amber-bg)', border: '1px solid #EAD3AE', color: 'var(--amber)', borderRadius: 8, padding: '10px 13px', fontSize: '0.82rem', marginBottom: 12 }}>
          <strong>Query from the accountant:</strong> {queryNote(loadedDoc.history)}
        </div>
      )}

      {!inEditMode && !loadedDoc && (
        <AutofillPanel claimTypes={claimTypes} attached={invoicePdf} onFill={applyAutofill} onKeep={setInvoicePdf} />
      )}

      <section style={{ ...card, padding: 0, marginTop: 12 }}>
        <div style={{ padding: '14px 18px', borderBottom: '1px solid var(--line)', display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <h3 style={{ fontSize: '0.94rem', fontWeight: 700 }}>Receive Entry</h3>
          <span style={{ fontSize: '0.76rem', color: 'var(--muted)' }}>customer receipt — one record per job / cause</span>
          <span style={{ flex: 1 }} />
          <label htmlFor="receive-document-number" style={{ display: 'flex', alignItems: 'center', gap: 7, fontSize: '0.76rem', fontWeight: 600, color: 'var(--muted)', whiteSpace: 'nowrap' }}>
            DAMS-Receive-ID
            <input
              id="receive-document-number"
              readOnly
              value={loadedDoc?.documentNo ?? 'assigned on submit'}
              style={{ ...inputStyle, width: 190, background: 'var(--bg)', color: 'var(--muted)', fontFamily: 'Consolas, monospace' }}
            />
          </label>
          <button
            type="button"
            onClick={clearForm}
            disabled={Boolean(editDocId || loadedDoc || busy)}
            style={{ ...ghostBtn, minHeight: 32, padding: '4px 10px', fontSize: '0.78rem' }}
          >
            Clear
          </button>
          {loadedDoc?.documentNo && (
            <button
              type="button"
              onClick={() => setShowPrintModal(true)}
              style={{ ...ghostBtn, display: 'inline-flex', alignItems: 'center', gap: 6, minHeight: 32, padding: '4px 10px', fontSize: '0.78rem' }}
            >
              <Printer size={15} />
              <span>Print Receipt</span>
            </button>
          )}
          <span style={{
            fontSize: '0.68rem', fontWeight: 700, textTransform: 'uppercase', letterSpacing: '0.03em',
            padding: '2px 9px', borderRadius: 999,
            background: loadedDoc?.workflowStatus === 'QUERIED' ? 'var(--amber-bg)' : 'var(--gray-bg)',
            color: loadedDoc?.workflowStatus === 'QUERIED' ? 'var(--amber)' : 'var(--gray)',
          }}>
            {statusText(loadedDoc?.workflowStatus ?? 'DRAFT')}
          </span>
          {loadedDoc?.settled && loadedDoc.workflowStatus !== 'REJECTED' && <Badge tone="blue">Fully paid</Badge>}
        </div>

        <div style={{ padding: '16px 18px' }}>
          <div className="grid grid-cols-1 md:grid-cols-2 gap-y-0 gap-x-8">
            {/* left column */}
            <div>
              {/* rev 64 — linking an existing job card fills and locks its customer, vehicle, and job fields. */}
              {!inEditMode && !jcPick && !linkOpen && (
                <button type="button" onClick={() => setLinkOpen(true)}
                  style={{ background: 'none', border: 'none', padding: '6px 0 10px', color: 'var(--navy2)', fontSize: '0.8rem', fontWeight: 600, cursor: 'pointer' }}>
                  ＋ Link an existing job (optional)
                </button>
              )}
              {!inEditMode && (jcPick || linkOpen) && (
                <Row label="Existing job">
                  <div>
                    <JobCardSearch
                      selected={jcPick}
                      customerId={customerId}
                      onPick={pickJobCard}
                      partyFirst
                      placeholder="Search by customer, vehicle no, Job Card / DBM or invoice"
                    />
                    {!jcPick && (
                      <div style={{ fontSize: '0.72rem', color: 'var(--muted)', marginTop: 4 }}>
                        Only to attach this receipt to a job that already exists (for example one opened from an expense).
                        Leave it closed to open a new job.{' '}
                        <button type="button" onClick={() => setLinkOpen(false)}
                          style={{ background: 'none', border: 'none', padding: 0, color: 'var(--navy2)', fontSize: '0.72rem', fontWeight: 600, cursor: 'pointer' }}>
                          Hide
                        </button>
                      </div>
                    )}
                  </div>
                </Row>
              )}
              <Row label="Customer Name" req filled={fromPdf('customerName', customerName)}>
                <CustomerCombobox
                  name={customerName}
                  customerId={customerId}
                  locked={(customerId != null && inEditMode) || jcPick?.customerId != null}
                  onChange={(name, id, picked) => {
                    setCustomerName(name)
                    if (id !== customerId) { setVehicleId(null); if (id != null) setVehicleNo('') }
                    setCustomerId(id)
                    // A pick fills their last saved contact; a typed new name clears it — never a stale number.
                    if (!contactTouched && !contactLocked) {
                      setContactPhone(picked ? (picked.lastContactPhone ?? picked.phone ?? '') : '')
                    }
                    applyCustomerGst(picked)
                  }}
                />
              </Row>
              <Row label="Contact" filled={fromPdf('phone', contactPhone)}>
                <input
                  aria-label="Contact number"
                  type="tel"
                  inputMode="tel"
                  maxLength={32}
                  autoComplete="off"
                  value={contactPhone}
                  disabled={contactLocked}
                  title={contactLocked ? 'Already recorded on the linked job card' : undefined}
                  placeholder="Optional — phone number"
                  onChange={(e) => { setContactPhone(e.target.value); setContactTouched(true) }}
                  style={inputStyle}
                />
              </Row>
              <Row label="Vehicle #" filled={fromPdf('vehicleNo', vehicleNo)}>
                <VehicleCombobox
                  vehicleNo={vehicleNo}
                  vehicleId={vehicleId}
                  customerId={customerId}
                  locked={jcPick?.vehicleId != null}
                  suppressHint={inEditMode && !vehicleTouched}
                  onChange={(no, id) => { setVehicleNo(no); setVehicleId(id); setVehicleTouched(true) }}
                  onOwnerFound={(v) => {
                    setCustomerId(v.customerId)
                    setCustomerName(v.customerName ?? '')
                    if (!contactTouched && !contactLocked) {
                      customersApi.get(v.customerId)
                        .then(({ data }) => setContactPhone(data.lastContactPhone ?? data.phone ?? ''))
                        .catch(() => {})
                    }
                    customersApi.get(v.customerId).then(({ data }) => applyCustomerGst(data)).catch(() => {})
                  }}
                />
              </Row>
              <Row label="Chassis #" filled={fromPdf('chassisNo', chassisNo)}>
                <input
                  aria-label="Chassis number"
                  maxLength={40}
                  autoComplete="off"
                  value={chassisNo}
                  disabled={chassisLocked}
                  title={chassisLocked ? 'Already recorded on the linked job card' : undefined}
                  placeholder="Optional"
                  onChange={(e) => setChassisNo(e.target.value.toUpperCase())}
                  style={inputStyle}
                />
              </Row>
              <Row label="Job ID / PO / SO" filled={fromPdf('dbmId', dbmId)}>
                <input value={dbmId} disabled={jcLinked} onChange={(e) => setDbmId(e.target.value)} placeholder="4009941587" style={inputStyle} />
              </Row>
              <Row label="Customer Type">
                <div style={{ display: 'flex', border: '1.5px solid var(--line)', borderRadius: 7, overflow: 'hidden', width: 'fit-content' }}>
                  {(['B2C', 'B2B'] as const).map((t) => {
                    const on = (t === 'B2B') === b2b
                    return (
                      <button
                        key={t}
                        type="button"
                        disabled={jcLinked}
                        onClick={() => setB2b(t === 'B2B')}
                        style={{
                          border: 'none', padding: '6px 16px', fontSize: '0.8rem', fontWeight: 600,
                          background: on ? 'var(--navy2)' : 'var(--surface)', color: on ? '#fff' : 'var(--muted)', cursor: 'pointer',
                        }}
                      >
                        {t}
                      </button>
                    )
                  })}
                </div>
              </Row>
              {b2b && (
                <Row label="GST#" req filled={fromPdf('gstNo', gstNo)}>
                  <input value={gstNo} disabled={jcLinked} onChange={(e) => setGstNo(e.target.value)} placeholder="21ABCDE1234F1Z5" style={inputStyle} />
                </Row>
              )}
            </div>

            {/* right column */}
            <div>
              <Row label="Pending Amount">
                <span style={{ fontWeight: 700, fontVariantNumeric: 'tabular-nums', color: pending > 0 ? 'var(--amber)' : 'var(--faint)' }}>
                  {invoiceAmount ? inr(pending) : 'Zero (no invoice yet)'}
                </span>
              </Row>
              <Row label="Claim Type" filled={fromPdf('claimTypeId', claimTypeId)}>
                <select value={claimTypeId} disabled={jcLinked} onChange={(e) => changeClaimType(e.target.value === '' ? '' : Number(e.target.value))} style={inputStyle}>
                  <option value="">— Not a claim —</option>
                  {claimTypes.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                </select>
              </Row>
              <Row label="Transaction Type">
                <select value={categoryId} disabled={jcLinked} onChange={(e) => setCategoryId(Number(e.target.value))} style={inputStyle}>
                  {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                </select>
              </Row>
              <Row label="Status">
                <BusinessStatusSelect
                  statuses={statuses}
                  value={businessStatusId}
                  onChange={setBusinessStatusId}
                  disabled={jcLinked}
                  currentName={loadedDoc?.businessStatusName ?? linkedStatusName}
                />
              </Row>
              <Row label="Invoice #" filled={fromPdf('invoiceNo', invoiceNo)}>
                <input value={invoiceNo} disabled={jcLinked} onChange={(e) => setInvoiceNo(e.target.value)} placeholder="7731122600388" style={inputStyle} />
              </Row>
              <Row label="Invoice Amount" filled={fromPdf('invoiceAmount', invoiceAmount)}>
                <input type="number" value={invoiceAmount} disabled={jcLinked} onChange={(e) => setInvoiceAmount(e.target.value)} placeholder="Total amount" style={inputStyle} />
              </Row>

              {/* Documents live in the space under the ID field, in this column. */}
              <AttachmentsPanel
                docId={loadedDoc?.id ?? editDocId}
                noun="receipt"
                frozen={attachFrozen}
                lineTargets={attachLineTargets}
                api={receiptsApi}
                ensureDraft={ensureDraft}
              />
            </div>
          </div>

          {/* settlement lines */}
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, margin: '22px 0 10px', flexWrap: 'wrap' }}>
            <h4 style={{ fontSize: '0.84rem', fontWeight: 700, color: 'var(--navy)' }}>Settlement Lines</h4>
            <span style={{ fontSize: '0.74rem', color: 'var(--muted)' }}>one row per payment received against this job / cause</span>
          </div>
          {(!linesEditable || (revising && loadedDoc?.lines.some((l) => l.locked))) && (
            <div style={{
              background: 'var(--navy3)', border: '1px solid #C9D8F2', color: 'var(--navy)',
              borderRadius: 8, padding: '8px 12px', fontSize: '0.78rem', marginBottom: 10,
            }}>
              🔒 Locked rows have already been checked. Add a new row below for a new payment.
            </div>
          )}

          <div style={{ overflowX: 'auto', WebkitOverflowScrolling: 'touch' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', minWidth: 940 }}>
              <thead>
                <tr>
                  {['Date', 'Settlement Mode', 'Receive Amount', 'Bank Name', 'Transaction ID', 'Remarks', ''].map((h) => (
                    <th key={h} style={{
                      fontSize: '0.68rem', textTransform: 'uppercase', letterSpacing: '0.04em', color: 'var(--faint)',
                      textAlign: 'left', padding: '7px 6px', borderBottom: '1.5px solid var(--line)', background: 'var(--bg)',
                    }}>
                      {h}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {lines.map((l, i) => {
                  const m = modeById(l.settlementModeId)
                  const rowLocked = l.lineNo != null && (!linesEditable
                    || (revising && loadedDoc?.lines.some((x) => x.lineNo === l.lineNo && x.locked) === true))
                  return (
                    <tr key={i} style={rowLocked ? { background: 'var(--bg)' } : undefined}>
                      <td style={cellStyle}>
                        <input type="date" value={l.transactionDate} disabled={rowLocked} max={istToday()} title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { transactionDate: e.target.value })} style={cellInput} />
                      </td>
                      <td style={cellStyle}>
                        <select value={l.settlementModeId} disabled={rowLocked} title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { settlementModeId: Number(e.target.value) })} style={cellInput}>
                          {modes.map((mm) => <option key={mm.id} value={mm.id}>{mm.name}</option>)}
                        </select>
                      </td>
                      <td style={cellStyle}>
                        <div style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                          <input type="number" value={l.amount} disabled={rowLocked} min={0} step="0.01" inputMode="decimal" title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { amount: e.target.value })} style={{ ...cellInput, textAlign: 'right' }} />
                          {!rowLocked && m?.name?.toLowerCase().includes('upi') && Number(l.amount) > 0 && (
                            <button
                              type="button"
                              title="Generate UPI QR for customer"
                              onClick={() => setUpiModal({
                                amount: Number(l.amount) || 0,
                                customerName: customerName || 'Customer',
                                docRef: loadedDoc?.documentNo ?? undefined,
                              })}
                              style={{
                                border: '1px solid var(--line)',
                                background: 'var(--surface)',
                                borderRadius: 6,
                                padding: '5px 7px',
                                cursor: 'pointer',
                                display: 'inline-flex',
                                alignItems: 'center',
                                justifyContent: 'center',
                                color: 'var(--navy)',
                                minHeight: 32,
                              }}
                            >
                              <QrCode size={15} />
                            </button>
                          )}
                        </div>
                      </td>
                      <td style={cellStyle}>
                        <select value={l.bankId} disabled={rowLocked || !m?.requiresBank} onChange={(e) => setLine(i, { bankId: e.target.value === '' ? '' : Number(e.target.value) })} style={cellInput}>
                          <option value="">{m?.requiresBank ? 'Select…' : '—'}</option>
                          {banks.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
                        </select>
                      </td>
                      <td style={cellStyle}>
                        <input value={l.transactionRef} disabled={rowLocked || !m?.requiresRef} onChange={(e) => setLine(i, { transactionRef: e.target.value })} placeholder={m?.requiresRef ? 'UPI / bank ref' : '—'} style={cellInput} />
                      </td>
                      <td style={{ ...cellStyle, minWidth: 260, width: '28%' }}>
                        <input value={l.remark} disabled={rowLocked} title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { remark: e.target.value })} style={cellInput} />
                      </td>
                      <td style={cellStyle}>
                        {rowLocked ? (
                          <span title="Already reviewed — locked" style={{ color: 'var(--faint)', fontSize: '0.9rem' }}>🔒</span>
                        ) : lines.length > 1 && (
                          <button
                            type="button"
                            onClick={() => removeLine(i)}
                            aria-label="Remove settlement line"
                            style={{
                              border: 'none', background: 'none', color: 'var(--red)', fontWeight: 700,
                              fontSize: '1.1rem', cursor: 'pointer', minWidth: 36, minHeight: 36,
                              display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
                            }}
                          >
                            ×
                          </button>
                        )}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          <button
            type="button"
            onClick={addLine}
            style={{ border: '1.5px dashed var(--line)', background: 'var(--surface)', borderRadius: 7, padding: '8px 14px', fontSize: '0.8rem', fontWeight: 600, color: 'var(--navy2)', marginTop: 8, cursor: 'pointer', minHeight: 38 }}
          >
            ＋ Add settlement row
          </button>

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 28, padding: '12px 6px 4px', borderTop: '2px solid var(--line)', marginTop: 12, flexWrap: 'wrap' }}>
            <Foot k="Total Received" v={inr(totalReceived)} tone="green" />
            <Foot k="Pending" v={invoiceAmount ? inr(pending) : '—'} tone={pending > 0 ? 'amber' : undefined} />
          </div>

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, paddingTop: 16, marginTop: 8, borderTop: '1px solid var(--line)', flexWrap: 'wrap' }}>
            <div style={{ display: 'flex', alignItems: 'flex-end', gap: 10, flexWrap: 'wrap' }}>
              <button type="button" onClick={() => navigate(-1)} style={ghostBtn} disabled={busy}>Cancel</button>
              {revising && mustResubmit ? (
              <>
                <input aria-label="Reason for the change" value={changeReason} onChange={(e) => setChangeReason(e.target.value)} maxLength={300}
                  placeholder="Reason for the change (required)" style={{ ...inputStyle, flex: '1 1 220px', maxWidth: 360 }} />
                <button type="button" onClick={reviseSubmitted} style={primaryBtn(busy)} disabled={busy}>
                  {busy ? <><Spinner /> Resubmitting…</> : 'Resubmit'}
                </button>
              </>
            ) : isQueried ? (
                <button type="button" onClick={resubmitEdited} style={primaryBtn(busy)} disabled={busy}>
                  {busy ? <><Spinner /> Resubmitting…</> : 'Resubmit'}
                </button>
              ) : loadedDoc != null && loadedDoc.workflowStatus === 'DRAFT' ? (
                <>
                  <button type="button" onClick={saveDraftExisting} style={ghostBtn} disabled={busy}>Save Draft</button>
                  <button type="button" onClick={submitDraft} style={primaryBtn(busy)} disabled={busy}>
                    {busy ? <><Spinner /> Submitting…</> : 'Submit'}
                  </button>
                </>
              ) : loadedDoc != null ? (
                // Submitted with nothing existing touched, or already reviewed (VERIFIED/APPROVED/REJECTED/settled) — existing
                // lines are locked above, so this can only save a header edit or a brand-new
                // payment row; there's nothing left here to "submit".
                <button type="button" onClick={saveDraftExisting} style={primaryBtn(busy)} disabled={busy}>
                  {busy ? <><Spinner /> Saving…</> : 'Save'}
                </button>
              ) : (
                <>
                  <button type="button" onClick={() => saveNew(false)} style={ghostBtn} disabled={busy}>Save Draft</button>
                  <button type="button" onClick={() => saveNew(true)} style={primaryBtn(busy)} disabled={busy}>
                    {busy ? <><Spinner /> Submitting…</> : 'Submit'}
                  </button>
                </>
              )}
            </div>
          </div>
        </div>
      </section>

      {ownerDialog}
      {showPrintModal && loadedDoc && (
        <PrintReceiptModal doc={loadedDoc} onClose={() => setShowPrintModal(false)} />
      )}
      {upiModal && (
        <UpiQrModal
          amount={upiModal.amount}
          customerName={upiModal.customerName}
          docRef={upiModal.docRef}
          onClose={() => setUpiModal(null)}
        />
      )}
    </div>
  )
}

const cellStyle = { padding: 6, borderBottom: '1px solid var(--line)', verticalAlign: 'middle' as const, minWidth: 110 }
const cellInput = { border: '1.5px solid var(--line)', borderRadius: 6, padding: '6px 7px', width: '100%', fontSize: '0.82rem', minWidth: 0 }

function Row({ label, req, filled, children }: { label: string; req?: boolean; filled?: boolean; children: React.ReactNode }) {
  return (
    <div
      className="grid grid-cols-1 sm:grid-cols-[140px_1fr] items-center py-2 border-b border-[var(--line)] gap-2 sm:gap-2.5"
      style={filled ? { background: 'var(--navy3)', boxShadow: '-8px 0 0 var(--navy3), 8px 0 0 var(--navy3)' } : undefined}
    >
      <label style={{ fontSize: '0.78rem', fontWeight: 600, color: 'var(--muted)' }}>
        {label} {req && <span style={{ color: 'var(--red)' }}>*</span>}
        {filled && <span style={{ display: 'block', fontSize: '0.66rem', color: 'var(--navy2)' }}>from invoice</span>}
      </label>
      {children}
    </div>
  )
}

function Foot({ k, v, tone }: { k: string; v: string; tone?: 'green' | 'amber' }) {
  const color = tone === 'green' ? 'var(--green)' : tone === 'amber' ? 'var(--amber)' : 'var(--ink)'

  return (
    <div style={{ textAlign: 'right' }}>
      <div style={{ fontSize: '0.72rem', color: 'var(--muted)', textTransform: 'uppercase', letterSpacing: '0.03em' }}>{k}</div>
      <div style={{ fontSize: '1.05rem', fontWeight: 700, fontVariantNumeric: 'tabular-nums', color }}>{v}</div>
    </div>
  )
}
