import { useCallback, useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { receiptsApi, type ReceiveDocument } from '../api/receipts'
import { expensesApi, type ExpenseDocument } from '../api/expenses'
import { cashApi, type CashDocument } from '../api/cash'
import { reviewApi, type FmQueue, type ReviewQueueItem, type ReviewType } from '../api/review'
import { jobCardsApi } from '../api/jobCards'
import { mastersApi, type MasterRow } from '../api/masters'
import { card, ErrorBanner, ghostBtn, primaryBtn, inputStyle, Modal, Skeleton, SkeletonRows, inr, fmtDateShort } from '../shell/ui'
import { RecordCard, CashRecordCard, QueryRejectBox, Tag, apiError, dateCorrectable, EXPENSE_STATUS_EDITABLE, isMakerOf, MakerBlockedNote, type AnyDoc } from '../review/reviewShared'
import GlobalSearch from '../shared/GlobalSearch'
import { useAuth } from '../auth/useAuth'
import AiClaimBanner from './AiClaimBanner'
import ExpenseRequestBanner from './ExpenseRequestBanner'
import ClaimsSummaryCard from '../shared/ClaimsSummaryCard'
import { useRiskMap, RiskDot } from '../review/AiRiskBadge'
import SortModeControl, { groupItems, type SortMode } from '../review/SortModeControl'
import { StatBox } from '../review/StatBox'

/**
 * Finance Manager queue (intial ui prototypes/review-close.html, FM view). Approve / query /
 * reject verified entries; close warranty / AMC / CG claims with an optional final override.
 * No Accountant/FM toggle — a logged-in FM sees only this.
 */

const EMPTY: FmQueue = { awaitingApproval: [], openClaims: [], recentlyClosed: [] }

type DetailDoc = AnyDoc | CashDocument

export type AgingBucket = 'all' | '0-30' | '31-60' | '61-90' | '90+'

export function claimAgeDays(submittedAt: string | null): number {
  if (!submittedAt) return 0
  const ms = Date.now() - new Date(submittedAt).getTime()
  return Math.max(0, Math.floor(ms / (1000 * 60 * 60 * 24)))
}

export function getAgingBucket(days: number): '0-30' | '31-60' | '61-90' | '90+' {
  if (days <= 30) return '0-30'
  if (days <= 60) return '31-60'
  if (days <= 90) return '61-90'
  return '90+'
}

export function AgingBadge({ days }: { days: number }) {
  const bucket = getAgingBucket(days)
  const bg = bucket === '0-30' ? 'var(--green-bg, #DCFCE7)' : bucket === '31-60' ? 'var(--amber-bg, #FEF3C7)' : bucket === '61-90' ? '#FFEDD5' : '#FEE2E2'
  const color = bucket === '0-30' ? 'var(--green, #166534)' : bucket === '31-60' ? 'var(--amber, #B45309)' : bucket === '61-90' ? '#C2410C' : '#991B1B'

  return (
    <span style={{
      fontSize: '0.66rem',
      fontWeight: 800,
      padding: '2px 7px',
      borderRadius: 4,
      background: bg,
      color: color,
      display: 'inline-flex',
      alignItems: 'center',
      gap: 3,
    }}>
      ⏱️ {days}d{bucket === '90+' ? ' · Critical' : ''}
    </span>
  )
}

export default function FmQueuePage() {
  const navigate = useNavigate()
  const [type, setType] = useState<ReviewType>('receipt')
  const [queue, setQueue] = useState<FmQueue>(EMPTY)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [doc, setDoc] = useState<DetailDoc | null>(null)
  const [error, setError] = useState('')
  const [flash, setFlash] = useState('')
  const [tick, setTick] = useState(0)
  const [claimBucket, setClaimBucket] = useState<AgingBucket>('all')
  const [sortMode, setSortMode] = useState<SortMode>('date')
  // rev 53 — over-limit expense drafts cashiers sent for pre-approval. Loaded on every tab:
  // the card at the top of the page points at them whichever tab is open.
  const [requests, setRequests] = useState<ReviewQueueItem[]>([])

  const reload = useCallback(() => setTick((n) => n + 1), [])

  useEffect(() => {
    let live = true
    reviewApi.fmExpenseRequests()
      .then(({ data }) => { if (live) setRequests(data) })
      .catch(() => { if (live) setRequests([]) })
    return () => { live = false }
  }, [tick])
  const riskMap = useRiskMap(type)

  const filteredOpenClaims = useMemo(() => {
    if (claimBucket === 'all') return queue.openClaims
    return queue.openClaims.filter((c) => getAgingBucket(claimAgeDays(c.submittedAt)) === claimBucket)
  }, [queue.openClaims, claimBucket])

  useEffect(() => {
    let live = true
    setError('')
    reviewApi.fmQueue(type)
      .then(({ data }) => { if (live) setQueue(data) })
      .catch((e) => { if (live) setError(apiError(e, 'Could not load the approval queue.')) })
    return () => { live = false }
  }, [type, tick])

  useEffect(() => {
    if (selectedId == null) { setDoc(null); return }
    let live = true
    const load = async () => {
      try {
        const req = type === 'receipt' ? receiptsApi.get(selectedId)
          : type === 'expense' ? expensesApi.get(selectedId)
          : cashApi.get(selectedId)
        const { data } = await req
        if (live) setDoc(data as DetailDoc)
      } catch (e) {
        // No synthetic fallback: queue rows carry real document ids, so a load
        // failure is a real failure — name it instead of fabricating a record.
        if (live) setError(apiError(e, `Could not load document #${selectedId}.`))
      }
    }
    load()
    return () => { live = false }
  }, [selectedId, type, tick])

  // A click deep in a long list swaps in the detail pane in place — without this, the page
  // stays scrolled to wherever the list click happened, hiding the detail's own top.
  useEffect(() => {
    if (selectedId != null) window.scrollTo({ top: 0, behavior: 'smooth' })
  }, [selectedId])

  function pickType(t: ReviewType) {
    setType(t); setSelectedId(null); setDoc(null); setFlash('')
  }

  /** Open one approval request straight from the top card (switches to the Expenses tab). */
  function openRequest(id: number) {
    setType('expense'); setDoc(null); setFlash(''); setSelectedId(id)
  }

  function afterAction(message: string, keepOpen: boolean) {
    setFlash(message)
    setTimeout(() => setFlash(''), 3000)
    if (!keepOpen) setSelectedId(null)
    reload()
  }

  // Claim receipts live in the claims section above (actioned by Close Claim, rev 49) — listing
  // them again under "Awaiting final approval" would offer an Approve step they no longer have.
  const awaitingRegular = queue.awaitingApproval.filter((it) => !it.isClaim)
  const total = awaitingRegular.reduce((a, r) => a + r.amount, 0)

  return (
    <div style={{ maxWidth: 1180, margin: '0 auto' }}>
      <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 16, flexWrap: 'wrap', marginBottom: 14 }}>
        <div>
          <h1 style={{ fontSize: '1.3rem', color: 'var(--navy)', marginBottom: 4 }}>Approvals & Claims</h1>
          <div style={{ fontSize: '0.85rem', color: 'var(--muted)' }}>
            Give each verified entry final approval, and close warranty / AMC / CG claims.
          </div>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
          <button type="button" onClick={() => navigate('/app/invoice-extract')} style={{ ...ghostBtn, minHeight: 36, padding: '6px 12px' }}
            title="Beta: read an Eicher invoice or claim PDF, edit what was read wrongly, and save it as a record.">
            Extract invoice (beta)
          </button>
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

      <ExpenseRequestBanner requests={requests} onOpen={openRequest} />
      {type === 'receipt' && <AiClaimBanner />}
      <ClaimsSummaryCard collapsedByDefault />


      <div className="grid grid-cols-1 lg:grid-cols-[340px_1fr] border border-[var(--line)] rounded-[var(--radius)] overflow-hidden bg-[var(--surface)] min-h-[68vh]">
        <div className={selectedId != null ? 'hidden lg:flex flex-col overflow-y-auto' : 'flex flex-col overflow-y-auto'}>
          <div style={{ display: 'flex', padding: 12, gap: 4 }}>
            {(['receipt', 'expense', 'cash'] as const).map((t) => (
              <button key={t} type="button" onClick={() => pickType(t)}
                style={{
                  flex: 1, border: '1px solid var(--line)', borderRadius: 7, padding: '7px 0',
                  fontSize: '0.78rem', fontWeight: 700, cursor: 'pointer',
                  background: type === t ? 'var(--navy)' : 'var(--surface)',
                  color: type === t ? '#fff' : 'var(--muted)',
                }}>
                {t === 'receipt' ? 'Receipts' : t === 'expense' ? 'Expenses' : 'Cash'}
              </button>
            ))}
          </div>

          {(type === 'receipt' || (type === 'expense' && queue.openClaims.length > 0)) && (
            <Section
              title={type === 'receipt' ? 'Open warranty / AMC / CG claims' : 'Open expense claims (Transfer to Claim)'}
              items={filteredOpenClaims}
              selectedId={selectedId}
              onSelect={setSelectedId}
              showAging
              claimFilter={claimBucket}
              onClaimFilterChange={setClaimBucket}
              totalCount={queue.openClaims.length}
              sortMode={sortMode}
            />
          )}
          {type === 'expense' && requests.length > 0 && (
            <Section title="Approval requests from cashiers" items={requests} selectedId={selectedId} onSelect={setSelectedId} sortMode={sortMode} />
          )}
          <Section title="Awaiting final approval" items={awaitingRegular} selectedId={selectedId} onSelect={setSelectedId} riskMap={riskMap} sortMode={sortMode} />
          {(type === 'receipt' || (type === 'expense' && queue.recentlyClosed.length > 0)) && (
            <Section title="Recently closed" items={queue.recentlyClosed} selectedId={selectedId} onSelect={setSelectedId} plain />
          )}
        </div>

        <div className={selectedId == null ? 'hidden lg:block border-t lg:border-t-0 lg:border-l border-[var(--line)] p-4 sm:p-6 overflow-y-auto' : 'block border-t lg:border-t-0 lg:border-l border-[var(--line)] p-4 sm:p-6 overflow-y-auto'}>
          {selectedId == null
            ? <Overview count={awaitingRegular.length} total={total} openClaimsList={queue.openClaims} type={type} />
            : doc == null
              ? <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
                  <div className="lg:hidden mb-2">
                    <button type="button" onClick={() => setSelectedId(null)} style={{ ...ghostBtn, minHeight: 36, fontWeight: 700 }}>← Back to Queue</button>
                  </div>
                  {error ? (
                    <div style={{ ...card, color: 'var(--red)', fontSize: '0.85rem' }}>{error}</div>
                  ) : (
                    <>
                      <Skeleton width={200} height={20} />
                      <SkeletonRows rows={5} />
                    </>
                  )}
                </div>
              : <FmDetail type={type} doc={doc} onDone={afterAction} onError={setError} onBack={() => setSelectedId(null)} />}
        </div>
      </div>
    </div>
  )
}

// ───────────────────────────── Left sections ─────────────────────────────

function Section(props: {
  title: string
  items: ReviewQueueItem[]
  selectedId: number | null
  onSelect: (id: number) => void
  plain?: boolean
  riskMap?: Map<number, import('../api/ai').RiskScore>
  showAging?: boolean
  claimFilter?: AgingBucket
  onClaimFilterChange?: (bucket: AgingBucket) => void
  totalCount?: number
  sortMode?: SortMode
}) {
  const groups = useMemo(() => groupItems(props.items, props.sortMode ?? 'all'), [props.items, props.sortMode])
  return (
    <>
      <div style={{ padding: '10px 14px 6px', fontSize: '0.7rem', textTransform: 'uppercase', letterSpacing: '0.05em', color: 'var(--faint)', fontWeight: 700 }}>
        {props.title}
        <span style={{ background: 'var(--gray-bg)', color: 'var(--gray)', borderRadius: 999, fontSize: '0.66rem', padding: '1px 7px', marginLeft: 6 }}>
          {props.totalCount ?? props.items.length}
        </span>
      </div>

      {props.showAging && props.onClaimFilterChange && (
        <div style={{ display: 'flex', gap: 4, padding: '2px 14px 8px', flexWrap: 'wrap' }}>
          {(['all', '0-30', '31-60', '61-90', '90+'] as const).map((b) => (
            <button
              key={b}
              type="button"
              onClick={() => props.onClaimFilterChange!(b)}
              style={{
                border: '1px solid var(--line)',
                borderRadius: 4,
                padding: '2px 6px',
                fontSize: '0.68rem',
                fontWeight: props.claimFilter === b ? 700 : 500,
                background: props.claimFilter === b ? 'var(--navy)' : 'transparent',
                color: props.claimFilter === b ? '#fff' : 'var(--muted)',
                cursor: 'pointer',
              }}
            >
              {b === 'all' ? 'All' : `${b}d`}
            </button>
          ))}
        </div>
      )}

      {groups.map((g) => (
        <div key={g.heading || 'all'}>
          {g.heading && (
            <div style={{
              padding: '6px 14px', fontSize: '0.7rem', fontWeight: 800, color: 'var(--navy2)',
              background: 'var(--navy3)', textTransform: props.sortMode === 'branch' ? 'uppercase' : 'none' as 'uppercase' | 'none',
            }}>
              {props.sortMode === 'date' ? fmtGroupDate(g.heading) : g.heading} · {g.rows.length}
            </div>
          )}
          {g.rows.map((it) => {
            const sel = props.selectedId === it.id
            return (
              <button key={`${props.title}-${it.id}`} type="button" onClick={() => props.onSelect(it.id)}
                style={{
                  textAlign: 'left', border: 'none', borderBottom: '1px solid var(--line)', cursor: 'pointer',
                  borderLeft: `3px solid ${sel ? 'var(--navy)' : 'transparent'}`,
                  background: sel ? 'var(--navy3)' : 'transparent', padding: '12px 14px', minHeight: 44,
                  display: 'flex', flexDirection: 'column', gap: 3, opacity: props.plain ? 0.75 : 1, width: '100%',
                }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 7 }}>
                  <span style={{ fontFamily: 'Consolas, monospace', fontSize: '0.7rem', fontWeight: 700, color: 'var(--navy2)' }}>
                    {it.documentNo ?? (it.approvalRequestedAt ? `Request #${it.id}` : 'draft')}
                  </span>
                  <span style={{ marginLeft: 'auto', fontSize: '0.68rem', color: 'var(--faint)', whiteSpace: 'nowrap' }}>
                    {(it.submittedAt ?? it.approvalRequestedAt) ? `${fmtDateShort((it.submittedAt ?? it.approvalRequestedAt)!)} · ` : ''}{it.branchCode}
                  </span>
                </div>
                <div style={{ fontSize: '0.85rem', fontWeight: 600 }}>{it.partyName}</div>
                <div style={{ fontSize: '0.74rem', color: 'var(--muted)' }}>
                  {it.categoryName} · <strong style={{ fontVariantNumeric: 'tabular-nums' }}>{inr(it.amount)}</strong>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap', marginTop: 2 }}>
                  {it.hasOverride && <Tag>Overridden</Tag>}
                  {it.overLimit && it.approvalRequestedAt && !it.documentNo && <Tag>Above limit</Tag>}
                  {props.showAging && <AgingBadge days={claimAgeDays(it.submittedAt)} />}
                  {props.riskMap?.get(it.id) != null && props.riskMap.get(it.id)!.score > 0 && (
                    <RiskDot risk={props.riskMap.get(it.id)} />
                  )}
                </div>
              </button>
            )
          })}
        </div>
      ))}
    </>
  )
}

function fmtGroupDate(key: string): string {
  if (key === 'Unknown date') return key
  return fmtDateShort(key)
}

function Overview({
  count,
  total,
  openClaimsList,
  type,
}: {
  count: number
  total: number
  openClaimsList: ReviewQueueItem[]
  type: ReviewType
}) {
  const agingCounts = useMemo(() => {
    let b0_30 = 0
    let b31_60 = 0
    let b61_90 = 0
    let b90_plus = 0
    for (const c of openClaimsList) {
      const days = claimAgeDays(c.submittedAt)
      if (days <= 30) b0_30++
      else if (days <= 60) b31_60++
      else if (days <= 90) b61_90++
      else b90_plus++
    }
    return { b0_30, b31_60, b61_90, b90_plus }
  }, [openClaimsList])

  // Close Claim is itself the approval (rev 49), so a claim is closable once the Accountant
  // has verified it; anything earlier is still with the Accountant.
  const readyToClose = openClaimsList.filter((c) => c.workflowStatus === 'VERIFIED' || c.workflowStatus === 'APPROVED').length
  const claimsTotal = openClaimsList.reduce((a, c) => a + c.amount, 0)
  const avg = (sum: number, n: number) => (n === 0 ? '—' : inr(Math.round(sum / n)))

  return (
    <div>
      <h2 style={{ fontSize: '1.1rem', color: 'var(--navy)' }}>Finance Manager overview</h2>
      <div style={{ fontSize: '0.82rem', color: 'var(--muted)', marginBottom: 16 }}>
        Reviewing {type === 'receipt' ? 'receipts' : type === 'expense' ? 'expenses' : 'cash movements'}
      </div>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 190px), 1fr))', gap: 12 }}>
        {(type === 'receipt' || type === 'expense') && (
          <>
            <StatBox accent="var(--purple, #6B3FA0)" label="Open claims" value={String(openClaimsList.length)}
              note={`${readyToClose} ready to close · ${openClaimsList.length - readyToClose} still with the Accountant`}
              share={openClaimsList.length === 0 ? 0 : readyToClose / openClaimsList.length} />
            <StatBox accent="var(--purple, #6B3FA0)" label="Open claims value" value={inr(claimsTotal)}
              note={`avg ${avg(claimsTotal, openClaimsList.length)} per claim`} />
          </>
        )}
        <StatBox accent="var(--amber)" label="Awaiting your approval" value={String(count)}
          note={`${count === 1 ? 'entry' : 'entries'} verified by the Accountant, waiting on you`} />
        <StatBox accent="var(--amber)" label="Awaiting value" value={inr(total)}
          note={`avg ${avg(total, count)} per entry`} />
      </div>

      {(type === 'receipt' || type === 'expense') && openClaimsList.length > 0 && (
        <div style={{ ...card, marginTop: 16 }}>
          <div style={{ fontSize: '0.8rem', fontWeight: 700, color: 'var(--navy)', marginBottom: 8, display: 'flex', alignItems: 'center', gap: 6 }}>
            <span>⏱️</span> OEM Claim Aging Buckets
          </div>
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(110px, 1fr))', gap: 8 }}>
            <div style={{ padding: '8px 10px', background: 'var(--green-bg, #DCFCE7)', borderRadius: 6, border: '1px solid #BBF7D0' }}>
              <div style={{ fontSize: '0.68rem', fontWeight: 600, color: '#166534' }}>0–30 Days</div>
              <div style={{ fontSize: '1.1rem', fontWeight: 800, color: '#166534', marginTop: 2 }}>{agingCounts.b0_30}</div>
              <div style={{ fontSize: '0.62rem', color: '#15803D' }}>Normal</div>
            </div>
            <div style={{ padding: '8px 10px', background: 'var(--amber-bg, #FEF3C7)', borderRadius: 6, border: '1px solid #FDE68A' }}>
              <div style={{ fontSize: '0.68rem', fontWeight: 600, color: '#B45309' }}>31–60 Days</div>
              <div style={{ fontSize: '1.1rem', fontWeight: 800, color: '#B45309', marginTop: 2 }}>{agingCounts.b31_60}</div>
              <div style={{ fontSize: '0.62rem', color: '#B45309' }}>Follow-up</div>
            </div>
            <div style={{ padding: '8px 10px', background: '#FFEDD5', borderRadius: 6, border: '1px solid #FED7AA' }}>
              <div style={{ fontSize: '0.68rem', fontWeight: 600, color: '#C2410C' }}>61–90 Days</div>
              <div style={{ fontSize: '1.1rem', fontWeight: 800, color: '#C2410C', marginTop: 2 }}>{agingCounts.b61_90}</div>
              <div style={{ fontSize: '0.62rem', color: '#C2410C' }}>Escalate</div>
            </div>
            <div style={{ padding: '8px 10px', background: '#FEE2E2', borderRadius: 6, border: '1px solid #FECACA' }}>
              <div style={{ fontSize: '0.68rem', fontWeight: 600, color: '#991B1B' }}>90+ Days</div>
              <div style={{ fontSize: '1.1rem', fontWeight: 800, color: '#991B1B', marginTop: 2 }}>{agingCounts.b90_plus}</div>
              <div style={{ fontSize: '0.62rem', color: '#B91C1C' }}>Critical</div>
            </div>
          </div>
        </div>
      )}

      <div style={{ textAlign: 'center', fontSize: '0.82rem', color: 'var(--faint)', marginTop: 22, paddingTop: 16, borderTop: '1px dashed var(--line)' }}>
        Select an item from the list to review it.
      </div>
    </div>
  )
}

// ───────────────────────────── Detail + FM actions ─────────────────────────────

function FmDetail(props: {
  type: ReviewType
  doc: DetailDoc
  onDone: (message: string, keepOpen: boolean) => void
  onError: (msg: string) => void
  onBack?: () => void
}) {
  const { type, doc } = props
  const cash = type === 'cash'
  const receipt = type === 'receipt' ? (doc as ReceiveDocument) : null
  const wf = doc.workflowStatus
  const docNo = doc.documentNo ?? 'draft'

  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [box, setBox] = useState<'query' | null>(null)
  const [boxText, setBoxText] = useState('')
  // rev 76 — the FM's optional "approved because …" comment, sent with Approve
  const [approveComment, setApproveComment] = useState('')
  useEffect(() => { setApproveComment('') }, [doc.id])
  const [claimModal, setClaimModal] = useState(false)
  const [statusOptions, setStatusOptions] = useState<MasterRow[]>([])

  // rev 58 — the FM may also change an expense's own business status, in the open states.
  const expenseStatusEditable = type === 'expense' && EXPENSE_STATUS_EDITABLE.has(wf)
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
  // Maker-checker mirror. Ordinary approve still needs it here; Close Claim (rev 49) folds an
  // implicit approve into the same click, and the service checks maker-checker there too — the
  // FE doesn't pre-hide Close Claim for it since the check is per receive-document on the job
  // card, not just this one, so a rejection surfaces as a normal error instead.
  // An Owner is exempt (rev 59) — see isMakerOf.
  const isMaker = isMakerOf(user, doc)
  const isClaim = !!receipt && receipt.isClaim
  const claimSettled = !!receipt && receipt.settledViaClaimClose
  // Query is available at VERIFIED regardless of claim-ness; Approve is the ordinary
  // (non-claim) path only — a claim's approval now happens inside Close Claim itself.
  const canQuery = wf === 'VERIFIED' && !isMaker
  // Approve / Close claim are disabled while the Query box is open (see ReviewQueuePage).
  // rev 53 — an over-limit expense draft the cashier sent for pre-approval.
  const expense = type === 'expense' ? (doc as ExpenseDocument) : null
  const isApprovalRequest = !!expense && wf === 'DRAFT' && expense.preApprovalStatus === 'PENDING'
  // rev 61 — an expense marked Transfer to Claim: Close Claim (final amount recovered, reason if it
  // differs) is the FM's approval, exactly like a receipt claim, so there is no separate Approve.
  const isClaimExpense = !!expense && expense.businessStatusTriggersClaim
  const claimExpenseClosed = !!expense && expense.claimFinalAmount != null
  const canCloseExpenseClaim = isClaimExpense && !claimExpenseClosed && (wf === 'VERIFIED' || wf === 'APPROVED') && !isMaker
  const canApprove = canQuery && !isClaim && !isClaimExpense

  const isOpenClaim = isClaim && (wf === 'VERIFIED' || wf === 'APPROVED') && !claimSettled
  const isClosedClaim = claimSettled
  // A claim is visible from submission, but closing needs the Accountant's verification first
  // (AGENT.md closing-rule #3) — say so rather than leaving the FM guessing.
  const claimPendingApproval = isClaim && !isOpenClaim && !claimSettled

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

  function submitBox() {
    const text = boxText.trim()
    if (!text) { setError(isApprovalRequest ? 'Type the question for the cashier' : 'Type the question for the Accountant'); return }
    if (isApprovalRequest) {
      run(() => reviewApi.queryExpenseApproval(doc.id, text), `Request #${doc.id} sent back to the cashier with your note`)
      return
    }
    // rev 49: an FM query on a verified entry goes back to the Accountant, not the cashier.
    run(() => reviewApi.query(type, doc.id, text), `${docNo} queried — sent back to the Accountant`)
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
            canCorrectDate={dateCorrectable(wf) && !isMaker}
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
            canOverride={false}
            canCorrectDate={dateCorrectable(wf) && !isMaker}
            onCorrectDate={(lineNo, newDate, reason) => runOk(
              () => reviewApi.correctLineDate(type as 'receipt' | 'expense', doc.id, lineNo, newDate, reason),
              `Line ${lineNo} — date corrected to ${newDate}; the old date stays in the history`, true)}
            busy={busy}
            onError={setError}
            onOverride={async () => {}}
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
          />
        )}

      {isClosedClaim && receipt && (
        <div style={{ ...card, background: 'var(--purple-bg, #EFE7FB)', borderColor: '#D9C7EF', marginBottom: 14 }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '0.86rem' }}>
            <span style={{ fontWeight: 700 }}>Claim closed · Final amount (locked)</span>
            <span style={{ fontWeight: 800, fontVariantNumeric: 'tabular-nums' }}>{inr(receipt.claimFinalAmount)}</span>
          </div>
          <div style={{ fontSize: '0.76rem', color: 'var(--amber)', marginTop: 4 }}>
            {receipt.claimOverridden
              ? `Overridden · Final — ${receipt.claimOverrideReason ?? ''}`
              : 'Paid in full as invoiced — no override.'}
          </div>
        </div>
      )}

      {claimPendingApproval && (
        <div style={{ ...card, background: 'var(--amber-bg, #FEF3C7)', borderColor: '#FDE68A', marginBottom: 14, fontSize: '0.82rem' }}>
          <strong>Open claim · not closable yet.</strong> This is a warranty / AMC / CG claim, but its
          receipt is {wf.toLowerCase()}. It must be verified by the Accountant before Close Claim
          becomes available here.
        </div>
      )}

      {isApprovalRequest && expense && (
        <div style={{ ...card, background: 'var(--navy3)', borderColor: '#C9D8F2', marginBottom: 14, fontSize: '0.84rem' }}>
          <strong>Approval request from {expense.createdByName ?? 'the cashier'}</strong> — this expense
          {expense.overLimit ? ' is above its sub-category limit' : ` is in the “${expense.businessStatusName ?? ''}” status`},
          so the cashier needs your approval before they can submit it.
          Approving it lets them submit up to <strong>{inr(expense.totalAmount)}</strong>.{' '}
          {expense.businessStatusTriggersClaim
            ? <>This is a <strong>Transfer to Claim</strong>: after the Accountant verifies it, <strong>come back to Open claims and press Close Claim</strong> with the amount recovered.</>
            : <>After that the Accountant verifies and closes it without coming back to you.</>}{' '}
          Query sends it back with your note.
          {expense.approvalReason && (
            <div style={{ marginTop: 8, padding: '8px 10px', background: 'var(--card, #fff)', border: '1px solid var(--line)', borderRadius: 7 }}>
              <strong>Why the cashier needs it:</strong> {expense.approvalReason}
            </div>
          )}
        </div>
      )}

      {!isApprovalRequest && expense && expense.approvalReason && (
        <div style={{ ...card, marginBottom: 14, fontSize: '0.84rem' }}>
          <strong>Why the cashier needed it:</strong> {expense.approvalReason}
          {expense.approvalComment && <div style={{ marginTop: 4 }}><strong>Finance comment:</strong> {expense.approvalComment}</div>}
        </div>
      )}

      {isClaimExpense && !claimExpenseClosed && (wf === 'VERIFIED' || wf === 'APPROVED') && (
        <div style={{ ...card, background: 'var(--purple-bg, #EFE7FB)', borderColor: '#D9C7EF', marginBottom: 14, fontSize: '0.82rem' }}>
          <strong>Transfer to Claim.</strong> The Accountant has verified this expense. Close Claim records the amount
          actually recovered ({inr(expense!.totalAmount)} was spent) — enter a different amount with a reason if the claim
          paid less, or Query it back to the Accountant. Closing is final.
        </div>
      )}

      {!canQuery && !isOpenClaim && !isApprovalRequest && !canCloseExpenseClaim ? (
        <div style={{ ...card, textAlign: 'center', color: 'var(--faint)', fontSize: '0.84rem' }}>
          {isMaker
            ? <MakerBlockedNote doc={doc} step="FINANCE_MANAGER" />
            : 'No action needed from you right now.'}
        </div>
      ) : (
        <div style={{ ...card }}>
          {box && (
            <QueryRejectBox
              kind={box} text={boxText} busy={busy}
              onText={setBoxText}
              onCancel={() => { setBox(null); setBoxText(''); setError('') }}
              onSubmit={submitBox}
            />
          )}
          {box == null && expense && (isApprovalRequest || canApprove) && (
            <div style={{ marginBottom: 10 }}>
              <label htmlFor="fm-approve-comment" style={{ display: 'block', fontSize: '0.78rem', fontWeight: 700, marginBottom: 4 }}>
                Comment (optional)
              </label>
              <textarea
                id="fm-approve-comment"
                value={approveComment}
                onChange={(e) => setApproveComment(e.target.value)}
                maxLength={500}
                rows={2}
                placeholder="e.g. Approved because the part was urgent — the cashier and Accountant will see this."
                style={{ ...inputStyle, width: '100%', resize: 'vertical', fontFamily: 'inherit' }}
              />
            </div>
          )}
          <div style={{ display: 'flex', gap: 10, justifyContent: 'flex-end', flexWrap: 'wrap' }}>
            {(canQuery || isApprovalRequest) && (
              <button type="button" onClick={() => { setBox(box === 'query' ? null : 'query'); setBoxText(''); setError('') }}
                style={{ ...ghostBtn, color: 'var(--amber)', minHeight: 36 }}>Query</button>
            )}
            {isApprovalRequest && (
              <button type="button" onClick={() => run(() => reviewApi.preApproveExpense(doc.id, approveComment), `Request #${doc.id} approved — the cashier can submit it now${expense?.businessStatusTriggersClaim ? '. After the Accountant verifies it, come back to Close Claim.' : ''}`)}
                disabled={busy || box != null} title={box != null ? 'Send or cancel the Query first' : undefined}
                style={{ ...primaryBtn(busy || box != null), minHeight: 36 }}>Approve</button>
            )}
            {canApprove && (
              <button type="button" onClick={() => run(() => reviewApi.approve(type, doc.id, approveComment), `${docNo} approved`)}
                disabled={busy || box != null} title={box != null ? 'Send or cancel the Query first' : undefined}
                style={{ ...primaryBtn(busy || box != null), minHeight: 36 }}>Approve</button>
            )}
            {(isOpenClaim || canCloseExpenseClaim) && (
              <button type="button" onClick={() => setClaimModal(true)} disabled={busy || box != null}
                title={box != null ? 'Send or cancel the Query first' : undefined}
                style={{ ...primaryBtn(busy || box != null), background: 'var(--purple, #6B3FA0)', minHeight: 36 }}>
                Close claim
              </button>
            )}
          </div>
        </div>
      )}

      {claimModal && receipt && (
        <ClaimCloseModal
          reference={receipt.jobCardReference}
          totalLabel="Received so far"
          computedTotal={receipt.totalReceived}
          overrideHint="e.g. Eicher partial settlement — remainder written off"
          lockNote="This is final and immutable. The job card's category and business status lock, and no new receipt can be opened against it."
          close={(finalAmount, reason) => jobCardsApi.closeClaim(receipt.jobCardId, { finalAmount, reason })}
          onClose={() => setClaimModal(false)}
          onDone={() => { setClaimModal(false); props.onDone(`${docNo} claim closed — locked`, false) }}
        />
      )}
      {claimModal && expense && (
        <ClaimCloseModal
          reference={docNo}
          totalLabel="Expense total"
          computedTotal={expense.totalAmount}
          overrideHint="e.g. OEM paid part of the repair — remainder not recoverable"
          lockNote="This is the amount actually recovered from the claim. It is final: the expense closes and its lines and attachments lock."
          close={(finalAmount, reason) => reviewApi.closeExpenseClaim(expense.id, finalAmount, reason)}
          onClose={() => setClaimModal(false)}
          onDone={() => { setClaimModal(false); props.onDone(`${docNo} claim closed — locked`, false) }}
        />
      )}
    </div>
  )
}

/** Close Claim for a receipt's job card or an expense (rev 61): final amount + a reason if it differs from the total. */
function ClaimCloseModal(props: {
  reference: string
  totalLabel: string
  computedTotal: number
  overrideHint: string
  lockNote: string
  close: (finalAmount: number, reason?: string) => Promise<unknown>
  onClose: () => void
  onDone: () => void
}) {
  const [amount, setAmount] = useState(String(props.computedTotal))
  const [reason, setReason] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const finalAmount = Number(amount)
  const overridden = amount !== '' && finalAmount !== props.computedTotal

  async function confirm() {
    if (amount === '' || finalAmount < 0) { setError('Enter the final amount'); return }
    if (overridden && !reason.trim()) { setError(`A reason is required when the final amount differs from the ${props.totalLabel.toLowerCase()}`); return }
    setBusy(true)
    setError('')
    try {
      await props.close(finalAmount, reason.trim() || undefined)
      props.onDone()
    } catch (e) {
      setError(apiError(e, 'Could not close the claim.'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal title="Close the claim" subtitle={props.reference} onClose={props.onClose}>
      <ErrorBanner message={error} />
      <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '0.84rem', padding: '4px 0' }}>
        <span style={{ color: 'var(--muted)' }}>{props.totalLabel}</span>
        <span style={{ fontWeight: 700, fontVariantNumeric: 'tabular-nums' }}>{inr(props.computedTotal)}</span>
      </div>
      <label style={fieldLabel}>Final amount (locked once closed)
        <input type="number" value={amount} onChange={(e) => setAmount(e.target.value)} style={{ ...inputStyle, textAlign: 'right' }} />
      </label>
      <label style={fieldLabel}>
        Reason {overridden && <span style={{ color: 'var(--red)' }}>*</span>}
        <input value={reason} onChange={(e) => setReason(e.target.value)} disabled={!overridden}
          placeholder={overridden ? props.overrideHint : 'not needed — matches the total'}
          style={inputStyle} />
      </label>
      <div style={{ fontSize: '0.74rem', color: 'var(--faint)' }}>
        {props.lockNote}
      </div>
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, paddingTop: 4 }}>
        <button type="button" onClick={props.onClose} style={{ ...ghostBtn, minHeight: 36 }} disabled={busy}>Cancel</button>
        <button type="button" onClick={confirm} disabled={busy}
          style={{ ...primaryBtn(busy), background: 'var(--purple, #6B3FA0)', minHeight: 36 }}>Confirm &amp; close</button>
      </div>
    </Modal>
  )
}

const fieldLabel = { display: 'flex', flexDirection: 'column' as const, gap: 5, fontSize: '0.78rem', fontWeight: 600, color: 'var(--muted)', marginTop: 8 }
