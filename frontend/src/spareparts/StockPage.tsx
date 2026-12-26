import { useCallback, useEffect, useMemo, useState, type FormEvent } from 'react'
import { apiMessage, sparePartsApi, type PartQuality, type PartType, type StockPage as StockData, type StockRow } from '../api/spareParts'
import { ErrorBanner, Field, Modal, SkeletonRows, card, ghostBtn, inputStyle, inr, primaryBtn, td, th, Spinner } from '../shell/ui'
import BillForm from './BillForm'
import ChangePartIdModal from './ChangePartIdModal'
import RequestForm from './RequestForm'
import { useSpareAccess } from './SpareAccessContext'
import { FloatIssueForm } from './FloatForms'
import StockLineModal from './StockLineModal'
import { LineBadge, TYPE_LABEL, TypeQualityFields, floatLines, isPlain, lineKey, sellable } from './stockLine'
import { FlashBanner, Hint, mono, useDebounced, useFlash } from './spareUi'

/**
 * Every part with what each branch holds: the "search here first" screen. Everyone who can open Spare Parts sees every
 * branch; the buttons on a row appear only where the server would accept them (own branch, permission ticked).
 */
export default function StockPage() {
  const { access, can } = useSpareAccess()
  const [q, setQ] = useState('')
  const dq = useDebounced(q, 250)
  const [branchId, setBranchId] = useState<number | ''>('')
  const [inStockOnly, setInStockOnly] = useState(false)
  const [type, setType] = useState<PartType | ''>('')
  const [data, setData] = useState<StockData | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const flash = useFlash()
  const [modal, setModal] = useState<{ kind: 'bill' | 'ask' | 'correct' | 'changeId' | 'float' | 'line'; row: StockRow } | null>(null)
  const [exporting, setExporting] = useState(false)

  const branches = access.branches
  const myIds = access.actBranchIds
  const myBranches = branches.filter((b) => myIds.includes(b.id))
  const canExport = access.owner || access.permissions.includes('EXPORT')

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      const { data: page } = await sparePartsApi.stock({ q: dq, branchId: branchId === '' ? null : branchId, inStockOnly, type })
      setData(page)
    } catch (e) {
      setError(apiMessage(e, 'Could not load the stock.'))
    } finally {
      setLoading(false)
    }
  }, [dq, branchId, inStockOnly, type])

  useEffect(() => { load() }, [load])

  const totals = useMemo(() => {
    const rows = data?.rows ?? []
    return {
      parts: rows.length,
      units: rows.reduce((n, r) => n + r.totalQuantity, 0),
      value: rows.reduce((n, r) => n + r.totalValue, 0),
    }
  }, [data])

  const qtyAt = (row: StockRow, id: number) => row.cells.reduce((n, c) => (c.branchId === id ? n + c.quantity : n), 0)

  async function exportCsv() {
    setExporting(true)
    try {
      await sparePartsApi.downloadStock()
    } catch (e) {
      setError(apiMessage(e, 'Could not export the stock.'))
    } finally {
      setExporting(false)
    }
  }

  function done(message: string) {
    setModal(null)
    flash.show(message)
    load()
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <FlashBanner message={flash.message} />

      <section style={{ ...card, padding: '14px 16px' }}>
        <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
          <input
            value={q}
            onChange={(e) => setQ(e.target.value)}
            placeholder="Search part ID (current or earlier) or description"
            aria-label="Search parts"
            style={{ ...inputStyle, flex: '1 1 240px', minHeight: 40 }}
          />
          <select
            aria-label="Branch"
            value={branchId}
            onChange={(e) => setBranchId(e.target.value === '' ? '' : Number(e.target.value))}
            style={{ ...inputStyle, width: 'auto', minHeight: 40 }}
          >
            <option value="">All branches</option>
            {branches.map((b) => <option key={b.id} value={b.id}>{b.name} ({b.code})</option>)}
          </select>
          <select
            aria-label="Type"
            value={type}
            onChange={(e) => setType(e.target.value as PartType | '')}
            style={{ ...inputStyle, width: 'auto', minHeight: 40 }}
          >
            <option value="">All types</option>
            {(Object.keys(TYPE_LABEL) as PartType[]).map((t) => <option key={t} value={t}>{TYPE_LABEL[t]}</option>)}
          </select>
          <label style={{ display: 'flex', alignItems: 'center', gap: 7, fontSize: '0.83rem', color: 'var(--ink)', minHeight: 40 }}>
            <input type="checkbox" checked={inStockOnly} onChange={(e) => setInStockOnly(e.target.checked)} />
            Only in stock
          </label>
          {canExport && (
            <button type="button" onClick={exportCsv} disabled={exporting}
              style={{ ...ghostBtn, minHeight: 40, display: 'inline-flex', alignItems: 'center', gap: 7 }}>
              {exporting && <Spinner />} Export Excel
            </button>
          )}
        </div>
        {data && (
          <div style={{ display: 'flex', gap: 22, flexWrap: 'wrap', marginTop: 12, fontSize: '0.8rem', color: 'var(--muted)' }}>
            <span><strong style={{ color: 'var(--ink)' }}>{totals.parts}</strong> parts</span>
            <span><strong style={{ color: 'var(--ink)' }}>{totals.units}</strong> units</span>
            <span><strong style={{ color: 'var(--ink)' }}>{inr(totals.value)}</strong> value</span>
          </div>
        )}
      </section>

      <ErrorBanner message={error} />

      <section style={{ ...card, padding: 0, overflow: 'hidden' }}>
        {loading && !data ? (
          <div style={{ padding: 16 }}><SkeletonRows rows={5} height={44} /></div>
        ) : (
          <div style={{ overflowX: 'auto', WebkitOverflowScrolling: 'touch' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.84rem', minWidth: 520 + branches.length * 74 }}>
              <thead>
                <tr style={{ background: 'var(--bg)' }}>
                  <th style={{ ...th, position: 'sticky', left: 0, background: 'var(--bg)', zIndex: 1, minWidth: 220 }}>Part</th>
                  {branches.map((b) => (
                    <th key={b.id} title={b.name} style={{
                      ...th, textAlign: 'right', width: 74,
                      color: myIds.includes(b.id) ? 'var(--navy)' : 'var(--muted)',
                      background: myIds.includes(b.id) ? 'var(--navy3)' : 'var(--bg)',
                    }}>
                      <span style={mono}>{b.code}</span>
                    </th>
                  ))}
                  <th style={{ ...th, textAlign: 'right' }}>Total</th>
                  <th style={{ ...th, textAlign: 'right' }}>Value</th>
                  <th style={th}></th>
                </tr>
              </thead>
              <tbody>
                {(data?.rows ?? []).map((r) => {
                  const heldAtMine = myIds.some((id) => qtyAt(r, id) > 0)
                  const heldElsewhere = r.cells.some((c) => c.quantity > 0 && !myIds.includes(c.branchId))
                  const editableLine = r.cells.some((c) => myIds.includes(c.branchId) && (can('CHANGE_BIN', c.branchId) || can('CORRECT_QTY', c.branchId)))
                  return (
                    <tr key={r.partId}>
                      <td style={{ ...td, position: 'sticky', left: 0, background: 'var(--surface)', zIndex: 1 }}>
                        <div style={{ ...mono, fontWeight: 700, color: 'var(--navy)' }}>{r.partCode}</div>
                        {r.earlierCodes.length > 0 && (
                          <div title="Earlier IDs of this part: searching for any of them finds it" style={{ ...mono, fontSize: '0.68rem', color: 'var(--muted)' }}>
                            earlier: {r.earlierCodes.join(', ')}
                          </div>
                        )}
                        <div style={{ fontSize: '0.78rem', color: 'var(--muted)', maxWidth: 260 }}>{r.description}</div>
                      </td>
                      {branches.map((b) => {
                        const lines = r.cells.filter((c) => c.branchId === b.id && c.quantity > 0)
                        const qty = qtyAt(r, b.id)
                        // One plain New line reads as before (a number and its bin); anything else is listed line by line.
                        const single = lines.length === 1 && isPlain(lines[0])
                        return (
                          <td key={b.id} style={{ ...td, textAlign: 'right', background: myIds.includes(b.id) ? 'rgba(234,240,251,.4)' : undefined }}>
                            {qty > 0 ? (
                              <>
                                <span style={{ fontWeight: 700, color: 'var(--ink)' }}>{qty}</span>
                                {single && lines[0].bin && <div style={{ ...mono, fontSize: '0.66rem', color: 'var(--faint)' }}>{lines[0].bin}</div>}
                                {!single && lines.map((c) => (
                                  <div key={lineKey(c)} style={{ marginTop: 3, whiteSpace: 'nowrap', fontSize: '0.68rem', color: 'var(--muted)' }}>
                                    {c.quantity} {isPlain(c) ? <span>New</span> : <LineBadge line={c} />}
                                    {c.bin && <div style={{ ...mono, fontSize: '0.64rem', color: 'var(--faint)' }}>{c.bin}</div>}
                                  </div>
                                ))}
                              </>
                            ) : <span style={{ color: 'var(--faint)' }}>—</span>}
                          </td>
                        )
                      })}
                      <td style={{ ...td, textAlign: 'right' }}>
                        <span style={{ fontWeight: 700 }}>{r.totalQuantity}</span>
                        {r.inTransit > 0 && (
                          <div title="Sent by a branch, not yet received" style={{ fontSize: '0.68rem', fontWeight: 700, color: 'var(--blue)' }}>
                            ↗ {r.inTransit} on the road
                          </div>
                        )}
                        {r.floatOut > 0 && (
                          <div title="Float parts lent to the showroom" style={{ fontSize: '0.68rem', fontWeight: 700, color: 'var(--amber)' }}>
                            {r.floatOut} out on float
                          </div>
                        )}
                      </td>
                      <td style={{ ...td, textAlign: 'right', whiteSpace: 'nowrap' }}>{r.unitPrice == null ? '—' : inr(r.totalValue)}</td>
                      <td style={{ ...td, textAlign: 'right', whiteSpace: 'nowrap' }}>
                        <div style={{ display: 'inline-flex', gap: 6 }}>
                          {heldAtMine && myIds.some((id) => can('BILL_PART', id) && sellable(r.cells, id).length > 0) && (
                            <button style={{ ...ghostBtn, minHeight: 34 }} onClick={() => setModal({ kind: 'bill', row: r })}>Use</button>
                          )}
                          {myIds.some((id) => can('FLOAT_ISSUE', id) && floatLines(r.cells, id).length > 0) && (
                            <button style={{ ...ghostBtn, minHeight: 34 }} onClick={() => setModal({ kind: 'float', row: r })}>Issue float</button>
                          )}
                          {heldElsewhere && can('RAISE_REQUEST') && myBranches.length > 0 && (
                            <button style={{ ...ghostBtn, minHeight: 34 }} onClick={() => setModal({ kind: 'ask', row: r })}>Ask a branch</button>
                          )}
                          {can('CORRECT_QTY') && myBranches.length > 0 && (
                            <button style={{ ...ghostBtn, minHeight: 34 }} onClick={() => setModal({ kind: 'correct', row: r })}>Correct</button>
                          )}
                          {editableLine && (
                            <button style={{ ...ghostBtn, minHeight: 34 }} onClick={() => setModal({ kind: 'line', row: r })}>Bin / type</button>
                          )}
                          {can('CHANGE_PART_ID') && (
                            <button style={{ ...ghostBtn, minHeight: 34 }} onClick={() => setModal({ kind: 'changeId', row: r })}>Change ID</button>
                          )}
                        </div>
                      </td>
                    </tr>
                  )
                })}
                {!loading && (data?.rows.length ?? 0) === 0 && (
                  <tr>
                    <td style={{ ...td, padding: '28px 16px', color: 'var(--muted)' }} colSpan={branches.length + 4}>
                      {q || branchId !== '' || inStockOnly
                        ? 'No part matches. Try a shorter search.'
                        : 'No stock has been added yet. An Inventory Manager can upload the Excel sheet on the Upload tab.'}
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        )}
        {data?.truncated && (
          <div style={{ padding: '10px 16px', borderTop: '1px solid var(--line)' }}>
            <Hint>Showing the first 500 parts. Narrow the search to see the rest.</Hint>
          </div>
        )}
      </section>

      {modal?.kind === 'bill' && (
        <Modal title="Use a spare" subtitle={`${modal.row.partCode} · ${modal.row.description}`} onClose={() => setModal(null)} maxWidth={560}>
          <BillForm myBranches={myBranches} allBranches={branches} initialPart={modal.row}
            initialBranchId={myIds.find((id) => sellable(modal.row.cells, id).length > 0 && can('BILL_PART', id)) ?? null}
            onDone={done} onCancel={() => setModal(null)} />
        </Modal>
      )}
      {modal?.kind === 'ask' && (
        <Modal title="Ask another branch" subtitle={`${modal.row.partCode} · ${modal.row.description}`} onClose={() => setModal(null)} maxWidth={560}>
          <RequestForm myBranches={myBranches} allBranches={branches} initialPart={modal.row} onDone={done} onCancel={() => setModal(null)} />
        </Modal>
      )}
      {modal?.kind === 'float' && (
        <Modal title="Issue a float part" subtitle={`${modal.row.partCode} · ${modal.row.description}`} onClose={() => setModal(null)} maxWidth={560}>
          <FloatIssueForm myBranches={myBranches} allBranches={branches} initialPart={modal.row} onDone={done} onCancel={() => setModal(null)} />
        </Modal>
      )}
      {modal?.kind === 'line' && (
        <StockLineModal row={modal.row} myBranches={myBranches} onClose={() => setModal(null)} onDone={done} />
      )}
      {modal?.kind === 'changeId' && (
        <ChangePartIdModal row={modal.row} onClose={() => setModal(null)} onDone={done} />
      )}
      {modal?.kind === 'correct' && (
        <CorrectModal row={modal.row} myBranches={myBranches} onClose={() => setModal(null)} onDone={done} />
      )}
    </div>
  )
}

/** Set a branch's quantity to what was counted. The reason is required; the old number stays in the history. */
function CorrectModal(props: {
  row: StockRow
  myBranches: { id: number; code: string; name: string }[]
  onClose: () => void
  onDone: (message: string) => void
}) {
  const [branchId, setBranchId] = useState(props.myBranches[0]?.id ?? 0)
  const held = (branch: number, t: PartType, q: PartQuality | '') =>
    props.row.cells.find((c) => c.branchId === branch && c.partType === t && c.quality === q)?.quantity ?? 0
  const first = props.row.cells.find((c) => c.branchId === branchId)
  const [type, setType] = useState<PartType>(first?.partType ?? 'NEW')
  const [quality, setQuality] = useState<PartQuality | ''>(first?.quality ?? 'NEW')
  const current = held(branchId, type, quality)
  const [value, setValue] = useState(String(current))
  const [reason, setReason] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const code = props.myBranches.find((b) => b.id === branchId)?.code ?? ''

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    const n = Number(value)
    if (!Number.isInteger(n) || n < 0) { setError('The counted quantity must be a whole number, 0 or more.'); return }
    if (quality === '') { setError('Choose the quality.'); return }
    if (n === current) { setError(`${code} already holds ${current}.`); return }
    setSaving(true)
    try {
      await sparePartsApi.correct({ branchId, partId: props.row.partId, newQuantity: n, reason: reason.trim(), partType: type, quality })
      props.onDone(`${code} now holds ${n} of ${props.row.partCode} (was ${current}).`)
    } catch (err) {
      setError(apiMessage(err, 'Could not correct this quantity.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Correct a quantity" subtitle={`${props.row.partCode} · ${props.row.description}`} onClose={props.onClose} maxWidth={480}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        {props.myBranches.length > 1 && (
          <Field label="Branch">
            <select
              value={branchId}
              onChange={(e) => {
                const id = Number(e.target.value)
                setBranchId(id)
                setValue(String(held(id, type, quality)))
              }}
              style={inputStyle}
            >
              {props.myBranches.map((b) => <option key={b.id} value={b.id}>{b.name} ({b.code})</option>)}
            </select>
          </Field>
        )}
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
          <TypeQualityFields type={type} quality={quality}
            onChange={(t, q) => { setType(t); setQuality(q); setValue(String(held(branchId, t, q))) }} />
        </div>
        <Hint>The system says <strong>{code}</strong> holds <strong>{current}</strong>. Enter what you actually counted.</Hint>
        <Field label="Counted quantity">
          <input type="number" min={0} step={1} value={value} onChange={(e) => setValue(e.target.value)} required style={inputStyle} />
        </Field>
        <Field label="Reason" hint="Required. It is kept in the history next to the old number.">
          <input value={reason} onChange={(e) => setReason(e.target.value)} required maxLength={500} style={inputStyle} />
        </Field>
        <ErrorBanner message={error} />
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 9 }}>
          <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={props.onClose}>Cancel</button>
          <button type="submit" disabled={saving} style={{ ...primaryBtn(saving), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            {saving && <Spinner />} Save correction
          </button>
        </div>
      </form>
    </Modal>
  )
}
