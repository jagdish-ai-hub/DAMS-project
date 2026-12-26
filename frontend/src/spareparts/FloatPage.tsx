import { useCallback, useEffect, useState } from 'react'
import { apiMessage, sparePartsApi, type FloatRow } from '../api/spareParts'
import { Badge, ErrorBanner, Modal, SkeletonRows, card, fmtDate, fmtDateTime, ghostBtn, primaryBtn } from '../shell/ui'
import { FloatCloseModal, FloatIssueForm, FloatReturnModal } from './FloatForms'
import { useSpareAccess } from './SpareAccessContext'
import { QUALITY_LABEL } from './stockLine'
import { FlashBanner, Hint, mono, useFlash } from './spareUi'

type Dialog = { kind: 'return' | 'close'; row: FloatRow } | { kind: 'issue' }

/** Float parts lent to the showroom: what is still out, and what has come back. */
export default function FloatPage() {
  const { access, can } = useSpareAccess()
  const myBranches = access.branches.filter((b) => access.actBranchIds.includes(b.id))
  const [openOnly, setOpenOnly] = useState(true)
  const [rows, setRows] = useState<FloatRow[] | null>(null)
  const [error, setError] = useState('')
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const flash = useFlash()

  const load = useCallback(async () => {
    try {
      const { data } = await sparePartsApi.floats(openOnly)
      setRows(data)
      setError('')
    } catch (e) {
      setError(apiMessage(e, 'Could not load the floats.'))
    }
  }, [openOnly])

  useEffect(() => { setRows(null); load() }, [load])

  function done(message: string) {
    setDialog(null)
    flash.show(message)
    load()
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      <FlashBanner message={flash.message} />

      <section style={{ ...card, padding: '12px 14px', display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
        {[{ on: true, label: 'Still out' }, { on: false, label: 'All' }].map((f) => {
          const chosen = f.on === openOnly
          return (
            <button key={f.label} type="button" aria-pressed={chosen} onClick={() => setOpenOnly(f.on)}
              style={{
                border: `1px solid ${chosen ? 'var(--navy2)' : 'var(--line)'}`, background: chosen ? 'var(--navy3)' : '#fff',
                color: chosen ? 'var(--navy)' : 'var(--ink)', borderRadius: 999, padding: '6px 13px', fontSize: '0.8rem',
                fontWeight: 600, cursor: 'pointer', minHeight: 36,
              }}>
              {f.label}
            </button>
          )
        })}
        {can('FLOAT_ISSUE') && myBranches.length > 0 && (
          <button type="button" onClick={() => setDialog({ kind: 'issue' })} style={{ ...primaryBtn(), minHeight: 38, marginLeft: 'auto' }}>+ Issue float</button>
        )}
      </section>

      <ErrorBanner message={error} />

      {rows == null ? (
        <SkeletonRows rows={3} height={96} />
      ) : rows.length === 0 ? (
        <section style={{ ...card, color: 'var(--muted)', fontSize: '0.85rem' }}>
          {openOnly ? 'No float part is out right now.' : 'No float part has been issued yet.'}
        </section>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          {rows.map((r) => (
            <article key={r.id} style={{ ...card, padding: '14px 16px', display: 'flex', flexDirection: 'column', gap: 8 }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 10, flexWrap: 'wrap' }}>
                <span style={{ ...mono, fontWeight: 700, color: 'var(--muted)' }}>{r.floatNo}</span>
                {r.qtyOut > 0
                  ? <Badge tone={r.overdue ? 'red' : 'amber'}>{r.overdue ? 'Overdue' : 'Out'}</Badge>
                  : <Badge tone={r.qtyLost > 0 ? 'red' : 'green'}>{r.qtyLost > 0 ? 'Closed · not all returned' : 'Returned'}</Badge>}
                <span style={{ marginLeft: 'auto', fontSize: '0.76rem', color: 'var(--muted)' }}>{fmtDateTime(r.issuedAt)}</span>
              </div>
              <div style={{ display: 'flex', gap: 14, flexWrap: 'wrap', alignItems: 'center' }}>
                <div style={{ flex: '1 1 220px', minWidth: 0 }}>
                  <div style={{ ...mono, fontWeight: 700, color: 'var(--navy)' }}>{r.partCode}</div>
                  <div style={{ fontSize: '0.82rem' }}>{r.description}</div>
                  <div style={{ fontSize: '0.72rem', color: 'var(--muted)' }}>{QUALITY_LABEL[r.quality]}</div>
                </div>
                <span style={{ ...mono, fontWeight: 700, background: 'var(--navy3)', borderRadius: 6, padding: '3px 8px', color: 'var(--navy)' }}>{r.branchCode}</span>
                <div style={{ textAlign: 'right', minWidth: 76 }}>
                  <div style={{ fontSize: '1.15rem', fontWeight: 700, lineHeight: 1 }}>{r.qtyOut}</div>
                  <div style={{ fontSize: '0.7rem', color: 'var(--muted)' }}>out of {r.quantity}</div>
                </div>
              </div>
              <div style={{ fontSize: '0.76rem', color: 'var(--muted)', display: 'flex', flexDirection: 'column', gap: 2 }}>
                <span>Issued to <strong style={{ color: 'var(--ink)' }}>{r.issuedTo}</strong> by {r.issuedByName ?? 'unknown'}</span>
                {r.purpose && <span>Used for: {r.purpose}</span>}
                {r.expectedReturn && <span>Return expected {fmtDate(r.expectedReturn)}</span>}
                {r.qtyReturned > 0 && <span>{r.qtyReturned} returned</span>}
                {r.qtyLost > 0 && <span style={{ color: 'var(--red)' }}>{r.qtyLost} not returned: {r.lostReason} ({r.closedByName})</span>}
              </div>
              {(r.canReturn || r.canClose) && (
                <div style={{ display: 'flex', gap: 8, justifyContent: 'flex-end', flexWrap: 'wrap' }}>
                  {r.canClose && <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={() => setDialog({ kind: 'close', row: r })}>Not returned…</button>}
                  {r.canReturn && <button type="button" style={{ ...primaryBtn(), minHeight: 38 }} onClick={() => setDialog({ kind: 'return', row: r })}>Return</button>}
                </div>
              )}
            </article>
          ))}
        </div>
      )}
      <Hint>Float parts are lent, never sold: they cannot be billed to a job card.</Hint>

      {dialog?.kind === 'issue' && (
        <Modal title="Issue a float part" onClose={() => setDialog(null)} maxWidth={560}>
          <FloatIssueForm myBranches={myBranches} allBranches={access.branches} onDone={done} onCancel={() => setDialog(null)} />
        </Modal>
      )}
      {dialog?.kind === 'return' && <FloatReturnModal row={dialog.row} onClose={() => setDialog(null)} onDone={done} />}
      {dialog?.kind === 'close' && <FloatCloseModal row={dialog.row} onClose={() => setDialog(null)} onDone={done} />}
    </div>
  )
}
