import { useCallback, useEffect, useState, type FormEvent } from 'react'
import {
  apiMessage, sparePartsApi, type SpareBranch, type TransferCostRow, type TransferDetail, type TransferEventRow, type TransferRow,
} from '../api/spareParts'
import { ErrorBanner, Field, Modal, SkeletonRows, Spinner, TextInput, fmtDate, fmtDateTime, ghostBtn, inputStyle, inr, istToday, primaryBtn, td, th } from '../shell/ui'
import { Hint, mono } from './spareUi'
import { LineBadge } from './stockLine'

const EVENT_LABEL: Record<TransferEventRow['type'], string> = {
  EDITED: 'Edited',
  COST_ADDED: 'Transport cost added',
  COST_VOIDED: 'Transport cost voided',
  USED: 'Used on a job card',
}

const submitRow = { display: 'flex', justifyContent: 'flex-end', gap: 9 } as const

function SubmitButtons(props: { saving: boolean; label: string; onCancel: () => void }) {
  return (
    <div style={submitRow}>
      <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={props.onCancel}>Back</button>
      <button type="submit" disabled={props.saving} style={{ ...primaryBtn(props.saving), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
        {props.saving && <Spinner />} {props.label}
      </button>
    </div>
  )
}

/** The part is shown, never editable: a wrong part means cancel and raise a new request. */
function PartLine({ r }: { r: TransferRow }) {
  return (
    <div style={{ border: '1px solid var(--line)', borderRadius: 8, padding: '8px 11px', background: 'var(--bg)' }}>
      <div style={{ ...mono, fontWeight: 700, color: 'var(--navy)' }}>
        {r.partCode}
        {r.partEarlierCodes.length > 0 && <span style={{ fontWeight: 500, color: 'var(--muted)' }}> · earlier {r.partEarlierCodes.join(', ')}</span>}
      </div>
      <div style={{ fontSize: '0.8rem' }}>{r.description}</div>
      <LineBadge line={r} />
    </div>
  )
}

/**
 * Edit a request. While it is still waiting to be sent, the requesting branch may change the quantity, the supplying branch
 * and the job card; either branch may change the note until the part is received. The part itself never changes.
 */
export function EditRequestModal(props: {
  row: TransferRow
  branches: SpareBranch[]
  onClose: () => void
  onDone: (message: string) => void
}) {
  const r = props.row
  const [quantity, setQuantity] = useState(String(r.qtyRequested))
  const [fromId, setFromId] = useState(r.fromBranchId)
  const [jobCard, setJobCard] = useState(r.jobCardNo ?? '')
  const [note, setNote] = useState(r.note ?? '')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    const q = Number(quantity)
    if (r.canEditAll && (!Number.isInteger(q) || q < 1)) { setError('Quantity must be a whole number, 1 or more.'); return }
    setSaving(true)
    try {
      await sparePartsApi.editTransfer(r.id, {
        quantity: r.canEditAll ? q : null,
        fromBranchId: r.canEditAll ? fromId : null,
        jobCardNo: r.canEditAll ? jobCard.trim() : (r.jobCardNo ?? ''),
        note: note.trim(),
      })
      props.onDone(`${r.requestNo} updated.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not save the changes.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Edit request" subtitle={`${r.requestNo} · ${r.fromBranchCode} → ${r.toBranchCode}`} onClose={props.onClose} maxWidth={520}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <PartLine r={r} />
        <Hint>
          {r.canEditAll
            ? 'The part cannot be changed. If it is the wrong part, cancel this request and raise a new one.'
            : 'You can change the note only. The quantity, supplying branch and job card are changed by the requesting branch before the part is sent.'}
        </Hint>
        {r.canEditAll && (
          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
            <Field label="Ask which branch">
              <select value={fromId} onChange={(e) => setFromId(Number(e.target.value))} style={inputStyle}>
                {props.branches.filter((b) => b.id !== r.toBranchId).map((b) => <option key={b.id} value={b.id}>{b.name} ({b.code})</option>)}
              </select>
            </Field>
            <Field label="Quantity">
              <input type="number" min={1} step={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} required style={inputStyle} />
            </Field>
            <Field label="Job card number" hint="Optional">
              <input value={jobCard} onChange={(e) => setJobCard(e.target.value)} maxLength={40} inputMode="numeric" style={{ ...inputStyle, ...mono }} />
            </Field>
          </div>
        )}
        <Field label="Note" hint="Optional">
          <TextInput value={note} onChange={setNote} maxLength={500} />
        </Field>
        <ErrorBanner message={error} />
        <SubmitButtons saving={saving} label="Save changes" onCancel={props.onClose} />
      </form>
    </Modal>
  )
}

/** Use the received part on a job card straight from the request (no separate "Use a spare" step). */
export function UseRequestModal(props: { row: TransferRow; onClose: () => void; onDone: (message: string) => void }) {
  const r = props.row
  const remaining = (r.qtySent ?? 0) - r.qtyUsed
  const [quantity, setQuantity] = useState(String(Math.min(1, remaining) || 1))
  const [jobCard, setJobCard] = useState(r.jobCardNo ?? '')
  const [vehicle, setVehicle] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    const q = Number(quantity)
    if (!Number.isInteger(q) || q < 1) { setError('Quantity must be a whole number, 1 or more.'); return }
    if (q > remaining) { setError(`Only ${remaining} of the ${r.qtySent} received are still unused.`); return }
    setSaving(true)
    try {
      await sparePartsApi.useTransfer(r.id, {
        quantity: q, jobCardNo: jobCard.trim(), vehicleNo: vehicle.trim() || undefined, note: note.trim() || undefined,
      })
      props.onDone(`Used ${q} × ${r.partCode} on job card ${jobCard.trim()} from ${r.requestNo}.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not use this spare.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Use on job card" subtitle={`${r.requestNo} · ${r.partCode} · ${r.toBranchCode}`} onClose={props.onClose} maxWidth={520}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <PartLine r={r} />
        <Hint>
          <strong>{r.qtySent}</strong> received · <strong>{r.qtyUsed}</strong> used · <strong>{remaining}</strong> left to use. This takes the part out of {r.toBranchCode}’s stock.
        </Hint>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
          <Field label="Quantity">
            <input type="number" min={1} max={remaining} step={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} required style={inputStyle} />
          </Field>
          <Field label="Job card number" hint="Eicher's own number, as printed">
            <input value={jobCard} onChange={(e) => setJobCard(e.target.value)} required maxLength={40} inputMode="numeric"
              placeholder="e.g. 4010615068" style={{ ...inputStyle, ...mono }} />
          </Field>
          <Field label="Vehicle number" hint="Optional">
            <TextInput value={vehicle} onChange={setVehicle} maxLength={20} placeholder="e.g. OD02AB1234" />
          </Field>
        </div>
        <Field label="Note" hint="Optional">
          <TextInput value={note} onChange={setNote} maxLength={500} />
        </Field>
        <ErrorBanner message={error} />
        <SubmitButtons saving={saving} label="Use this spare" onCancel={props.onClose} />
      </form>
    </Modal>
  )
}

/** One request in full: transport cost lines (add / void), the history of changes, and the job cards it was used on. */
export function RequestDetailModal(props: { id: number; onClose: () => void; onChanged: () => void }) {
  const [detail, setDetail] = useState<TransferDetail | null>(null)
  const [error, setError] = useState('')
  const [adding, setAdding] = useState(false)
  const [voiding, setVoiding] = useState<TransferCostRow | null>(null)

  const load = useCallback(async () => {
    try {
      const { data } = await sparePartsApi.transfer(props.id)
      setDetail(data)
      setError('')
    } catch (e) {
      setError(apiMessage(e, 'Could not load this request.'))
    }
  }, [props.id])

  useEffect(() => { load() }, [load])

  function changed() {
    setAdding(false)
    setVoiding(null)
    load()
    props.onChanged()
  }

  const r = detail?.request
  return (
    <Modal title={r ? `Request ${r.requestNo}` : 'Request'} subtitle={r ? `${r.partCode} · ${r.fromBranchCode} → ${r.toBranchCode}` : undefined}
      onClose={props.onClose} maxWidth={680}>
      <ErrorBanner message={error} />
      {!detail || !r ? (
        <SkeletonRows rows={3} height={48} />
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
          <PartLine r={r} />

          <section>
            <div style={{ display: 'flex', alignItems: 'center', gap: 10, marginBottom: 8 }}>
              <h3 style={{ margin: 0, fontSize: '0.9rem' }}>Transport cost</h3>
              <span style={{ fontWeight: 700 }} aria-label="Transport cost total">{inr(r.transportTotal)}</span>
              {r.canAddCost && !adding && (
                <button type="button" style={{ ...ghostBtn, minHeight: 34, marginLeft: 'auto' }} onClick={() => setAdding(true)}>+ Add cost</button>
              )}
            </div>
            {adding && <AddCostForm id={r.id} onCancel={() => setAdding(false)} onDone={changed} />}
            {detail.costs.length === 0 ? (
              <Hint>No transport cost recorded for this request yet.</Hint>
            ) : (
              <div style={{ overflowX: 'auto' }}>
                <table style={{ width: '100%', borderCollapse: 'collapse', fontSize: '0.82rem' }}>
                  <thead>
                    <tr style={{ background: 'var(--bg)' }}>
                      <th style={th}>Date</th><th style={{ ...th, textAlign: 'right' }}>Amount</th><th style={th}>Carrier / note</th><th style={th}>By</th><th style={th}></th>
                    </tr>
                  </thead>
                  <tbody>
                    {detail.costs.map((c) => (
                      <tr key={c.id} style={{ opacity: c.voided ? 0.55 : 1 }}>
                        <td style={td}>{fmtDate(c.costDate)}</td>
                        <td style={{ ...td, textAlign: 'right', fontWeight: 700, textDecoration: c.voided ? 'line-through' : undefined }}>{inr(c.amount)}</td>
                        <td style={td}>
                          {[c.carrier, c.note].filter(Boolean).join(' · ') || '—'}
                          {c.voided && <div style={{ color: 'var(--red)', fontSize: '0.74rem' }}>Voided by {c.voidedByName}: {c.voidReason}</div>}
                        </td>
                        <td style={td}>{c.createdByName}</td>
                        <td style={{ ...td, textAlign: 'right' }}>
                          {!c.voided && r.canAddCost && (
                            <button type="button" style={{ ...ghostBtn, minHeight: 32 }} onClick={() => setVoiding(c)}>Void</button>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
            {voiding && <VoidCostForm id={r.id} cost={voiding} onCancel={() => setVoiding(null)} onDone={changed} />}
            <div style={{ marginTop: 6 }}><Hint>Cost only: it does not create an expense or change any cash drawer.</Hint></div>
          </section>

          {detail.uses.length > 0 && (
            <section>
              <h3 style={{ margin: '0 0 8px', fontSize: '0.9rem' }}>Used on job cards</h3>
              <ul style={{ margin: 0, paddingLeft: 18, fontSize: '0.82rem', display: 'flex', flexDirection: 'column', gap: 3 }}>
                {detail.uses.map((u) => (
                  <li key={u.id}>
                    {-u.qtyChange} × on job card <span style={mono}>{u.reference}</span>{u.vehicleNo && <> · {u.vehicleNo}</>} · {fmtDateTime(u.createdAt)} · {u.userName}
                  </li>
                ))}
              </ul>
            </section>
          )}

          <section>
            <h3 style={{ margin: '0 0 8px', fontSize: '0.9rem' }}>History</h3>
            {detail.events.length === 0 ? (
              <Hint>No changes have been made to this request.</Hint>
            ) : (
              <ul style={{ margin: 0, padding: 0, listStyle: 'none', display: 'flex', flexDirection: 'column', gap: 8, fontSize: '0.82rem' }}>
                {detail.events.map((ev) => (
                  <li key={ev.id} style={{ borderLeft: '3px solid var(--line)', paddingLeft: 10 }}>
                    <div><strong>{EVENT_LABEL[ev.type]}</strong> · {ev.userName} · <span style={{ color: 'var(--muted)' }}>{fmtDateTime(ev.createdAt)}</span></div>
                    {ev.detail && <div style={{ color: 'var(--muted)' }}>{ev.detail}</div>}
                  </li>
                ))}
              </ul>
            )}
          </section>
        </div>
      )}
    </Modal>
  )
}

function AddCostForm(props: { id: number; onCancel: () => void; onDone: () => void }) {
  const [date, setDate] = useState(istToday())
  const [amount, setAmount] = useState('')
  const [carrier, setCarrier] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    const a = Number(amount)
    if (!(a > 0)) { setError('Enter the amount paid, above zero.'); return }
    setSaving(true)
    try {
      await sparePartsApi.addTransferCost(props.id, { costDate: date, amount: a, carrier: carrier.trim() || undefined, note: note.trim() || undefined })
      props.onDone()
    } catch (err) {
      setError(apiMessage(err, 'Could not add the cost.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 10, border: '1px solid var(--line)', borderRadius: 8, padding: 12, marginBottom: 10 }}>
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: 10 }}>
        <Field label="Date"><input type="date" value={date} onChange={(e) => setDate(e.target.value)} required style={inputStyle} /></Field>
        <Field label="Amount (₹)"><input type="number" min={0.01} step="0.01" value={amount} onChange={(e) => setAmount(e.target.value)} required style={inputStyle} /></Field>
        <Field label="Carrier" hint="Optional"><TextInput value={carrier} onChange={setCarrier} maxLength={120} placeholder="e.g. bus parcel" /></Field>
      </div>
      <Field label="Note" hint="Optional"><TextInput value={note} onChange={setNote} maxLength={500} /></Field>
      <ErrorBanner message={error} />
      <SubmitButtons saving={saving} label="Save cost" onCancel={props.onCancel} />
    </form>
  )
}

function VoidCostForm(props: { id: number; cost: TransferCostRow; onCancel: () => void; onDone: () => void }) {
  const [reason, setReason] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    setSaving(true)
    try {
      await sparePartsApi.voidTransferCost(props.id, props.cost.id, reason.trim())
      props.onDone()
    } catch (err) {
      setError(apiMessage(err, 'Could not void this cost line.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 10, border: '1px solid var(--line)', borderRadius: 8, padding: 12, marginTop: 10 }}>
      <Field label={`Void the ${inr(props.cost.amount)} line of ${fmtDate(props.cost.costDate)}`} hint="Required. The line stays on the request, struck through.">
        <TextInput value={reason} onChange={setReason} maxLength={500} autoFocus required />
      </Field>
      <ErrorBanner message={error} />
      <SubmitButtons saving={saving} label="Void this line" onCancel={props.onCancel} />
    </form>
  )
}
