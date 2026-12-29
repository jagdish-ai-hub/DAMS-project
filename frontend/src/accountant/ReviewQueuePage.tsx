import { useCallback, useEffect, useMemo, useState } from 'react'
import { receiptsApi, type ReceiveDocument } from '../api/receipts'
import { expensesApi } from '../api/expenses'
import { mastersApi, type MasterRow } from '../api/masters'
import { jobCardsApi } from '../api/jobCards'
import { cashApi, type CashDocument } from '../api/cash'
import { reviewApi, type ReviewQueueItem, type ReviewType } from '../api/review'
import { exportApi } from '../api/export'
import { card, ErrorBanner, ghostBtn, primaryBtn, Modal, Badge, Skeleton, SkeletonRows, inr, fmtDate, fmtDateShort, inputStyle, th, td, istToday } from '../shell/ui'
import { FileSpreadsheet } from 'lucide-react'
import { RecordCard, CashRecordCard, QueryRejectBox, Tag, apiError, dateCorrectable, EXPENSE_STATUS_EDITABLE, isMakerOf, MakerBlockedNote, type AnyDoc } from '../review/reviewShared'
import AddPaymentModal from '../cashier/AddPaymentModal'
import { StatBox, statPanel } from '../review/StatBox'
import GlobalSearch from '../shared/GlobalSearch'
import { useAuth } from '../auth/useAuth'
import SortModeControl, { groupItems, type SortMode } from '../review/SortModeControl'

/**
 * Accountant review queue (intial ui prototypes/review-close.html, Accountant view). Two
 * panes: the SUBMITTED queue on the left, and either an overview (nothing selected) or the
 * full record with verify / query / reject / per-line override on the right. Expenses also
 * get an explicit Close; cash movements verify / query / reject (no lines).
 */

type DetailDoc = AnyDoc | CashDocument

const queueFor = (t: ReviewType) =>
  t === 'receipt' ? reviewApi.receiptQueue() : t === 'expense' ? reviewApi.expenseQueue() : reviewApi.cashQueue()
const detailFor = (t: ReviewType, id: number) =>
  t === 'receipt' ? receiptsApi.get(id) : t === 'expense' ? expensesApi.get(id) : cashApi.get(id)

const verifiedQueueFor = (t: ReviewType) => reviewApi.verifiedQueue(t)

function fmtGroupDate(key: string): string {
  if (key === 'Unknown date') return key
  return fmtDateShort(key)
}

/**
 * Receipts only. 'awaiting' is the flat, unfiltered list (no bulk actions — just click in and
 * Verify/Query one at a time). The other three are views over the same `items`, split by the
 * rule the org's direct-approve toggle already uses: no claim + status isn't "Credit" + every
 * line in a "No Finance step needed" mode (rev 91; Cash, QR / UPI, Bank by default) = 'cash' (the only bucket with bulk select/approve). 'credit' is simply a
 * non-claim receipt whose business status is "Credit" (rev 69) — it leaves the bucket when the
 * status is changed. A receipt that is neither (e.g. Received, part cash / part bank) shows
 * under All only. Anything with a claim type is 'claim'.
 */
type ReceiptBucket = 'awaiting' | 'cash' | 'credit' | 'claim'

/** Row state in the full table: still with the Accountant, verified (with the FM), or closed. */
type DrillStatus = 'pending' | 'verified' | 'closed'

function inBucket(it: ReviewQueueItem, bucket: ReceiptBucket): boolean {
  switch (bucket) {
    case 'claim': return it.isClaim
    case 'cash': return !it.isClaim && it.isCashEligible
    case 'credit': return !it.isClaim && it.isCredit
    default: return true
  }
}

export default function ReviewQueuePage() {
  const [type, setType] = useState<ReviewType>('receipt')
  const [items, setItems] = useState<ReviewQueueItem[] | null>(null)
  const [verifiedItems, setVerifiedItems] = useState<ReviewQueueItem[] | null>(null)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [doc, setDoc] = useState<DetailDoc | null>(null)
  const [error, setError] = useState('')
  const [detailError, setDetailError] = useState('')
  const [flash, setFlash] = useState('')
  const [tick, setTick] = useState(0)
  const [selectedIds, setSelectedIds] = useState<number[]>([])
  const [bulkBusy, setBulkBusy] = useState(false)
  const [exportBusy, setExportBusy] = useState(false)
  const [sortMode, setSortMode] = useState<SortMode>('date')
  // null = closed; otherwise the table is open, pre-filtered to these statuses.
  const [drilldown, setDrilldown] = useState<DrillStatus[] | null>(null)
  // Receipts only — see ReceiptBucket above. Always 'awaiting' for expenses/cash.
  const [receiptBucket, setReceiptBucket] = useState<ReceiptBucket>('awaiting')
  const [cashCreditOpen, setCashCreditOpen] = useState(false)

  const reload = useCallback(() => setTick((n) => n + 1), [])
  const activeItems = type === 'receipt' && receiptBucket !== 'awaiting'
    ? (items == null ? null : items.filter((it) => inBucket(it, receiptBucket)))
    : items
  const cashCount = (items ?? []).filter((it) => inBucket(it, 'cash')).length
  const creditCount = (items ?? []).filter((it) => inBucket(it, 'credit')).length
  const claimCount = (items ?? []).filter((it) => inBucket(it, 'claim')).length
  // Already verified/approved — the same bucket filter applies, so "Cash" shows cash
  // pending on top and cash closed underneath.
  const activeVerified = type === 'receipt' && receiptBucket !== 'awaiting'
    ? (verifiedItems == null ? null : verifiedItems.filter((it) => inBucket(it, receiptBucket)))
    : verifiedItems

  useEffect(() => {
    let live = true
    setError('')
    Promise.all([queueFor(type), verifiedQueueFor(type)])
      .then(([q, v]) => { if (live) { setItems(q.data); setVerifiedItems(v.data) } })
      .catch((e) => { if (live) setError(apiError(e, 'Could not load the review queue.')) })
    return () => { live = false }
  }, [type, tick])

  useEffect(() => {
    if (selectedId == null) { setDoc(null); setDetailError(''); return }
    let live = true
    setDoc(null)
    setDetailError('')
    detailFor(type, selectedId)
      .then(({ data }) => { if (live) setDoc(data as DetailDoc) })
      .catch((e) => { if (live) setDetailError(apiError(e, 'Could not load that document.')) })
    return () => { live = false }
  }, [selectedId, type, tick])

  // A click deep in a long list swaps in the detail pane in place — without this, the page
  // stays scrolled to wherever the list click happened, hiding the detail's own top.
  useEffect(() => {
    if (selectedId != null) window.scrollTo({ top: 0, behavior: 'smooth' })
  }, [selectedId])

  function pickType(t: ReviewType) {
    setType(t)
    setReceiptBucket('awaiting')
    setCashCreditOpen(false)
    setSelectedId(null)
    setSelectedIds([])
    setDoc(null)
    setFlash('')
    setDrilldown(null)
  }

  function resetSelection() {
    setSelectedId(null)
    setSelectedIds([])
    setDoc(null)
    setFlash('')
  }

  /** Claim Transaction is a flat toggle — click again to go back to the unfiltered list. */
  function selectClaimBucket() {
    setReceiptBucket((b) => (b === 'claim' ? 'awaiting' : 'claim'))
    setCashCreditOpen(false)
    resetSelection()
  }

  /** Cash/Credit expands into its two sub-buttons; closing it returns to the flat list. */
  function toggleCashCreditGroup() {
    const opening = !cashCreditOpen
    setCashCreditOpen(opening)
    setReceiptBucket(opening ? 'cash' : 'awaiting')
    resetSelection()
  }

  function selectCashCreditSub(sub: 'cash' | 'credit') {
    setReceiptBucket(sub)
    setCashCreditOpen(true)
    resetSelection()
  }

  /** The overview's filter chips — same state as the left-hand buttons. */
  function setBucket(b: ReceiptBucket) {
    setReceiptBucket(b)
    setCashCreditOpen(b === 'cash' || b === 'credit')
    resetSelection()
  }

  /** rev 110 — what each ticked row showed, so a row the cashier has changed since is skipped. */
  function seenOnScreen(ids: number[]) {
    const seen: Record<number, { submittedAt: string | null; amount: number }> = {}
    for (const it of activeItems ?? []) {
      if (ids.includes(it.id)) seen[it.id] = { submittedAt: it.submittedAt, amount: it.amount }
    }
    return seen
  }

  async function handleBulkVerify() {
    if (selectedIds.length === 0 || type === 'cash') return
    setBulkBusy(true)
    setError('')
    try {
      const res = await reviewApi.bulkVerify(type, selectedIds, seenOnScreen(selectedIds))
      const data = res.data
      setFlash(`Bulk verified ${data.verifiedCount} ${type}s successfully.${data.skippedCount > 0 ? ` (${data.skippedCount} skipped due to maker-checker or state)` : ''}`)
      setTimeout(() => setFlash(''), 4000)
      setSelectedIds([])
      reload()
    } catch (e) {
      setError(apiError(e, 'Could not bulk verify items.'))
    } finally {
      setBulkBusy(false)
    }
  }

  async function handleBulkDirectApprove() {
    if (selectedIds.length === 0) return
    setBulkBusy(true)
    setError('')
    try {
      const res = await reviewApi.bulkDirectApproveReceipts(selectedIds, seenOnScreen(selectedIds))
      const data = res.data
      setFlash(`Directly approved ${data.approvedCount} receipt${data.approvedCount === 1 ? '' : 's'}.${data.skippedReasons.length > 0 ? ` (${data.skippedReasons.length} skipped)` : ''}`)
      setTimeout(() => setFlash(''), 4000)
      setSelectedIds([])
      reload()
    } catch (e) {
      setError(apiError(e, 'Could not bulk direct-approve items.'))
    } finally {
      setBulkBusy(false)
    }
  }

  async function handleExportSelected() {
    const ids = selectedIds.length > 0 ? selectedIds : (activeItems ?? []).map((it) => it.id)
    if (ids.length === 0) return
    setExportBusy(true)
    setError('')
    try {
      await exportApi.downloadReceiptsByIds(ids)
    } catch (e) {
      setError(apiError(e, 'Could not export.'))
    } finally {
      setExportBusy(false)
    }
  }

  function toggleSelect(id: number) {
    setSelectedIds((prev) =>
      prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]
    )
  }

  function toggleSelectAll() {
    if (!activeItems || activeItems.length === 0) return
    const allSelected = activeItems.every((it) => selectedIds.includes(it.id))
    if (allSelected) {
      setSelectedIds([])
    } else {
      setSelectedIds(activeItems.map((it) => it.id))
    }
  }

  function afterAction(message: string, keepOpen: boolean) {
    setFlash(message)
    setTimeout(() => setFlash(''), 3000)
    if (!keepOpen) setSelectedId(null)
    reload()
  }

  return (
    <div style={{ maxWidth: 1180, margin: '0 auto' }}>
      <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 16, flexWrap: 'wrap', marginBottom: 14 }}>
        <div>
          <h1 style={{ fontSize: '1.3rem', color: 'var(--navy)', marginBottom: 4 }}>Review Queue</h1>
          <div style={{ fontSize: '0.85rem', color: 'var(--muted)' }}>
            Verify, query, or adjust each submitted entry. A verified entry moves on to the Finance Manager.
          </div>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <SortModeControl value={sortMode} onChange={setSortMode} />
          <GlobalSearch />
        </div>
      </div>

      <ErrorBanner message={error} />
      {flash && (
        <div className="dams-anim-notice" style={{ background: 'var(--green-bg)', color: 'var(--green)', borderRadius: 8, padding: '8px 12px', fontSize: '0.82rem', marginBottom: 12 }}>
          {flash}
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-[340px_1fr] border border-[var(--line)] rounded-[var(--radius)] overflow-hidden bg-[var(--surface)] min-h-[68vh]">
        <div className={selectedId != null ? 'hidden lg:flex flex-col overflow-y-auto' : 'flex flex-col overflow-y-auto'}>
          <QueuePane
            type={type}
            items={activeItems}
            sortMode={sortMode}
            selectedId={selectedId}
            onType={pickType}
            onSelect={setSelectedId}
            selectedIds={selectedIds}
            onToggleSelect={toggleSelect}
            onToggleSelectAll={toggleSelectAll}
            onClearSelected={() => setSelectedIds([])}
            bulkActionLabel={type === 'expense' ? 'Verify' : 'Approve'}
            onBulkAction={type === 'expense' ? handleBulkVerify : handleBulkDirectApprove}
            bulkBusy={bulkBusy}
            receiptBucket={receiptBucket}
            cashCreditOpen={cashCreditOpen}
            cashCount={cashCount}
            creditCount={creditCount}
            claimCount={claimCount}
            onSelectClaimBucket={selectClaimBucket}
            onToggleCashCreditGroup={toggleCashCreditGroup}
            onSelectCashCreditSub={selectCashCreditSub}
            onExportSelected={type === 'receipt' && receiptBucket === 'cash' ? handleExportSelected : undefined}
            exportBusy={exportBusy}
            closedItems={activeVerified}
          />
        </div>
        <div className={selectedId == null ? 'hidden lg:block border-t lg:border-t-0 lg:border-l border-[var(--line)] p-4 sm:p-6 overflow-y-auto' : 'block border-t lg:border-t-0 lg:border-l border-[var(--line)] p-4 sm:p-6 overflow-y-auto'}>
          {selectedId == null
            ? <Overview
                type={type}
                items={activeItems ?? []}
                verifiedItems={activeVerified ?? []}
                bucket={receiptBucket}
                onBucket={setBucket}
                onSelect={setSelectedId}
                onOpenDrilldown={(statuses) => setDrilldown(statuses)}
              />
            : doc == null
              ? <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
                  <div className="lg:hidden mb-2">
                    <button type="button" onClick={() => setSelectedId(null)} style={{ ...ghostBtn, minHeight: 36, fontWeight: 700 }}>← Back to Queue</button>
                  </div>
                  {detailError ? (
                    <>
                      <ErrorBanner message={detailError} />
                      <div>
                        <button type="button" onClick={() => reload()} style={{ ...ghostBtn, minHeight: 36 }}>Retry</button>
                      </div>
                    </>
                  ) : (
                    <>
                      <Skeleton width={200} height={20} />
                      <SkeletonRows rows={5} />
                    </>
                  )}
                </div>
              : <RecordDetail type={type} doc={doc} onDone={afterAction} onBack={() => setSelectedId(null)} />}
        </div>
      </div>

      {drilldown && (
        <DrilldownModal
          type={type}
          pending={items ?? []}
          verified={verifiedItems ?? []}
          initialBucket={receiptBucket}
          initialStatuses={drilldown}
          onSelect={(id) => { setDrilldown(null); setSelectedId(id) }}
          onClose={() => setDrilldown(null)}
        />
      )}
    </div>
  )
}

// ───────────────────────────── Queue pane ─────────────────────────────

function QueuePane(props: {
  type: ReviewType
  items: ReviewQueueItem[] | null
  sortMode: SortMode
  selectedId: number | null
  onType: (t: ReviewType) => void
  onSelect: (id: number) => void
  selectedIds: number[]
  onToggleSelect: (id: number) => void
  onToggleSelectAll: () => void
  onClearSelected: () => void
  bulkActionLabel: string
  onBulkAction: () => void
  bulkBusy: boolean
  receiptBucket: ReceiptBucket
  cashCreditOpen: boolean
  cashCount: number
  creditCount: number
  claimCount: number
  onSelectClaimBucket: () => void
  onToggleCashCreditGroup: () => void
  onSelectCashCreditSub: (sub: 'cash' | 'credit') => void
  onExportSelected?: () => void
  exportBusy: boolean
  closedItems: ReviewQueueItem[] | null
}) {
  const { items } = props
  const groups = useMemo(() => groupItems(items ?? [], props.sortMode), [items, props.sortMode])
  const [closedOpen, setClosedOpen] = useState(true)
  const closed = props.closedItems ?? []
  // Bulk select/approve is reserved for the Cash bucket (receipts) and the Expenses tab's
  // ordinary bulk-verify — nowhere else does a checkbox appear.
  const showBulkCheckboxes = props.type === 'expense'
    || (props.type === 'receipt' && props.receiptBucket === 'cash')
  const bucketLabel = props.type !== 'receipt' ? 'Awaiting your review'
    : props.receiptBucket === 'cash' ? 'Cash & bank — approved when you verify, no Finance step'
      : props.receiptBucket === 'credit' ? 'Credit — status marked Credit'
        : props.receiptBucket === 'claim' ? 'Claim transactions'
          : 'Awaiting your review'
  return (
    <div style={{ display: 'flex', flexDirection: 'column' }}>
      <div style={{ display: 'flex', padding: 12, gap: 4 }}>
        {(['receipt', 'expense', 'cash'] as const).map((t) => (
          <button key={t} type="button" onClick={() => props.onType(t)}
            style={{
              flex: 1, border: '1px solid var(--line)', borderRadius: 7, padding: '7px 0',
              fontSize: '0.78rem', fontWeight: 700, cursor: 'pointer',
              background: props.type === t ? 'var(--navy)' : 'var(--surface)',
              color: props.type === t ? '#fff' : 'var(--muted)',
            }}>
            {t === 'receipt' ? 'Receipts' : t === 'expense' ? 'Expenses' : 'Cash'}
          </button>
        ))}
      </div>
      {props.type === 'receipt' && (
        <div style={{ padding: '0 12px 10px', display: 'flex', flexDirection: 'column', gap: 6 }}>
          <div style={{ display: 'flex', gap: 6 }}>
            <BucketButton
              label="Cash & bank / Credit" count={props.cashCount + props.creditCount}
              active={props.receiptBucket === 'cash' || props.receiptBucket === 'credit'}
              onClick={props.onToggleCashCreditGroup}
            />
            <BucketButton
              label="Claim Transaction" count={props.claimCount}
              active={props.receiptBucket === 'claim'}
              onClick={props.onSelectClaimBucket}
            />
          </div>
          {props.cashCreditOpen && (
            <div style={{ display: 'flex', gap: 6, paddingLeft: 12 }}>
              <BucketButton
                label="Cash & bank" count={props.cashCount} small
                active={props.receiptBucket === 'cash'}
                onClick={() => props.onSelectCashCreditSub('cash')}
                title="No claim, status isn't Credit, every line cash-mode — approve without Finance Manager review"
              />
              <BucketButton
                label="Credit" count={props.creditCount} small
                active={props.receiptBucket === 'credit'}
                onClick={() => props.onSelectCashCreditSub('credit')}
                title="Receipts whose status is marked Credit — they leave this list once the status is changed"
              />
            </div>
          )}
        </div>
      )}
      <div style={{
        padding: '4px 14px 8px', fontSize: '0.7rem', textTransform: 'uppercase', letterSpacing: '0.05em', fontWeight: 700,
        color: props.type === 'receipt' && props.receiptBucket === 'cash' ? 'var(--green)' : 'var(--faint)',
      }}>
        {bucketLabel}
        <span style={{ background: 'var(--amber-bg)', color: 'var(--amber)', borderRadius: 999, fontSize: '0.66rem', padding: '1px 7px', marginLeft: 6 }}>
          {items?.length ?? 0}
        </span>
      </div>

      {showBulkCheckboxes && items && items.length > 0 && (
        <div style={{
          display: 'flex', alignItems: 'center', justifyContent: 'space-between',
          padding: '6px 14px', borderBottom: '1px solid var(--line)', background: 'var(--bg)',
          fontSize: '0.76rem',
        }}>
          <label style={{ display: 'flex', alignItems: 'center', gap: 8, cursor: 'pointer', fontWeight: 600 }}>
            <input
              type="checkbox"
              checked={items.length > 0 && items.every((it) => props.selectedIds.includes(it.id))}
              onChange={props.onToggleSelectAll}
            />
            <span>Select All ({items.length})</span>
          </label>
          {props.selectedIds.length > 0 && (
            <span style={{ color: 'var(--navy)', fontWeight: 700 }}>
              {props.selectedIds.length} selected
            </span>
          )}
        </div>
      )}

      {items == null && <div style={{ padding: 14 }}><SkeletonRows rows={5} height={52} /></div>}
      {items != null && items.length === 0 && (
        <p style={{ padding: 14, color: 'var(--faint)', fontSize: '0.82rem' }}>Nothing waiting on you — the queue is clear.</p>
      )}

      {groups.map((g) => (
        <div key={g.heading || 'all'}>
          {g.heading && (
            <div style={{
              padding: '6px 14px', fontSize: '0.7rem', fontWeight: 800, color: 'var(--navy2)',
              background: 'var(--navy3)', textTransform: props.sortMode === 'branch' ? 'uppercase' : 'none',
            }}>
              {props.sortMode === 'date' ? fmtGroupDate(g.heading) : g.heading} · {g.rows.length}
            </div>
          )}
          {g.rows.map((it) => (
            <QueueRow
              key={it.id}
              it={it}
              selected={props.selectedId === it.id}
              onSelect={() => props.onSelect(it.id)}
              checked={showBulkCheckboxes ? props.selectedIds.includes(it.id) : undefined}
              onToggleCheck={showBulkCheckboxes ? () => props.onToggleSelect(it.id) : undefined}
            />
          ))}
        </div>
      ))}

      {/* The bulk bar closes the OPEN entries: it sits right after them, above "Closed entries" — it acts on
          the open list's selection, so it must not be pushed below the closed ones. Sticky, so it stays
          at the bottom of the screen while the open list is being scrolled. */}
      {showBulkCheckboxes && props.selectedIds.length > 0 && (
        <div style={{
          position: 'sticky', bottom: 0, zIndex: 10,
          background: 'var(--navy)', color: '#fff', padding: '10px 14px',
          display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 8,
          boxShadow: '0 -2px 10px rgba(0,0,0,0.15)',
        }}>
          <span style={{ fontSize: '0.8rem', fontWeight: 700 }}>
            {props.selectedIds.length} item{props.selectedIds.length === 1 ? '' : 's'} selected
          </span>
          <div style={{ display: 'flex', gap: 6 }}>
            <button
              type="button"
              onClick={props.onClearSelected}
              style={{ ...ghostBtn, color: '#fff', border: '1px solid rgba(255,255,255,0.3)', minHeight: 36, padding: '6px 12px', fontSize: '0.75rem' }}
            >
              Clear
            </button>
            {props.onExportSelected && (
              <button
                type="button"
                onClick={props.onExportSelected}
                disabled={props.exportBusy}
                style={{ ...ghostBtn, color: '#fff', border: '1px solid rgba(255,255,255,0.3)', minHeight: 36, padding: '6px 12px', fontSize: '0.75rem' }}
              >
                {props.exportBusy ? 'Exporting…' : 'Export'}
              </button>
            )}
            <button
              type="button"
              onClick={props.onBulkAction}
              disabled={props.bulkBusy}
              style={{
                background: 'var(--green)', color: '#fff', border: 'none', borderRadius: 6,
                padding: '6px 14px', fontSize: '0.78rem', fontWeight: 700, cursor: 'pointer', minHeight: 36,
              }}
            >
              {props.bulkBusy
                ? (props.type === 'expense' ? 'Verifying…' : 'Approving…')
                : `${props.bulkActionLabel} (${props.selectedIds.length})`}
            </button>
          </div>
        </div>
      )}

      {closed.length > 0 && (
        <div style={{ marginTop: 18, borderTop: '1px solid var(--line)' }}>
          <button
            type="button"
            onClick={() => setClosedOpen((o) => !o)}
            aria-expanded={closedOpen}
            style={{
              width: '100%', display: 'flex', alignItems: 'center', gap: 8, textAlign: 'left',
              padding: '12px 14px 8px', border: 'none', background: 'transparent', cursor: 'pointer',
              fontSize: '0.7rem', textTransform: 'uppercase', letterSpacing: '0.05em',
              color: 'var(--faint)', fontWeight: 700,
            }}
          >
            <span style={{
              display: 'inline-block', transition: 'transform var(--dur) var(--ease)',
              transform: closedOpen ? 'rotate(90deg)' : 'none',
            }}>▶</span>
            <span style={{ color: 'var(--red)' }}>Closed entries</span>
            <span style={{ background: 'var(--red-bg)', color: 'var(--red)', borderRadius: 999, fontSize: '0.66rem', padding: '1px 7px' }}>
              {closed.length}
            </span>
            <span style={{ marginLeft: 'auto', textTransform: 'none', letterSpacing: 0, fontWeight: 500 }}>
              verified / approved
            </span>
          </button>
          {closedOpen && closed.map((it) => (
            <QueueRow
              key={`closed-${it.id}`}
              it={it}
              closed
              selected={props.selectedId === it.id}
              onSelect={() => props.onSelect(it.id)}
            />
          ))}
        </div>
      )}

    </div>
  )
}

function BucketButton(props: { label: string; count: number; active: boolean; onClick: () => void; small?: boolean; title?: string }) {
  return (
    <button
      type="button"
      onClick={props.onClick}
      title={props.title}
      style={{
        flex: 1, border: '1px solid var(--line)', borderRadius: 7,
        padding: props.small ? '5px 0' : '6px 0',
        fontSize: props.small ? '0.72rem' : '0.74rem', fontWeight: 700, cursor: 'pointer',
        background: props.active ? 'var(--green-bg)' : 'transparent',
        color: props.active ? 'var(--green)' : 'var(--muted)',
        display: 'flex', alignItems: 'center', justifyContent: 'center', gap: 5,
      }}
    >
      {props.active ? `✓ ${props.label}` : props.label}
      <span style={{
        background: props.active ? 'var(--green)' : 'var(--amber-bg)',
        color: props.active ? '#fff' : 'var(--amber)',
        borderRadius: 999, fontSize: '0.64rem', fontWeight: 800, padding: '1px 6px',
      }}>
        {props.count}
      </span>
    </button>
  )
}

export function QueueRow({
  it,
  selected,
  onSelect,
  checked,
  onToggleCheck,
  closed,
}: {
  it: ReviewQueueItem
  selected: boolean
  onSelect: () => void
  checked?: boolean
  onToggleCheck?: () => void
  /** Already verified/approved — shown read-only under "Closed entries". */
  closed?: boolean
}) {
  return (
    <div
      style={{
        borderBottom: '1px solid var(--line)',
        borderLeft: `3px solid ${selected ? 'var(--navy)' : 'transparent'}`,
        background: selected ? 'var(--navy3)' : 'transparent',
        display: 'flex',
        alignItems: 'stretch',
        minHeight: 44,
        opacity: closed && !selected ? 0.72 : 1,
      }}
    >
      {onToggleCheck && (
        <div
          onClick={(e) => {
            e.stopPropagation()
            onToggleCheck()
          }}
          style={{
            padding: '12px 0 12px 12px',
            display: 'flex',
            alignItems: 'flex-start',
            cursor: 'pointer',
          }}
        >
          <input
            type="checkbox"
            checked={Boolean(checked)}
            onChange={() => {}}
            style={{ cursor: 'pointer', marginTop: 2 }}
          />
        </div>
      )}
      <button
        type="button"
        onClick={onSelect}
        style={{
          flex: 1,
          textAlign: 'left',
          border: 'none',
          background: 'transparent',
          cursor: 'pointer',
          padding: '12px 14px',
          display: 'flex',
          flexDirection: 'column',
          gap: 3,
          width: '100%',
          minWidth: 0,
        }}
      >
        <div style={{ display: 'flex', alignItems: 'center', gap: 7 }}>
          <span style={{ fontFamily: 'Consolas, monospace', fontSize: '0.7rem', fontWeight: 700, color: 'var(--navy2)' }}>
            {it.documentNo ?? 'draft'}
          </span>
          {closed && (
            <span style={{
              fontSize: '0.6rem', fontWeight: 800, letterSpacing: '0.03em', textTransform: 'uppercase',
              padding: '1px 6px', borderRadius: 4, background: 'var(--green-bg)', color: 'var(--green)',
            }}>
              {it.workflowStatus === 'VERIFIED' ? 'Verified' : it.workflowStatus === 'CLOSED' ? 'Closed' : 'Approved'}
            </span>
          )}
          <span style={{ marginLeft: 'auto', fontSize: '0.68rem', color: 'var(--faint)' }}>{it.branchCode}</span>
        </div>
        <div style={{ fontSize: '0.85rem', fontWeight: 600 }}>{it.partyName}</div>
        <div style={{ fontSize: '0.74rem', color: 'var(--muted)' }}>
          {it.categoryName} · <strong style={{ fontVariantNumeric: 'tabular-nums' }}>{inr(it.amount)}</strong>
        </div>
        {(it.workflowStatus === 'FM_QUERIED' || it.changedByCashier || it.overLimit || it.hasOverride || it.preApproved) && (
          <div style={{ display: 'flex', gap: 5, marginTop: 2, flexWrap: 'wrap' }}>
            {it.workflowStatus === 'FM_QUERIED' && <Tag>Queried by Finance</Tag>}
            {it.changedByCashier && <Tag>Changed by cashier</Tag>}
            {it.hasOverride && <Tag>Overridden</Tag>}
            {it.overLimit && <Tag>Above limit</Tag>}
            {it.preApproved && <Tag>Pre-approved by FM</Tag>}
          </div>
        )}
      </button>
    </div>
  )
}

// ───────────────────────────── Overview panel ─────────────────────────────

const BUCKET_CHIPS: { v: ReceiptBucket; label: string }[] = [
  { v: 'awaiting', label: 'All' },
  { v: 'cash', label: 'Cash & bank' },
  { v: 'credit', label: 'Credit' },
  { v: 'claim', label: 'Claim' },
]

const panel = statPanel

function Overview(props: {
  type: ReviewType
  items: ReviewQueueItem[]
  verifiedItems: ReviewQueueItem[]
  bucket: ReceiptBucket
  onBucket: (b: ReceiptBucket) => void
  onSelect: (id: number) => void
  /** Each box opens the full table, pre-filtered to the statuses that box counts. */
  onOpenDrilldown: (statuses: DrillStatus[]) => void
}) {
  const { items, verifiedItems } = props
  const pendingTotal = items.reduce((a, r) => a + r.amount, 0)
  const closedTotal = verifiedItems.reduce((a, r) => a + r.amount, 0)
  const allCount = items.length + verifiedItems.length
  const pendingShare = allCount === 0 ? 0 : items.length / allCount

  const byBranch = useMemo(() => {
    const m = new Map<string, { pending: number; closed: number }>()
    const bump = (code: string, key: 'pending' | 'closed') => {
      const row = m.get(code) ?? { pending: 0, closed: 0 }
      row[key] += 1
      m.set(code, row)
    }
    items.forEach((r) => bump(r.branchCode, 'pending'))
    verifiedItems.forEach((r) => bump(r.branchCode, 'closed'))
    const max = Math.max(1, ...[...m.values()].map((v) => v.pending + v.closed))
    return [...m.entries()]
      .sort((a, b) => b[1].pending - a[1].pending || a[0].localeCompare(b[0]))
      .map(([code, v]) => ({ code, ...v, max }))
  }, [items, verifiedItems])

  const label = props.type === 'receipt' ? 'receipts' : props.type === 'expense' ? 'expenses' : 'cash movements'
  const bucketName = props.type === 'receipt' && props.bucket !== 'awaiting'
    ? BUCKET_CHIPS.find((c) => c.v === props.bucket)?.label
    : null
  const avg = (sum: number, n: number) => (n === 0 ? '—' : inr(Math.round(sum / n)))

  return (
    <div>
      <div style={{ display: 'flex', alignItems: 'flex-end', justifyContent: 'space-between', gap: 12, flexWrap: 'wrap', marginBottom: 16 }}>
        <div>
          <h2 style={{ fontSize: '1.1rem', color: 'var(--navy)' }}>Accountant overview</h2>
          <div style={{ fontSize: '0.82rem', color: 'var(--muted)' }}>
            Reviewing {label}{bucketName ? ` · ${bucketName} only` : ''}
          </div>
        </div>
        {props.type === 'receipt' && (
          <div role="group" aria-label="Filter receipts" style={{ display: 'flex', border: '1px solid var(--line)', borderRadius: 8, overflow: 'hidden' }}>
            {BUCKET_CHIPS.map((c) => (
              <button key={c.v} type="button" onClick={() => props.onBucket(c.v)} aria-pressed={props.bucket === c.v}
                style={{
                  border: 'none', padding: '7px 12px', fontSize: '0.76rem', fontWeight: 700, cursor: 'pointer', minHeight: 34,
                  background: props.bucket === c.v ? 'var(--navy)' : 'var(--surface)',
                  color: props.bucket === c.v ? '#fff' : 'var(--muted)',
                }}>
                {c.label}
              </button>
            ))}
          </div>
        )}
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 190px), 1fr))', gap: 12, marginBottom: 14 }}>
        <StatBox accent="var(--amber)" label="Pending with you" value={String(items.length)}
          note={`${items.length === 1 ? 'entry' : 'entries'} still need your verify or query`}
          share={pendingShare} onClick={() => props.onOpenDrilldown(['pending'])} />
        <StatBox accent="var(--amber)" label="Pending value" value={inr(pendingTotal)}
          note={`avg ${avg(pendingTotal, items.length)} per entry`}
          onClick={() => props.onOpenDrilldown(['pending'])} />
        <StatBox accent="var(--green)" label="Closed by you" value={String(verifiedItems.length)}
          note="verified or approved — with the FM or done"
          share={allCount === 0 ? 0 : 1 - pendingShare} onClick={() => props.onOpenDrilldown(['verified', 'closed'])} />
        <StatBox accent="var(--green)" label="Closed value" value={inr(closedTotal)}
          note={`avg ${avg(closedTotal, verifiedItems.length)} per entry`}
          onClick={() => props.onOpenDrilldown(['verified', 'closed'])} />
      </div>

      {byBranch.length > 0 && (
        <div style={{ ...panel, marginBottom: 14 }}>
          <div style={{ display: 'flex', alignItems: 'baseline', justifyContent: 'space-between', marginBottom: 10, gap: 10, flexWrap: 'wrap' }}>
            <h3 style={{ fontSize: '0.9rem', fontWeight: 700 }}>By branch</h3>
            <span style={{ fontSize: '0.72rem', color: 'var(--faint)', display: 'flex', gap: 12 }}>
              <Legend color="var(--amber)" text="pending" />
              <Legend color="var(--green)" text="closed" />
            </span>
          </div>
          {byBranch.map((b) => (
            <div key={b.code} style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '5px 0', fontSize: '0.82rem' }}>
              <span style={{ width: 46, fontWeight: 600, color: 'var(--muted)' }}>{b.code}</span>
              <span style={{ flex: 1, background: 'var(--bg)', borderRadius: 999, height: 8, overflow: 'hidden', display: 'flex' }}>
                <span style={{ height: '100%', width: `${(b.pending / b.max) * 100}%`, background: 'var(--amber)' }} />
                <span style={{ height: '100%', width: `${(b.closed / b.max) * 100}%`, background: 'var(--green)', opacity: 0.55 }} />
              </span>
              <span style={{ minWidth: 64, textAlign: 'right', fontVariantNumeric: 'tabular-nums', color: 'var(--muted)' }}>
                <strong style={{ color: 'var(--ink)' }}>{b.pending}</strong> / {b.closed}
              </span>
            </div>
          ))}
        </div>
      )}

      {items.length === 0 ? (
        <div style={{ ...panel, color: 'var(--faint)', fontSize: '0.85rem', textAlign: 'center' }}>
          Nothing waiting on you right now — the {bucketName ? `${bucketName.toLowerCase()} ` : ''}{label} queue is clear.
        </div>
      ) : (
        <div style={{ ...panel }}>
          <h3 style={{ fontSize: '0.9rem', fontWeight: 700, marginBottom: 2 }}>Needs your attention</h3>
          <div style={{ fontSize: '0.74rem', color: 'var(--faint)', marginBottom: 8 }}>oldest first · click to open</div>
          {items.slice(0, 6).map((r) => (
            <button key={r.id} type="button" onClick={() => props.onSelect(r.id)}
              style={{
                display: 'flex', alignItems: 'center', gap: 12, width: '100%', textAlign: 'left',
                border: 'none', borderTop: '1px solid var(--line)', background: 'transparent',
                padding: '10px 0', cursor: 'pointer', fontSize: '0.84rem',
              }}>
              <span style={{ fontFamily: 'Consolas, monospace', fontSize: '0.72rem', color: 'var(--navy2)' }}>{r.documentNo ?? 'draft'}</span>
              <span style={{ flex: 1, fontWeight: 700, minWidth: 0, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{r.partyName}</span>
              <span style={{ fontWeight: 700, fontVariantNumeric: 'tabular-nums' }}>{inr(r.amount)}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

function Legend({ color, text }: { color: string; text: string }) {
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
      <span style={{ width: 8, height: 8, borderRadius: 2, background: color }} />
      {text}
    </span>
  )
}

// ───────────────────────────── Drill-down: pending vs verified ─────────────────────────────

const STATUS_CHIPS: { v: DrillStatus; label: string; tone: 'amber' | 'gray' | 'green' }[] = [
  { v: 'pending', label: 'Pending', tone: 'amber' },
  { v: 'verified', label: 'Verified', tone: 'gray' },
  { v: 'closed', label: 'Closed', tone: 'green' },
]

function DrilldownModal(props: {
  type: ReviewType
  pending: ReviewQueueItem[]
  verified: ReviewQueueItem[]
  initialBucket: ReceiptBucket
  initialStatuses: DrillStatus[]
  onSelect: (id: number) => void
  onClose: () => void
}) {
  const [branch, setBranch] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [bucket, setBucket] = useState<ReceiptBucket>(props.type === 'receipt' ? props.initialBucket : 'awaiting')
  const [statuses, setStatuses] = useState<DrillStatus[]>(props.initialStatuses)

  const combined = useMemo(
    () => [
      ...props.pending.map((it) => ({ ...it, bucket: 'pending' as DrillStatus })),
      // "Verified" = with the FM; "Closed" = approved (or an expense the Accountant closed).
      ...props.verified.map((it) => ({ ...it, bucket: (it.workflowStatus === 'VERIFIED' ? 'verified' : 'closed') as DrillStatus })),
    ],
    [props.pending, props.verified],
  )
  const branches = useMemo(() => [...new Set(combined.map((it) => it.branchCode))].sort(), [combined])

  const filtered = useMemo(() => combined.filter((it) => {
    if (statuses.length > 0 && !statuses.includes(it.bucket)) return false
    if (props.type === 'receipt' && !inBucket(it, bucket)) return false
    if (branch && it.branchCode !== branch) return false
    const day = it.submittedAt ? it.submittedAt.slice(0, 10) : null
    if ((from || to) && !day) return false
    if (from && day! < from) return false
    if (to && day! > to) return false
    return true
  }), [combined, statuses, bucket, props.type, branch, from, to])

  const total = filtered.reduce((a, r) => a + r.amount, 0)
  const label = props.type === 'receipt' ? 'receipts' : props.type === 'expense' ? 'expenses' : 'cash movements'
  const toggleStatus = (s: DrillStatus) =>
    setStatuses((cur) => (cur.includes(s) ? cur.filter((x) => x !== s) : [...cur, s]))
  const anyFilter = branch || from || to || statuses.length > 0 || bucket !== 'awaiting'
  const chip = (active: boolean) => ({
    border: '1px solid var(--line)', borderRadius: 999, padding: '5px 12px', minHeight: 32,
    fontSize: '0.76rem', fontWeight: 700, cursor: 'pointer',
    background: active ? 'var(--navy)' : 'var(--surface)',
    color: active ? '#fff' : 'var(--muted)',
  })

  // Export to Excel (rev 67): exactly the rows shown, in this order — the server adds each
  // transaction's settlement / expense lines. The filters opened from the tile are the default.
  const [exportBusy, setExportBusy] = useState(false)
  const [exportError, setExportError] = useState('')
  async function handleExport() {
    setExportBusy(true)
    setExportError('')
    const name = [
      label.replace(' ', '-'),
      props.type === 'receipt' && bucket !== 'awaiting' ? bucket : '',
      [...statuses].sort().join('-'),
      branch,
      from || to ? `${from || 'start'}-to-${to || istToday()}` : '',
    ].filter(Boolean).join('_')
    try {
      await exportApi.downloadReviewList(props.type, filtered.map((it) => it.id), `${name}.csv`)
    } catch (e) {
      setExportError(apiError(e, 'Could not export. Please try again.'))
    } finally {
      setExportBusy(false)
    }
  }

  return (
    <Modal
      title={`Pending & closed — ${label}`}
      subtitle="click a row to open it"
      onClose={props.onClose}
      maxWidth={820}
      footer={
        <>
          <span style={{ marginRight: 'auto', alignSelf: 'center', fontSize: '0.74rem', color: 'var(--faint)' }}>
            {filtered.length === 0
              ? 'Nothing to export'
              : `Exports the ${filtered.length} shown${props.type === 'receipt' ? ', with every settlement line' : props.type === 'expense' ? ', with every expense line' : ''}`}
          </span>
          <button
            type="button"
            onClick={handleExport}
            disabled={exportBusy || filtered.length === 0}
            style={{ ...primaryBtn(exportBusy || filtered.length === 0), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 6 }}
          >
            <FileSpreadsheet className="w-4 h-4" />
            {exportBusy ? 'Exporting…' : 'Export to Excel'}
          </button>
        </>
      }
    >
      <ErrorBanner message={exportError} />
      <div style={{ display: 'flex', gap: 14, flexWrap: 'wrap', marginBottom: 10 }}>
        {props.type === 'receipt' && (
          <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'center' }}>
            <span style={{ fontSize: '0.72rem', color: 'var(--faint)', fontWeight: 700, textTransform: 'uppercase' }}>Type</span>
            {BUCKET_CHIPS.map((c) => (
              <button key={c.v} type="button" aria-pressed={bucket === c.v} onClick={() => setBucket(c.v)} style={chip(bucket === c.v)}>
                {c.label}
              </button>
            ))}
          </div>
        )}
        <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'center' }}>
          <span style={{ fontSize: '0.72rem', color: 'var(--faint)', fontWeight: 700, textTransform: 'uppercase' }}>Status</span>
          {STATUS_CHIPS.map((c) => (
            <button key={c.v} type="button" aria-pressed={statuses.includes(c.v)} onClick={() => toggleStatus(c.v)} style={chip(statuses.includes(c.v))}>
              {c.label}
            </button>
          ))}
        </div>
      </div>
      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', marginBottom: 14 }}>
        <select value={branch} onChange={(e) => setBranch(e.target.value)} style={{ ...inputStyle, width: 'auto' }}>
          <option value="">All branches</option>
          {branches.map((b) => <option key={b} value={b}>{b}</option>)}
        </select>
        <input type="date" value={from} onChange={(e) => setFrom(e.target.value)} style={{ ...inputStyle, width: 'auto' }} title="Submitted from" />
        <input type="date" value={to} onChange={(e) => setTo(e.target.value)} style={{ ...inputStyle, width: 'auto' }} title="Submitted to" />
        {anyFilter && (
          <button type="button" onClick={() => { setBranch(''); setFrom(''); setTo(''); setStatuses([]); setBucket('awaiting') }} style={{ ...ghostBtn, minHeight: 36 }}>
            Clear filters
          </button>
        )}
      </div>

      {filtered.length === 0 ? (
        <div style={{ padding: '18px 4px', fontSize: '0.84rem', color: 'var(--muted)', textAlign: 'center' }}>
          Nothing matches these filters.
        </div>
      ) : (
        <>
          <div style={{ overflowX: 'auto' }}>
            <table style={{ width: '100%', minWidth: 560, borderCollapse: 'collapse', fontSize: '0.82rem' }}>
              <thead>
                <tr>
                  <th style={{ ...th, position: 'sticky', top: 0, background: 'var(--surface)', zIndex: 1 }}>Date</th>
                  <th style={{ ...th, position: 'sticky', top: 0, background: 'var(--surface)', zIndex: 1 }}>Doc</th>
                  <th style={{ ...th, position: 'sticky', top: 0, background: 'var(--surface)', zIndex: 1 }}>Party</th>
                  <th style={{ ...th, position: 'sticky', top: 0, background: 'var(--surface)', zIndex: 1 }}>Branch</th>
                  <th style={{ ...th, position: 'sticky', top: 0, background: 'var(--surface)', zIndex: 1 }}>Status</th>
                  <th style={{ ...th, textAlign: 'right', position: 'sticky', top: 0, background: 'var(--surface)', zIndex: 1 }}>Amount</th>
                </tr>
              </thead>
              <tbody>
                {filtered.map((it) => (
                  <tr
                    key={`${it.type}-${it.id}`}
                    role="button"
                    tabIndex={0}
                    onClick={() => props.onSelect(it.id)}
                    onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); props.onSelect(it.id) } }}
                    style={{ cursor: 'pointer' }}
                    onMouseEnter={(e) => { e.currentTarget.style.background = 'var(--navy3)' }}
                    onMouseLeave={(e) => { e.currentTarget.style.background = 'transparent' }}
                  >
                    <td style={td}>{it.submittedAt ? fmtDate(it.submittedAt) : '—'}</td>
                    <td style={{ ...td, fontFamily: 'Consolas, monospace', fontSize: '0.76rem' }}>{it.documentNo ?? 'draft'}</td>
                    <td style={td}>{it.partyName}</td>
                    <td style={td}>{it.branchCode}</td>
                    <td style={td}>
                      <Badge tone={STATUS_CHIPS.find((c) => c.v === it.bucket)?.tone ?? 'gray'}>
                        {STATUS_CHIPS.find((c) => c.v === it.bucket)?.label}
                      </Badge>
                    </td>
                    <td style={{ ...td, textAlign: 'right', fontWeight: 700, fontVariantNumeric: 'tabular-nums' }}>{inr(it.amount)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div style={{
            display: 'flex', justifyContent: 'space-between', alignItems: 'center',
            padding: '12px 4px 2px', marginTop: 8, borderTop: '2px solid var(--line)',
          }}>
            <span style={{ fontSize: '0.78rem', color: 'var(--muted)' }}>{filtered.length} entr{filtered.length === 1 ? 'y' : 'ies'}</span>
            <span style={{ fontSize: '0.98rem', fontWeight: 700, fontVariantNumeric: 'tabular-nums' }}>{inr(total)}</span>
          </div>
        </>
      )}
    </Modal>
  )
}

// ───────────────────────────── Record detail ─────────────────────────────

function RecordDetail(props: {
  type: ReviewType
  doc: DetailDoc
  onDone: (message: string, keepOpen: boolean) => void
  onBack?: () => void
}) {
  const { type, doc } = props
  const cash = type === 'cash'
  const expense = !cash && 'expenseCategoryName' in doc
  const wf = doc.workflowStatus
  const docNo = doc.documentNo ?? 'draft'

  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [box, setBox] = useState<'query' | null>(null)
  const [boxText, setBoxText] = useState('')
  const [statusOptions, setStatusOptions] = useState<MasterRow[]>([])
  const [addPayment, setAddPayment] = useState(false)

  // Only receipts carry a job-card business status; expenses and cash have their own.
  const receipt = !cash && !expense ? (doc as ReceiveDocument) : null

  // rev 58 — a reviewer may also change an expense's own business status, in the open states.
  const expenseStatusEditable = expense && EXPENSE_STATUS_EDITABLE.has(wf)
  const currentStatusId = (doc as { businessStatusId?: number }).businessStatusId

  useEffect(() => {
    setStatusOptions([])
    if (!receipt && !expenseStatusEditable) return
    let live = true
    const load = receipt ? mastersApi.listSelectable('receive-statuses') : mastersApi.list('expense-statuses')
    load
      .then(({ data }) => live && setStatusOptions(
        receipt ? data : data.filter((s) => s.active || s.id === currentStatusId)))
      .catch((e) => live && setError(apiError(e, 'Could not load the status list.')))
    return () => { live = false }
  }, [receipt, expenseStatusEditable, currentStatusId])

  const { user } = useAuth()
  // Maker-checker mirror: the server refuses these actions when you created or last
  // touched the entry — hiding them avoids a dead-end click (server stays authoritative).
  // An Owner is exempt (rev 59) — see isMakerOf.
  const isMaker = isMakerOf(user, doc)
  const canReview = wf === 'SUBMITTED' && !isMaker
  // FM sent it back (rev 49) — fix it with the same override tools, then resend to the FM.
  // The Cashier is never involved in this path.
  const canResendToFm = wf === 'FM_QUERIED' && !isMaker
  // rev 61 — an expense marked Transfer to Claim is closed by the Finance Manager (Close Claim),
  // so the Accountant's job on it ends at Verify. The server refuses the close too.
  const claimExpense = !!expense && !!(doc as { businessStatusTriggersClaim?: boolean }).businessStatusTriggersClaim
  const canClose = expense && (wf === 'VERIFIED' || wf === 'APPROVED') && !isMaker && !claimExpense
  const overLimit = expense ? (doc as { overLimit: boolean }).overLimit : false
  // rev 53 — an FM pre-approval that still covers the total counts as that approval: the
  // Accountant closes it after verifying, with no second trip to the FM.
  const preApproved = expense ? (doc as { preApprovalCovers: boolean }).preApprovalCovers : false
  // rev 54 — over a limit, or a status flagged "requires FM approval".
  const needsFm = expense ? (doc as { needsFmApproval: boolean }).needsFmApproval : false
  const closeBlocked = needsFm && wf !== 'APPROVED' && !preApproved
  // rev 49: an Accountant may add a payment too, same window as the override tools —
  // while they're actively reviewing it, not after it's moved on.
  const canAddPayment = receipt != null && (canReview || canResendToFm)
  // rev 103 — once the cashier has handed it over (any reviewed state) the Accountant may fix a wrong date.
  const canCorrectDate = dateCorrectable(wf) && !isMaker

  async function run(fn: () => Promise<unknown>, message: string, keepOpen = false): Promise<void> {
    await runOk(fn, message, keepOpen)
  }

  /** Same as run, but says whether it worked — the "Correct date" editor stays open when it did not. */
  async function runOk(fn: () => Promise<unknown>, message: string, keepOpen = false): Promise<boolean> {
    setBusy(true)
    setError('')
    try {
      await fn()
      props.onDone(message, keepOpen)
      return true
    } catch (e) {
      setError(apiError(e, 'The action could not be completed.'))
      return false
    } finally {
      setBusy(false)
    }
  }

  // While the Query / Reject box is open every forward action is disabled, so a mis-click
  // cannot verify / close the document instead of sending it back (user report).
  const queryOpen = box != null

  function submitBox() {
    const text = boxText.trim()
    if (!text) { setError('Type the question for the cashier'); return }
    run(() => reviewApi.query(type, doc.id, text), `${docNo} queried — sent back to the cashier`)
  }

  return (
    <div>
      {props.onBack && (
        <div className="lg:hidden mb-3">
          <button
            type="button"
            onClick={props.onBack}
            style={{ ...ghostBtn, minHeight: 36, display: 'inline-flex', alignItems: 'center', gap: 6, fontWeight: 700 }}
          >
            ← Back to Queue
          </button>
        </div>
      )}
      <ErrorBanner message={error} />
      {cash
        ? (
          <CashRecordCard
            doc={doc as CashDocument}
            canCorrectDate={canCorrectDate}
            busy={busy}
            onError={setError}
            onCorrectDate={(newDate, reason) => runOk(
              () => reviewApi.correctCashDate(doc.id, newDate, reason),
              `${docNo} — date corrected to ${newDate}; the old date stays in the history`, true)}
          />
        )
        : (
          <RecordCard
            doc={doc as AnyDoc}
            canOverride={canReview || canResendToFm}
            canCorrectDate={canCorrectDate}
            onCorrectDate={(lineNo, newDate, reason) => runOk(
              () => reviewApi.correctLineDate(type as 'receipt' | 'expense', doc.id, lineNo, newDate, reason),
              `Line ${lineNo} — date corrected to ${newDate}; the old date stays in the history`, true)}
            canUploadDocs
            busy={busy}
            onError={setError}
            onOverride={(lineNo, amount, reason) =>
              run(() => reviewApi.overrideLine(type, doc.id, lineNo, amount, reason),
                `Line ${lineNo} overridden — shows on this record permanently`, true)}
            statusOptions={(receipt || expenseStatusEditable) && statusOptions.length ? statusOptions : undefined}
            onStatusChange={receipt
              ? (statusId) => run(
                () => jobCardsApi.patch(receipt.jobCardId, { businessStatusId: statusId }),
                `${docNo} — status updated`, true)
              : expenseStatusEditable
                ? (statusId) => run(
                  () => reviewApi.changeExpenseStatus(doc.id, statusId),
                  `${docNo} — status updated`, true)
                : undefined}
            onOverrideInvoice={receipt
              ? (amount, reason) => run(
                () => reviewApi.overrideInvoiceAmount(receipt.id, amount, reason),
                `${docNo} — invoice amount overridden`, true)
              : undefined}
          />
        )}

      {claimExpense && wf !== 'CLOSED' && wf !== 'REJECTED' && (
        <div style={{ ...card, background: 'var(--purple-bg, #EFE7FB)', borderColor: '#D9C7EF', marginBottom: 14, fontSize: '0.82rem' }}>
          <strong>Transfer to Claim.</strong>{' '}
          {wf === 'VERIFIED' || wf === 'APPROVED'
            ? 'You have verified this — the Finance Manager closes the claim and records the final amount. Nothing more for you unless they query it back.'
            : 'After you verify it, it goes to the Finance Manager, who closes the claim and records the final amount recovered. You do not close it.'}
        </div>
      )}

      {canResendToFm && (
        <div style={{ ...card, background: 'var(--amber-bg)', borderColor: '#EAD3AE', marginBottom: 14, fontSize: '0.82rem' }}>
          <strong>Queried by Finance.</strong> See their note in the History below. Fix it with the
          Override tools above if needed, then resend it straight back to them.
        </div>
      )}

      {!canReview && !canClose && !canResendToFm ? (
        <div style={{ ...card, textAlign: 'center', color: 'var(--faint)', fontSize: '0.84rem' }}>
          {isMaker
            ? <MakerBlockedNote doc={doc} step="ACCOUNTANT" />
            : 'No action needed from you right now.'}
        </div>
      ) : (
        <div style={{ ...card }}>
          {box && (
            <QueryRejectBox
              kind={box}
              text={boxText}
              busy={busy}
              onText={setBoxText}
              onCancel={() => { setBox(null); setBoxText(''); setError('') }}
              onSubmit={submitBox}
            />
          )}
          <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', flexWrap: 'wrap' }}>
            {canAddPayment && (
              <button type="button" onClick={() => setAddPayment(true)} disabled={busy || queryOpen}
                title={queryOpen ? 'Send or cancel the Query first' : undefined}
                style={{ ...ghostBtn, minHeight: 36 }}>Add Payment</button>
            )}
            {canReview && (
              <>
                <button type="button" onClick={() => { setBox(box === 'query' ? null : 'query'); setBoxText(''); setError('') }}
                  style={{ ...ghostBtn, color: 'var(--amber)', minHeight: 36 }}>Query</button>
                <button type="button" onClick={() => run(() => reviewApi.verify(type, doc.id, seenDoc(doc)),
                  // rev 74: an expense that needs no FM step closes itself the moment it is verified.
                  expense && !claimExpense && !(needsFm && !preApproved)
                    ? `${docNo} verified and closed`
                    : `${docNo} verified — moved to Finance Manager`)}
                  disabled={busy || queryOpen} title={queryOpen ? 'Send or cancel the Query first' : undefined}
                  style={{ ...primaryBtn(busy || queryOpen), minHeight: 36 }}>Verify</button>
              </>
            )}
            {canResendToFm && (
              <button type="button" onClick={() => run(() => reviewApi.resubmitToFm(type, doc.id), `${docNo} resent to the Finance Manager`)}
                disabled={busy || queryOpen} title={queryOpen ? 'Send or cancel the Query first' : undefined}
                style={{ ...primaryBtn(busy || queryOpen), minHeight: 36 }}>Resend to Finance</button>
            )}
            {canClose && (
              <button type="button" onClick={() => run(() => reviewApi.closeExpense(doc.id), `${docNo} closed`)}
                disabled={busy || closeBlocked || queryOpen}
                style={{ ...primaryBtn(busy || closeBlocked || queryOpen), minHeight: 36 }}
                title={queryOpen ? 'Send or cancel the Query first' : closeBlocked ? (overLimit ? 'Over-limit expense' : 'This status') + ' — needs Finance Manager approval first' : undefined}>
                Close expense
              </button>
            )}
          </div>
        </div>
      )}

      {addPayment && receipt && (
        <AddPaymentModal
          receiptId={receipt.id}
          customerName={receipt.customerName ?? ''}
          jobReference={receipt.jobCardReference}
          documentNo={receipt.documentNo}
          balanceDue={receipt.pendingAmount}
          isClaim={receipt.isClaim}
          onClose={() => setAddPayment(false)}
          onDone={() => { setAddPayment(false); props.onDone(`${docNo} — payment added`, true) }}
        />
      )}
    </div>
  )
}

/** rev 110 — the submit time and total on the open card, computed the same way as the queue row. */
function seenDoc(doc: object) {
  const d = doc as {
    submittedAt?: string | null; amount?: number; invoiceAmount?: number | null; totalAmount?: number; totalReceived?: number
  }
  const total = d.amount ?? d.totalAmount ?? (d.totalReceived && d.totalReceived > 0 ? d.totalReceived : d.invoiceAmount ?? 0)
  return { submittedAt: d.submittedAt ?? null, amount: total }
}
