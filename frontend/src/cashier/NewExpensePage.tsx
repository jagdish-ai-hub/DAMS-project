import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { mastersApi, type MasterRow } from '../api/masters'
import { customersApi } from '../api/customers'
import { jobCardsApi, type JobCard, type JobCardSearchHit } from '../api/jobCards'
import { BusinessStatusSelect } from '../shared/BusinessStatusSelect'
import { CustomerCombobox, JobCardSearch, ReceiverCombobox, VehicleCombobox } from '../shared/PartyPickers'
import { useVehicleOwnerCheck } from '../shared/VehicleOwnerCheck'
import {
  expensesApi,
  type CreateExpenseRequest,
  type DocumentHistoryEntry,
  type ExpenseDocument,
} from '../api/expenses'
import { card, ErrorBanner, inr, primaryBtn, ghostBtn, inputStyle, Spinner, istToday, statusText } from '../shell/ui'
import AttachmentsPanel, { type LineTarget } from './AttachmentsPanel'

/** The most recent accountant question / rejection reason, for the fix-and-resubmit banner. */
function queryNote(history: DocumentHistoryEntry[]): string | null {
  for (let i = history.length - 1; i >= 0; i--) {
    const h = history[i]
    if ((h.action === 'Queried' || h.action === 'Rejected') && h.note) return h.note
  }
  return null
}

/** The Finance Manager's note when they sent an approval request back (rev 53). */
function fmApprovalNote(history: DocumentHistoryEntry[]): string | null {
  for (let i = history.length - 1; i >= 0; i--) {
    const h = history[i]
    if (h.action === 'Approval request queried' && h.note) return h.note
  }
  return null
}

/**
 * Expense Entry (intial ui prototypes/cashier-home.html). One continuous flow: the header
 * names the receiver (created inline, deduped by name) and optionally tags a job card; the
 * lines are the payments made. Save Draft keeps it editable with no number; Submit assigns
 * the gap-free DAMS-Expenses-ID.
 *
 * "Date of Inception" from the mockup is intentionally dropped — each line carries its own
 * transaction_date and created_at covers "when entered" (matches the receive side).
 *
 * ?customerId= pre-fills the receiver page context and offers that customer's job cards;
 * ?jobCardId= pre-selects one; ?editDoc= loads a DRAFT/QUERIED document for fix-and-resubmit.
 */

type LineRow = {
  lineNo: number | null // null = not yet saved to the server (a new row added on this page)
  transactionDate: string
  subCategoryId: number | ''
  amount: string
  expenseModeId: number | ''
  bankId: number | ''
  transactionRef: string
  remark: string
}

const freshLine = (): LineRow => ({
  lineNo: null, transactionDate: istToday(), subCategoryId: '', amount: '', expenseModeId: '', bankId: '', transactionRef: '', remark: '',
})

function apiError(err: unknown, fallback: string) {
  return (err as { response?: { data?: { message?: string } } })?.response?.data?.message ?? fallback
}

/** Adapt a full job card to the picker row shape. */
const hitFromJobCard = (j: JobCard): JobCardSearchHit => ({
  id: j.id, reference: j.reference, branchId: j.branchId, branchCode: j.branchCode ?? '',
  customerId: j.customerId, customerName: j.customerName, vehicleId: j.vehicleId, vehicleNo: j.vehicleNo,
  dbmId: j.dbmId, invoiceNo: j.invoiceNo, categoryId: j.categoryId, createdAt: j.createdAt,
  receiveDocumentNos: j.receiveDocumentNos ?? [], claim: j.claimTypeId != null,
})

export default function NewExpensePage() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const editDocId = params.get('editDoc') ? Number(params.get('editDoc')) : null
  const prefillCustomerId = params.get('customerId') ? Number(params.get('customerId')) : null
  const prefillJobCardId = params.get('jobCardId') ? Number(params.get('jobCardId')) : null
  const clearRequested = useRef(false)

  const [categories, setCategories] = useState<MasterRow[]>([])
  const [subCats, setSubCats] = useState<MasterRow[]>([])
  const [modes, setModes] = useState<MasterRow[]>([])
  const [banks, setBanks] = useState<MasterRow[]>([])
  const [statuses, setStatuses] = useState<MasterRow[]>([])

  // header
  const [receiverName, setReceiverName] = useState('')
  const [receiverPhone, setReceiverPhone] = useState('')
  // rev 76 — vendor picked from search (null while typing a new name) and the reason for needing FM approval
  const [receiverLinked, setReceiverLinked] = useState(false)
  const [approvalReason, setApprovalReason] = useState('')
  // the plain status to go back to when "Transfer to Claim" is switched back to No
  const [plainStatusId, setPlainStatusId] = useState<number | null>(null)
  const [customerName, setCustomerName] = useState('')
  const [customerId, setCustomerId] = useState<number | null>(null)
  const [vehicleNo, setVehicleNo] = useState('')
  const [vehicleId, setVehicleId] = useState<number | null>(null)
  // The chosen job card (link) or a brand-new one to open with this expense (rev 56).
  const [jcPick, setJcPick] = useState<JobCardSearchHit | null>(null)
  const [newJc, setNewJc] = useState(false)
  const [jcCategories, setJcCategories] = useState<MasterRow[]>([])
  const [jcStatuses, setJcStatuses] = useState<MasterRow[]>([])
  const [jcCategoryId, setJcCategoryId] = useState<number | ''>('')
  const [jcStatusId, setJcStatusId] = useState<number | ''>('')
  const [dbmId, setDbmId] = useState('')
  const [invoiceNo, setInvoiceNo] = useState('')
  const [expenseCategoryId, setExpenseCategoryId] = useState<number | ''>('')
  const [businessStatusId, setBusinessStatusId] = useState<number | ''>('')

  const [lines, setLines] = useState<LineRow[]>([freshLine()])
  const [loadedDoc, setLoadedDoc] = useState<ExpenseDocument | null>(null)

  const [changeReason, setChangeReason] = useState('')
  // rev 110 — the header exactly as it loaded, to tell whether a submitted entry's header was touched.
  const submittedHeader = useRef('')
  const snapshotOf = useRef<ExpenseDocument | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  // masters
  useEffect(() => {
    let live = true
    Promise.all([
      mastersApi.list('expense-categories'),
      mastersApi.list('expense-modes'),
      mastersApi.list('expense-statuses'),
      mastersApi.list('banks'),
    ])
      .then(([c, m, s, bk]) => {
        if (!live) return
        setCategories(c.data.filter((x) => x.active))
        setModes(m.data.filter((x) => x.active))
        setStatuses(s.data.filter((x) => x.active))
        setBanks(bk.data.filter((x) => x.active))
        if (!editDocId) {
          setExpenseCategoryId(c.data.find((x) => x.active)?.id ?? '')
          setBusinessStatusId(s.data.find((x) => x.active)?.id ?? '')
        }
      })
      .catch((e) => live && setError(apiError(e, 'Could not load the form options.')))
    return () => {
      live = false
    }
  }, [editDocId])

  // sub-categories cascade from the chosen category
  useEffect(() => {
    if (expenseCategoryId === '') {
      setSubCats([])
      return
    }
    let live = true
    mastersApi.list('expense-sub-categories', Number(expenseCategoryId))
      .then(({ data }) => {
        if (!live) return
        const active = data.filter((x) => x.active)
        setSubCats(active)
        const first = active[0]?.id ?? ''
        // keep a line's sub-category only if it's still valid under this category
        setLines((prev) => prev.map((l) => (active.some((s) => s.id === l.subCategoryId) ? l : { ...l, subCategoryId: first })))
      })
      .catch((e) => live && setError(apiError(e, 'Could not load sub-categories.')))
    return () => {
      live = false
    }
  }, [expenseCategoryId])

  // default the first line's payment mode once modes arrive
  useEffect(() => {
    const firstMode = modes.find((m) => m.active)?.id ?? ''
    setLines((prev) => prev.map((l) => (l.expenseModeId === '' ? { ...l, expenseModeId: firstMode } : l)))
  }, [modes])

  // customer context (?customerId=) → start with that customer; the job-card search narrows to them
  useEffect(() => {
    if (!prefillCustomerId || editDocId) return
    customersApi.get(prefillCustomerId)
      .then(({ data }) => {
        if (clearRequested.current) return
        setCustomerId(data.id)
        setCustomerName(data.name)
        setNotice(`New expense in ${data.name}'s context — pick the job card it belongs to, or leave it as branch overhead.`)
      })
      .catch(() => {})
  }, [prefillCustomerId, editDocId])

  // ?jobCardId= pre-selects one job card
  useEffect(() => {
    if (!prefillJobCardId || editDocId) return
    jobCardsApi.get(prefillJobCardId)
      .then(({ data }) => {
        if (!clearRequested.current) pickJobCard(hitFromJobCard(data))
      })
      .catch(() => {})
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [prefillJobCardId, editDocId])

  // masters for the "new job card" mini-form, loaded the first time it is opened
  useEffect(() => {
    if (!newJc || jcCategories.length) return
    Promise.all([mastersApi.list('receive-categories'), mastersApi.listSelectable('receive-statuses')])
      .then(([c, st]) => {
        const cats = c.data.filter((x) => x.active)
        setJcCategories(cats)
        setJcStatuses(st.data.filter((x) => x.active))
        setJcCategoryId((prev) => (prev === '' ? cats[0]?.id ?? '' : prev))
        setJcStatusId((prev) => (prev === '' ? st.data.find((x) => x.active)?.id ?? '' : prev))
      })
      .catch((e) => setError(apiError(e, 'Could not load the job-card options.')))
  }, [newJc, jcCategories.length])

  /** Choosing a job card fills (and locks) the customer / vehicle / DBM it already knows. */
  function pickJobCard(hit: JobCardSearchHit | null) {
    setJcPick(hit)
    setNewJc(false)
    if (!hit) return
    if (hit.customerId != null) {
      setCustomerId(hit.customerId)
      setCustomerName(hit.customerName ?? '')
    }
    if (hit.vehicleId != null) {
      setVehicleId(hit.vehicleId)
      setVehicleNo(hit.vehicleNo ?? '')
    } else if (hit.vehicleNo && !vehicleNo.trim()) {
      setVehicleNo(hit.vehicleNo)
    }
    if (hit.dbmId) setDbmId(hit.dbmId)
  }

  // edit / fix-and-resubmit load
  useEffect(() => {
    if (!editDocId) return
    if (loadedDoc?.id === editDocId) return
    expensesApi.get(editDocId)
      .then(({ data }) => {
        setLoadedDoc(data)
        setReceiverName(data.receiverName ?? '')
        setReceiverPhone(data.receiverPhone ?? '')
        setReceiverLinked(true)
        setApprovalReason(data.approvalReason ?? '')
        setCustomerName(data.customerName ?? '')
        setCustomerId(data.customerId)
        setVehicleNo(data.vehicleNo ?? '')
        setVehicleId(data.vehicleId)
        setDbmId(data.dbmId ?? '')
        setInvoiceNo(data.invoiceNo ?? '')
        setExpenseCategoryId(data.expenseCategoryId)
        setBusinessStatusId(data.businessStatusId)
        if (data.jobCardId) {
          // The real job card decides what is locked (a customerless one leaves the customer editable).
          jobCardsApi.get(data.jobCardId).then((r) => setJcPick(hitFromJobCard(r.data))).catch(() => {})
        }
        setLines(
          data.lines.length
            ? data.lines.map((l) => ({
                lineNo: l.lineNo,
                transactionDate: l.transactionDate,
                subCategoryId: l.subCategoryId,
                amount: String(l.amount),
                expenseModeId: l.expenseModeId,
                bankId: l.bankId ?? '',
                transactionRef: l.transactionRef ?? '',
                remark: l.remark ?? '',
              }))
            : [freshLine()],
        )
        setNotice(
          data.workflowStatus === 'QUERIED'
            ? `This entry was queried — fix it and resubmit. ${data.documentNo ?? ''}`
            : `Editing ${data.documentNo ?? 'draft'}.`,
        )
      })
      .catch((e) => setError(apiError(e, 'Could not load this document.')))
  }, [editDocId, loadedDoc?.id])

  const total = useMemo(() => lines.reduce((a, l) => a + (Number(l.amount) || 0), 0), [lines])

  // Documents can be tagged to the whole expense or to one saved expense line.
  const attachLineTargets: LineTarget[] = useMemo(
    () => (loadedDoc?.lines ?? []).map((l, i) => ({
      lineNo: l.lineNo,
      label: `Line ${i + 1} · ${modes.find((m) => m.id === l.expenseModeId)?.name ?? 'item'} · ${inr(l.amount)}`,
    })),
    [loadedDoc, modes],
  )
  const attachFrozen = loadedDoc?.workflowStatus === 'APPROVED' || loadedDoc?.workflowStatus === 'CLOSED' || loadedDoc?.workflowStatus === 'REJECTED'
  const modeById = (id: number | '') => modes.find((m) => m.id === id)
  const subById = (id: number | '') => subCats.find((s) => s.id === id)

  const limitWarnings = useMemo(
    () =>
      lines
        .map((l) => {
          const sc = subCats.find((s) => s.id === l.subCategoryId)
          const amt = Number(l.amount) || 0
          if (sc && sc.limitAmount != null && amt > sc.limitAmount) {
            return `${sc.name} (${inr(amt)}) is above its ${inr(sc.limitAmount)} limit — needs Finance Manager approval before you can submit.`
          }
          return null
        })
        .filter((x): x is string => x != null),
    [lines, subCats],
  )

  function setLine(i: number, patch: Partial<LineRow>) {
    setLines((prev) => prev.map((l, idx) => (idx === i ? { ...l, ...patch } : l)))
  }
  function addLine() {
    setLines((prev) => [...prev, { ...freshLine(), subCategoryId: subCats[0]?.id ?? '', expenseModeId: modes.find((m) => m.active)?.id ?? '' }])
  }
  function removeLine(i: number) {
    setLines((prev) => (prev.length > 1 ? prev.filter((_, idx) => idx !== i) : [freshLine()]))
  }

  function clearForm() {
    if (editDocId || loadedDoc || busy) return
    clearRequested.current = true
    setReceiverName('')
    setReceiverPhone('')
    setReceiverLinked(false)
    setApprovalReason('')
    setPlainStatusId(null)
    setCustomerName('')
    setCustomerId(null)
    setVehicleNo('')
    setVehicleId(null)
    setJcPick(null)
    setNewJc(false)
    setJcCategoryId('')
    setJcStatusId('')
    setDbmId('')
    setInvoiceNo('')
    setExpenseCategoryId(categories[0]?.id ?? '')
    setBusinessStatusId(statuses[0]?.id ?? '')
    setLines([freshLine()])
    setError('')
    setNotice('')
  }

  // rev 83 — a claim expense (job card with a claim type, or Transfer to Claim = Yes) may carry a
  // ₹0 line: the OEM covers it and the real figure is only known at Close Claim. A plain one must be > 0.
  function lineHasAmount(l: LineRow) {
    if (l.amount === '') return false
    const n = Number(l.amount)
    return isClaimExpense ? n >= 0 : n > 0
  }

  function buildLines() {
    return lines
      .filter((l) => lineHasAmount(l) && l.subCategoryId !== '' && l.expenseModeId !== '')
      .map((l) => ({
        transactionDate: l.transactionDate,
        subCategoryId: Number(l.subCategoryId),
        expenseModeId: Number(l.expenseModeId),
        amount: Number(l.amount),
        bankId: l.bankId === '' ? null : Number(l.bankId),
        transactionRef: l.transactionRef || undefined,
        remark: l.remark || undefined,
      }))
  }

  function validate(requireLine: boolean): string | null {
    if (!receiverName.trim()) return 'Receiver Name is required'
    if (expenseCategoryId === '' || businessStatusId === '') return 'Category and status are required'
    if (newJc && !jcPick && (jcCategoryId === '' || jcStatusId === '')) return 'Pick the new job card\'s category and status'
    if (requireLine && buildLines().length === 0) return 'Add at least one expense row with an amount'
    for (const l of lines) {
      if (l.amount !== '' && !lineHasAmount(l)) {
        return isClaimExpense ? 'Line amount cannot be negative' : 'Line amount must be greater than 0'
      }
      if (lineHasAmount(l)) {
        if (l.subCategoryId === '') return 'Select a sub-category for each expense row with an amount'
        if (l.expenseModeId === '') return 'Select a payment mode for each expense row with an amount'
        const m = modeById(l.expenseModeId)
        if (m?.requiresBank && l.bankId === '') return `${m.name} needs a bank`
        if (m?.requiresRef && !l.transactionRef.trim()) return `${m.name} needs a transaction reference`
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
  async function resolveOwner(): Promise<Partial<CreateExpenseRequest> | null> {
    if (jcPick?.customerId != null) return {} // the linked job card already fixes the customer
    const out = await checkOwner({ customerId, customerName, vehicleId, vehicleNo })
    if (out === 'cancel') return null
    if (out == null) return {}
    setCustomerId(out.customerId)
    setCustomerName(out.customerName)
    setVehicleId(out.vehicleId)
    return {
      customerId: out.customerId, newCustomerName: undefined, customerName: out.customerName,
      vehicleId: out.vehicleId, newVehicleNo: undefined, vehicleNo: undefined,
    }
  }

  function buildBody(submit: boolean): CreateExpenseRequest {
    return {
      jobCardId: jcPick?.id,
      // Picked → link by id; typed and unmatched → the server creates it on save.
      customerId: customerId ?? undefined,
      newCustomerName: customerId == null && customerName.trim() ? customerName.trim() : undefined,
      vehicleId: vehicleId ?? undefined,
      newVehicleNo: vehicleId == null && vehicleNo.trim() ? vehicleNo.trim() : undefined,
      newJobCard: newJc && !jcPick && jcCategoryId !== '' && jcStatusId !== ''
        ? { categoryId: Number(jcCategoryId), businessStatusId: Number(jcStatusId) }
        : undefined,
      customerName: customerName.trim() || undefined,
      vehicleNo: vehicleNo.trim() || undefined,
      dbmId: dbmId.trim() || undefined,
      invoiceNo: invoiceNo.trim() || undefined,
      receiverName: receiverName.trim(),
      receiverPhone: receiverPhone.trim() || undefined,
      expenseCategoryId: Number(expenseCategoryId),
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
      const { data } = await expensesApi.create({ ...buildBody(submit), ...owner })
      if (submit) {
        finish(true, data)
      } else {
        setLoadedDoc(data)
        if (data.lines.length) {
          setLines(
            data.lines.map((l) => ({
              lineNo: l.lineNo,
              transactionDate: l.transactionDate,
              subCategoryId: l.subCategoryId,
              amount: String(l.amount),
              expenseModeId: l.expenseModeId,
              bankId: l.bankId ?? '',
              transactionRef: l.transactionRef ?? '',
              remark: l.remark ?? '',
            }))
          )
        }
        setNotice(`Saved as draft ${data.documentNo ?? `#${data.id}`}. Add documents below, then Submit when ready.`)
        navigate(`/app/new-expense?editDoc=${data.id}`, { replace: true })
      }
    } catch (e) {
      setError(apiError(e, 'Could not save the expense.'))
    } finally {
      setBusy(false)
    }
  }

  /**
   * Save the form as a draft so the Documents panel has an id to attach to. Returns the new
   * expense id, or null if it could not be saved (the error is already shown). Used only by
   * AttachmentsPanel; the normal Save Draft button still navigates home.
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
      const { data } = await expensesApi.create({ ...buildBody(false), ...owner })
      setLoadedDoc(data)
      if (data.lines.length) {
        setLines(
          data.lines.map((l) => ({
            lineNo: l.lineNo,
            transactionDate: l.transactionDate,
            subCategoryId: l.subCategoryId,
            amount: String(l.amount),
            expenseModeId: l.expenseModeId,
            bankId: l.bankId ?? '',
            transactionRef: l.transactionRef ?? '',
            remark: l.remark ?? '',
          }))
        )
      }
      setNotice(`Saved as draft ${data.documentNo ?? `#${data.id}`}. Add documents below, then Submit when ready.`)
      navigate(`/app/new-expense?editDoc=${data.id}`, { replace: true })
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
   * calls are guaranteed to fail, and doing so here would let a spurious "expense lines
   * can only be edited…" error mask a header patch that already succeeded. So on a
   * non-editable document we skip the update/delete calls entirely. Adding a brand-new
   * line ("Add Expense") stays allowed regardless of status.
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
          Number(current.subCategoryId) !== existing.subCategoryId ||
          Number(current.expenseModeId) !== existing.expenseModeId ||
          (current.bankId === '' ? null : Number(current.bankId)) !== existing.bankId ||
          (current.transactionRef || null) !== existing.transactionRef ||
          (current.remark || null) !== existing.remark ||
          current.transactionDate !== existing.transactionDate
        )) {
          await expensesApi.updateLine(docId, current.lineNo, {
            transactionDate: current.transactionDate,
            subCategoryId: Number(current.subCategoryId),
            expenseModeId: Number(current.expenseModeId),
            amount: Number(current.amount),
            bankId: current.bankId === '' ? null : Number(current.bankId),
            transactionRef: current.transactionRef || undefined,
            remark: current.remark || undefined,
          })
        }
      } else if (lineHasAmount(current) && current.subCategoryId !== '' && current.expenseModeId !== '') {
        // A row added on this visit — never sent to the server before. Always allowed
        // (this is "Add Expense"), even once the document is verified/approved.
        await expensesApi.addLine(docId, {
          transactionDate: current.transactionDate,
          subCategoryId: Number(current.subCategoryId),
          expenseModeId: Number(current.expenseModeId),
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
          await expensesApi.deleteLine(docId, existing.lineNo)
        }
      }
    }
  }

  function headerPayload() {
    return {
      jobCardId: jcPick && jcPick.id !== loadedDoc?.jobCardId ? jcPick.id : undefined,
      clearJobCard: !jcPick && loadedDoc?.jobCardId != null ? true : undefined,
      customerId: customerId ?? undefined,
      newCustomerName: customerId == null && customerName.trim() ? customerName.trim() : undefined,
      vehicleId: vehicleId ?? undefined,
      newVehicleNo: vehicleId == null && vehicleNo.trim() ? vehicleNo.trim() : undefined,
      customerName: customerName.trim(),
      vehicleNo: vehicleNo.trim(),
      dbmId: dbmId.trim(),
      invoiceNo: invoiceNo.trim(),
      receiverName: receiverName.trim(),
      receiverPhone: receiverPhone.trim(),
      expenseCategoryId: Number(expenseCategoryId),
      businessStatusId: Number(businessStatusId),
    }
  }

  async function patchHeader() {
    if (!loadedDoc) return
    await expensesApi.patch(loadedDoc.id, headerPayload())
  }

  /** rev 110 — the existing rows that differ from what was submitted, and the ones taken out. */
  function submittedChanges() {
    if (!loadedDoc) return { changed: [], added: [], removedLineNos: [] as number[] }
    const before = new Map(loadedDoc.lines.map((l) => [l.lineNo, l]))
    const changed = lines.filter((c) => {
      const e = c.lineNo == null ? undefined : before.get(c.lineNo)
      return e != null && (
        Number(c.amount) !== e.amount ||
        Number(c.subCategoryId) !== e.subCategoryId ||
        Number(c.expenseModeId) !== e.expenseModeId ||
        (c.bankId === '' ? null : Number(c.bankId)) !== e.bankId ||
        (c.transactionRef || null) !== e.transactionRef ||
        (c.remark || null) !== e.remark ||
        c.transactionDate !== e.transactionDate
      )
    })
    const added = lines.filter((c) => c.lineNo == null && lineHasAmount(c) && c.subCategoryId !== '' && c.expenseModeId !== '')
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
      const { data } = await expensesApi.revise(loadedDoc.id, {
        reason: changeReason.trim(),
        header: headerChanged ? headerPayload() : undefined,
        removedLineNos,
        lines: [...changed, ...added].map((c) => ({
          lineNo: c.lineNo ?? null,
          transactionDate: c.transactionDate,
          subCategoryId: Number(c.subCategoryId),
          expenseModeId: Number(c.expenseModeId),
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
      const { data } = await expensesApi.resubmit(loadedDoc.id)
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
      const { data } = await expensesApi.submit(loadedDoc.id)
      finish(true, data)
    } catch (e) {
      setError(apiError(e, 'Could not submit.'))
    } finally {
      setBusy(false)
    }
  }

  /**
   * rev 53 — an over-limit expense can't be submitted; it goes to the Finance Manager for
   * approval first. New form: save as draft, then send it. The draft already exists if the
   * second call fails, so the cashier lands on it to retry.
   */
  /** rev 76 — the reason for needing Finance Manager approval is mandatory. */
  function reasonProblem(): string | null {
    return approvalReason.trim() === ''
      ? 'Write why this expense is needed — the Finance Manager reads it before approving'
      : null
  }

  async function sendNewForReview() {
    const problem = validate(true) ?? reasonProblem()
    if (problem) {
      setError(problem)
      return
    }
    setBusy(true)
    setError('')
    try {
      const owner = await resolveOwner()
      if (!owner) return
      const { data } = await expensesApi.create({ ...buildBody(false), ...owner })
      try {
        await expensesApi.requestApproval(data.id, approvalReason.trim())
      } catch (e) {
        setError(apiError(e, 'Saved as a draft, but it could not be sent for review. Try Send for Review again.'))
        navigate(`/app/new-expense?editDoc=${data.id}`, { replace: true })
        return
      }
      sentForReview(data)
    } catch (e) {
      setError(apiError(e, 'Could not save the expense.'))
    } finally {
      setBusy(false)
    }
  }

  async function sendDraftForReview() {
    if (!loadedDoc) return
    const problem = validate(true) ?? reasonProblem()
    if (problem) {
      setError(problem)
      return
    }
    setBusy(true)
    setError('')
    try {
      await patchHeader()
      await syncLines(loadedDoc.id)
      const { data } = await expensesApi.requestApproval(loadedDoc.id, approvalReason.trim())
      sentForReview(data)
    } catch (e) {
      setError(apiError(e, 'Could not send it for review.'))
    } finally {
      setBusy(false)
    }
  }

  function sentForReview(doc: ExpenseDocument) {
    navigate(`/app?flash=${encodeURIComponent(`Expense #${doc.id} sent to the Finance Manager for approval`)}`)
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
      // The server only takes a header patch while the expense is a draft or queried (a submitted one is
      // corrected through Resubmit, rev 110); once it has been reviewed (Submitted / Verified / Approved / Closed) only a new row may be
      // added, so skip the header patch there or it fails and masks the new line (rev 92).
      if (headerEditable && !revising) await patchHeader()
      await syncLines(loadedDoc.id)
      const { data } = await expensesApi.get(loadedDoc.id)
      setLoadedDoc(data)
      setLines(
        data.lines.length
          ? data.lines.map((l) => ({
              lineNo: l.lineNo,
              transactionDate: l.transactionDate,
              subCategoryId: l.subCategoryId,
              expenseModeId: l.expenseModeId,
              amount: String(l.amount),
              bankId: l.bankId ?? '',
              transactionRef: l.transactionRef ?? '',
              remark: l.remark ?? '',
            }))
          : [freshLine()],
      )
      const ref = data.documentNo ?? `#${data.id}`
      setNotice(headerEditable && !revising
        ? `Draft ${ref} saved successfully. Continue editing, attach documents, or Submit when ready.`
        : `${ref} updated — the new expense is added and it is back with the Accountant for review.`)
    } catch (e) {
      setError(apiError(e, 'Could not save draft.'))
    } finally {
      setBusy(false)
    }
  }

  function finish(submitted: boolean, doc: ExpenseDocument) {
    const ref = doc.documentNo ?? `draft #${doc.id}`
    navigate(`/app?flash=${encodeURIComponent(submitted ? `${ref} submitted for checking` : `${ref} saved as draft`)}`)
  }

  const isQueried = loadedDoc?.workflowStatus === 'QUERIED'
  // Once VERIFIED/APPROVED (or SUBMITTED again after a reopen), the accountant/FM has
  // already checked what's on record — an existing line stays locked for the cashier.
  // A brand-new row (lineNo == null) is always addable; the server reopens the document
  // for re-review when that happens (see ExpenseDocumentService.addLine).
  // rev 53 — FM pre-approval of an over-limit draft. While the request waits, the whole
  // draft is locked (the server refuses edits too). Once approved, it may be submitted as
  // long as the total stays within the approved amount; above it, it needs approval again.
  const preApproval = loadedDoc?.workflowStatus === 'DRAFT' ? loadedDoc.preApprovalStatus : null
  const awaitingApproval = preApproval === 'PENDING'
  const approvedAmount = loadedDoc?.preApprovedAmount ?? null
  const approvalCovers = preApproval === 'APPROVED' && approvedAmount != null && total <= approvedAmount
  // rev 54 — a status flagged "requires FM approval" goes through the same flow as over-limit.
  const statusNeedsApproval = statuses.find((s) => s.id === businessStatusId)?.requiresFmApproval === true
  const needsApproval = (limitWarnings.length > 0 || statusNeedsApproval) && !approvalCovers
  // rev 110 — submitted but not verified: still the cashier's to correct, with a reason. An expense that was
  // verified before (reopened by a new line) keeps its header locked.
  const revising = loadedDoc?.workflowStatus === 'SUBMITTED'
  const reviewedBefore = loadedDoc?.history?.some((h) => h.action === 'Verified' || h.action.startsWith('Approved')) === true
  const headerEditable = loadedDoc?.workflowStatus === 'DRAFT' || loadedDoc?.workflowStatus === 'QUERIED' || (revising && !reviewedBefore)
  const linesEditable = !awaitingApproval
    && (!loadedDoc || loadedDoc.workflowStatus === 'DRAFT' || loadedDoc.workflowStatus === 'QUERIED' || revising)
  // rev 76 — "Transfer to Claim" is a Yes / No dropdown. Yes puts the expense on the claim status behind the scenes.
  const claimStatus = statuses.find((x) => x.triggersClaim === true) ?? null
  const claimYes = claimStatus != null && businessStatusId === claimStatus.id
  const isClaimExpense = claimYes || jcPick?.claim === true
  const plainStatuses = statuses.filter((x) => x.triggersClaim !== true)
  function setTransferToClaim(yes: boolean) {
    if (!claimStatus) return
    if (yes) {
      if (businessStatusId !== claimStatus.id) setPlainStatusId(Number(businessStatusId))
      setBusinessStatusId(claimStatus.id)
    } else {
      setBusinessStatusId(plainStatusId ?? plainStatuses[0]?.id ?? businessStatusId)
    }
  }

  useEffect(() => {
    submittedHeader.current = ''
    snapshotOf.current = null
    setChangeReason('')
  }, [loadedDoc])
  // The linked job card arrives a moment after the document, so wait for it before remembering the header.
  useEffect(() => {
    if (!loadedDoc || snapshotOf.current === loadedDoc || (loadedDoc.jobCardId != null && !jcPick)) return
    submittedHeader.current = JSON.stringify(headerPayload())
    snapshotOf.current = loadedDoc
    // eslint-disable-next-line react-hooks/exhaustive-deps -- once per loaded document
  }, [loadedDoc, jcPick])

  // Adding a new row is a plain Save; touching what was already submitted needs a reason and a resubmit.
  const headerChanged = revising && headerEditable && submittedHeader.current !== ''
    && JSON.stringify(headerPayload()) !== submittedHeader.current
  const edits = revising ? submittedChanges() : null
  const mustResubmit = headerChanged || (edits != null && (edits.changed.length > 0 || edits.removedLineNos.length > 0))

  return (
    <div style={{ maxWidth: 940, margin: '0 auto' }}>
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

      {awaitingApproval && (
        <div role="status" style={{ ...approvalBanner, background: 'var(--navy3)', border: '1px solid #C9D8F2', color: 'var(--navy)' }}>
          <strong>⏳ Waiting for Finance Manager approval.</strong>{' '}
          Sent{loadedDoc?.approvalRequestedAt ? ` on ${new Date(loadedDoc.approvalRequestedAt).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' })}` : ''}.
          This expense is locked until they approve it or send it back.
        </div>
      )}
      {awaitingApproval && loadedDoc?.approvalReason && (
        <div style={{ ...approvalBanner, background: 'var(--card, #fff)', border: '1px solid var(--line)', color: 'var(--ink, inherit)' }}>
          <strong>Your reason:</strong> {loadedDoc.approvalReason}
        </div>
      )}
      {preApproval === 'APPROVED' && approvedAmount != null && (approvalCovers ? (
        <div role="status" style={{ ...approvalBanner, background: 'var(--green-bg)', border: '1px solid #BBDCC9', color: 'var(--green)' }}>
          <strong>✓ Approved by {loadedDoc?.preApprovedByName ?? 'the Finance Manager'} for {inr(approvedAmount)}.</strong>{' '}
          {loadedDoc?.approvalComment && <>Their comment: &ldquo;{loadedDoc.approvalComment}&rdquo;. </>}
          Submit it when you&apos;re ready.
          {loadedDoc?.businessStatusTriggersClaim && <> It is a claim, so after the Accountant verifies it the Finance Manager closes the claim.</>}
        </div>
      ) : (
        <div role="status" style={{ ...approvalBanner, background: 'var(--amber-bg)', border: '1px solid #EAD3AE', color: 'var(--amber)' }}>
          <strong>The Finance Manager approved {inr(approvedAmount)}, but the total is now {inr(total)}.</strong>{' '}
          Send it for review again before submitting.
        </div>
      ))}
      {statusNeedsApproval && !awaitingApproval && !approvalCovers
        && (!loadedDoc || loadedDoc.workflowStatus === 'DRAFT') && (
        <div role="status" style={{ ...approvalBanner, background: 'var(--navy3)', border: '1px solid #C9D8F2', color: 'var(--navy)' }}>
          <strong>This status needs the Finance Manager&apos;s approval.</strong>{' '}
          Press <strong>Send for Review</strong> — once they approve it, you can submit it.
        </div>
      )}
      {preApproval === 'QUERIED' && (
        <div role="status" style={{ ...approvalBanner, background: 'var(--amber-bg)', border: '1px solid #EAD3AE', color: 'var(--amber)' }}>
          <strong>Query from the Finance Manager:</strong> {fmApprovalNote(loadedDoc?.history ?? []) ?? 'see the history for details.'}{' '}
          Fix it and send it for review again.
        </div>
      )}

      <section style={{ ...card, padding: 0, marginTop: 12 }}>
        <div style={{ padding: '14px 18px', borderBottom: '1px solid var(--line)', display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <h3 style={{ fontSize: '0.94rem', fontWeight: 700 }}>Expense Entry</h3>
          <span style={{ fontSize: '0.76rem', color: 'var(--muted)' }}>petty cash — one record per vendor / cause</span>
          <span style={{ flex: 1 }} />
          <label htmlFor="expense-document-number" style={{ display: 'flex', alignItems: 'center', gap: 7, fontSize: '0.76rem', fontWeight: 600, color: 'var(--muted)', whiteSpace: 'nowrap' }}>
            DAMS-Expenses-ID
            <input
              id="expense-document-number"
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
          <span style={{
            fontSize: '0.68rem', fontWeight: 700, textTransform: 'uppercase', letterSpacing: '0.03em',
            padding: '2px 9px', borderRadius: 999,
            background: loadedDoc?.workflowStatus === 'QUERIED' || preApproval === 'QUERIED' ? 'var(--amber-bg)'
              : preApproval === 'APPROVED' ? 'var(--green-bg)' : 'var(--gray-bg)',
            color: loadedDoc?.workflowStatus === 'QUERIED' || preApproval === 'QUERIED' ? 'var(--amber)'
              : preApproval === 'APPROVED' ? 'var(--green)' : 'var(--gray)',
          }}>
            {preApproval === 'PENDING' ? 'Awaiting FM approval'
              : preApproval === 'APPROVED' ? 'Approved by FM'
              : preApproval === 'QUERIED' ? 'Queried by FM'
              : statusText(loadedDoc?.workflowStatus ?? 'DRAFT')}
          </span>
        </div>

        <div style={{ padding: '16px 18px' }}>
          {/* Locked as a whole while the FM approval request waits (rev 53). */}
          <fieldset disabled={awaitingApproval} style={{ border: 0, padding: 0, margin: 0, minWidth: 0 }}>
          <div className="grid grid-cols-1 md:grid-cols-2 gap-y-0 gap-x-8">
            {/* left column */}
            <div>
              <Row label="Receiver Name" req>
                <ReceiverCombobox
                  name={receiverName}
                  categoryId={expenseCategoryId === '' ? null : Number(expenseCategoryId)}
                  linked={receiverLinked}
                  onChange={(name, picked) => {
                    setReceiverName(name)
                    setReceiverLinked(picked != null)
                    setReceiverPhone(picked?.phone ?? '')
                  }}
                />
              </Row>
              <Row label="Receiver Contact">
                <input
                  type="tel"
                  inputMode="tel"
                  maxLength={32}
                  autoComplete="off"
                  value={receiverPhone}
                  onChange={(e) => setReceiverPhone(e.target.value)}
                  placeholder="Mobile number"
                  style={inputStyle}
                />
              </Row>
              <Row label="Job Card (Ooriba ID)">
                <div>
                  <JobCardSearch
                    selected={jcPick}
                    customerId={customerId}
                    vehicleId={vehicleId}
                    onPick={pickJobCard}
                    onNew={editDocId ? undefined : () => setNewJc(true)}
                  />
                  {newJc && !jcPick && (
                    <div style={{ marginTop: 8, padding: 10, border: '1.5px dashed var(--line)', borderRadius: 8 }}>
                      <div style={{ fontSize: '0.78rem', fontWeight: 700, marginBottom: 6 }}>
                        New job card — opened with this expense
                        <button type="button" onClick={() => setNewJc(false)}
                          style={{ float: 'right', border: 0, background: 'transparent', cursor: 'pointer', color: 'var(--muted)' }}>Cancel</button>
                      </div>
                      <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                        <select value={jcCategoryId} onChange={(e) => setJcCategoryId(Number(e.target.value))} style={inputStyle}>
                          {jcCategories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                        </select>
                        <BusinessStatusSelect statuses={jcStatuses} value={jcStatusId} onChange={setJcStatusId} />
                      </div>
                      <div style={{ fontSize: '0.72rem', color: 'var(--muted)', marginTop: 6 }}>
                        The customer is optional — a Receipt can link it later.
                      </div>
                    </div>
                  )}
                  {!jcPick && !newJc && (
                    <div style={{ fontSize: '0.72rem', color: 'var(--muted)', marginTop: 4 }}>
                      Leave empty for a branch-overhead expense.
                    </div>
                  )}
                </div>
              </Row>
              <Row label="Vehicle #">
                <VehicleCombobox
                  vehicleNo={vehicleNo}
                  vehicleId={vehicleId}
                  customerId={customerId}
                  locked={jcPick?.vehicleId != null}
                  onChange={(no, id) => { setVehicleNo(no); setVehicleId(id) }}
                  onOwnerFound={(v) => { setCustomerId(v.customerId); setCustomerName(v.customerName ?? '') }}
                />
              </Row>
              <Row label="Customer Name">
                <CustomerCombobox
                  name={customerName}
                  customerId={customerId}
                  locked={jcPick?.customerId != null}
                  onChange={(name, id) => {
                    setCustomerName(name)
                    if (id !== customerId) { setVehicleId(null); if (id != null) setVehicleNo('') }
                    setCustomerId(id)
                  }}
                />
              </Row>
              <Row label="Job ID / PO / SO">
                <input value={dbmId} onChange={(e) => setDbmId(e.target.value)} placeholder="4009941587" style={inputStyle} />
              </Row>
            </div>

            {/* right column */}
            <div>
              <Row label="Total Expenses">
                <span style={{ fontWeight: 700, fontVariantNumeric: 'tabular-nums', color: 'var(--red)' }}>{inr(total)}</span>
              </Row>
              {claimStatus && (
                <Row label="Transfer to Claim">
                  <select
                    aria-label="Transfer to Claim"
                    value={claimYes ? 'yes' : 'no'}
                    onChange={(e) => setTransferToClaim(e.target.value === 'yes')}
                    style={inputStyle}
                  >
                    <option value="no">No</option>
                    <option value="yes">Yes</option>
                  </select>
                </Row>
              )}
              <Row label="Expenses Category">
                <select value={expenseCategoryId} onChange={(e) => setExpenseCategoryId(Number(e.target.value))} style={inputStyle}>
                  {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
                </select>
              </Row>
              <Row label="Status">
                <select
                  value={claimYes ? '' : businessStatusId}
                  disabled={claimYes}
                  onChange={(e) => setBusinessStatusId(Number(e.target.value))}
                  style={inputStyle}
                >
                  {claimYes && <option value="">{claimStatus?.name}</option>}
                  {plainStatuses.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                </select>
              </Row>
              <Row label="Invoice/Claim">
                <input value={invoiceNo} onChange={(e) => setInvoiceNo(e.target.value)} placeholder="7731122600388" style={inputStyle} />
              </Row>

              {/* Documents live under the status field, in this column. */}
              <AttachmentsPanel
                docId={loadedDoc?.id ?? editDocId}
                noun="expense"
                frozen={attachFrozen}
                lineTargets={attachLineTargets}
                api={expensesApi}
                ensureDraft={ensureDraft}
              />
            </div>
          </div>

          {/* expense lines */}
          <div style={{ display: 'flex', alignItems: 'center', gap: 10, margin: '22px 0 10px', flexWrap: 'wrap' }}>
            <h4 style={{ fontSize: '0.84rem', fontWeight: 700, color: 'var(--navy)' }}>Expense Lines</h4>
            <span style={{ fontSize: '0.74rem', color: 'var(--muted)' }}>breakdown by sub-category / mode</span>
          </div>
          {(!linesEditable || (revising && loadedDoc?.lines.some((l) => l.locked))) && (
            <div style={{
              background: 'var(--navy3)', border: '1px solid #C9D8F2', color: 'var(--navy)',
              borderRadius: 8, padding: '8px 12px', fontSize: '0.78rem', marginBottom: 10,
            }}>
              🔒 Locked rows have already been checked. Add a new row below for a new expense.
            </div>
          )}

          <div style={{ overflowX: 'auto', WebkitOverflowScrolling: 'touch' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', minWidth: 920 }}>
              <thead>
                <tr>
                  {['Date', 'Sub-category', 'Amount', 'Payment Mode', 'Bank Name', 'Transaction ID', 'Remark', ''].map((h) => (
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
                  const m = modeById(l.expenseModeId)
                  const sc = subById(l.subCategoryId)
                  const over = sc?.limitAmount != null && (Number(l.amount) || 0) > sc.limitAmount
                  const rowLocked = l.lineNo != null && (!linesEditable
                    || (revising && loadedDoc?.lines.some((x) => x.lineNo === l.lineNo && x.locked) === true))
                  return (
                    <tr key={i} style={rowLocked ? { background: 'var(--bg)' } : undefined}>
                      <td style={cellStyle}>
                        <input type="date" value={l.transactionDate} disabled={rowLocked} max={istToday()} title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { transactionDate: e.target.value })} style={cellInput} />
                      </td>
                      <td style={cellStyle}>
                        <select value={l.subCategoryId} disabled={rowLocked} title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { subCategoryId: Number(e.target.value) })} style={cellInput}>
                          {subCats.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                        </select>
                      </td>
                      <td style={cellStyle}>
                        <input
                          type="number"
                          value={l.amount}
                          disabled={rowLocked}
                          min={0}
                          step="0.01"
                          inputMode="decimal"
                          title={rowLocked ? 'Already reviewed — locked' : undefined}
                          onChange={(e) => setLine(i, { amount: e.target.value })}
                          style={{ ...cellInput, textAlign: 'right', ...(over ? { borderColor: 'var(--amber)', color: 'var(--amber)' } : {}) }}
                        />
                      </td>
                      <td style={cellStyle}>
                        <select value={l.expenseModeId} disabled={rowLocked} title={rowLocked ? 'Already reviewed — locked' : undefined} onChange={(e) => setLine(i, { expenseModeId: Number(e.target.value) })} style={cellInput}>
                          {modes.map((mm) => <option key={mm.id} value={mm.id}>{mm.name}</option>)}
                        </select>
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
                            aria-label="Remove expense line"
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
            ＋ Add expense row
          </button>
          </fieldset>

          {limitWarnings.length > 0 && (
            <div style={{ marginTop: 10, display: 'flex', flexDirection: 'column', gap: 6 }}>
              {limitWarnings.map((w, i) => (
                <div key={i} style={{
                  background: 'var(--amber-bg)', color: 'var(--amber)', border: '1px solid #F1D9A8',
                  borderRadius: 7, padding: '7px 12px', fontSize: '0.78rem', fontWeight: 600,
                }}>
                  ⚠ {w}
                </div>
              ))}
            </div>
          )}

          {needsApproval && !awaitingApproval && (
            <div style={{ marginTop: 12 }}>
              <label htmlFor="approval-reason" style={{ display: 'block', fontSize: '0.8rem', fontWeight: 700, marginBottom: 5 }}>
                Why is this expense needed? <span style={{ color: 'var(--red)' }}>*</span>
              </label>
              <textarea
                id="approval-reason"
                aria-required="true"
                value={approvalReason}
                onChange={(e) => setApprovalReason(e.target.value)}
                maxLength={500}
                rows={3}
                placeholder="Explain it for the Finance Manager — they read this before approving."
                style={{ ...inputStyle, width: '100%', minHeight: 70, resize: 'vertical', fontFamily: 'inherit' }}
              />
              <div style={{ fontSize: '0.72rem', color: 'var(--muted)', marginTop: 3 }}>
                Required. Sent along with this expense to the Finance Manager.
              </div>
            </div>
          )}

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 28, padding: '12px 6px 4px', borderTop: '2px solid var(--line)', marginTop: 12, flexWrap: 'wrap' }}>
            <Foot k="Total Expenses" v={inr(total)} />
          </div>

          <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, paddingTop: 16, marginTop: 8, borderTop: '1px solid var(--line)', flexWrap: 'wrap' }}>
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
            ) : awaitingApproval ? null : loadedDoc != null && loadedDoc.workflowStatus === 'DRAFT' ? (
              <>
                <button type="button" onClick={saveDraftExisting} style={ghostBtn} disabled={busy}>Save Draft</button>
                {needsApproval ? (
                  <button type="button" onClick={sendDraftForReview} style={primaryBtn(busy)} disabled={busy}
                    title="Needs Finance Manager approval before you submit">
                    {busy ? <><Spinner /> Sending…</> : 'Send for Review'}
                  </button>
                ) : (
                  <button type="button" onClick={submitDraft} style={primaryBtn(busy)} disabled={busy}>
                    {busy ? <><Spinner /> Submitting…</> : 'Submit'}
                  </button>
                )}
              </>
            ) : loadedDoc != null ? (
              // Submitted with nothing existing touched, or already reviewed (VERIFIED/APPROVED/REJECTED/CLOSED) — existing
              // lines are locked above, so this can only save a header edit or a brand-new
              // expense row; there's nothing left here to "submit".
              <button type="button" onClick={saveDraftExisting} style={primaryBtn(busy)} disabled={busy}>
                {busy ? <><Spinner /> Saving…</> : 'Save'}
              </button>
            ) : (
              <>
                <button type="button" onClick={() => saveNew(false)} style={ghostBtn} disabled={busy}>Save Draft</button>
                {needsApproval ? (
                  <button type="button" onClick={sendNewForReview} style={primaryBtn(busy)} disabled={busy}
                    title="Needs Finance Manager approval before you submit">
                    {busy ? <><Spinner /> Sending…</> : 'Send for Review'}
                  </button>
                ) : (
                  <button type="button" onClick={() => saveNew(true)} style={primaryBtn(busy)} disabled={busy}>
                    {busy ? <><Spinner /> Submitting…</> : 'Submit'}
                  </button>
                )}
              </>
            )}
          </div>
        </div>
      </section>
      {ownerDialog}
    </div>
  )
}

const approvalBanner = { borderRadius: 8, padding: '10px 13px', fontSize: '0.82rem', marginBottom: 12 }
const cellStyle = { padding: 6, borderBottom: '1px solid var(--line)', verticalAlign: 'middle' as const, minWidth: 110 }
const cellInput = { border: '1.5px solid var(--line)', borderRadius: 6, padding: '6px 7px', width: '100%', fontSize: '0.82rem', minWidth: 0 }

function Row({ label, req, children }: { label: string; req?: boolean; children: React.ReactNode }) {
  return (
    <div className="grid grid-cols-1 sm:grid-cols-[140px_1fr] items-center py-2 border-b border-[var(--line)] gap-2 sm:gap-2.5">
      <label style={{ fontSize: '0.78rem', fontWeight: 600, color: 'var(--muted)' }}>
        {label} {req && <span style={{ color: 'var(--red)' }}>*</span>}
      </label>
      {children}
    </div>
  )
}

function Foot({ k, v }: { k: string; v: string }) {

  return (
    <div style={{ textAlign: 'right' }}>
      <div style={{ fontSize: '0.72rem', color: 'var(--muted)', textTransform: 'uppercase', letterSpacing: '0.03em' }}>{k}</div>
      <div style={{ fontSize: '1.05rem', fontWeight: 700, fontVariantNumeric: 'tabular-nums', color: 'var(--red)' }}>{v}</div>
    </div>
  )
}
