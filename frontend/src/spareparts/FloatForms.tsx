import { useState, type FormEvent } from 'react'
import { apiMessage, sparePartsApi, type FloatRow, type SpareBranch, type StockRow } from '../api/spareParts'
import { ErrorBanner, Field, Modal, Spinner, TextInput, ghostBtn, inputStyle, istToday, primaryBtn } from '../shell/ui'
import { floatLines, lineLabel } from './stockLine'
import { Hint, PartPicker, mono } from './spareUi'

function Buttons(props: { saving: boolean; label: string; onCancel?: () => void }) {
  return (
    <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 9 }}>
      {props.onCancel && <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={props.onCancel}>Back</button>}
      <button type="submit" disabled={props.saving} style={{ ...primaryBtn(props.saving), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
        {props.saving && <Spinner />} {props.label}
      </button>
    </div>
  )
}

/** Lend float parts to the showroom: they leave the branch's float stock until they are returned. */
export function FloatIssueForm(props: {
  myBranches: SpareBranch[]
  allBranches: SpareBranch[]
  initialPart?: StockRow | null
  onDone: (message: string) => void
  onCancel?: () => void
}) {
  const [part, setPart] = useState<StockRow | null>(props.initialPart ?? null)
  const firstWithFloat = props.myBranches.find((b) => floatLines(props.initialPart?.cells ?? [], b.id).length > 0)
  const [branchId, setBranchId] = useState(firstWithFloat?.id ?? props.myBranches[0]?.id ?? 0)
  const [quality, setQuality] = useState('')
  const [quantity, setQuantity] = useState('1')
  const [issuedTo, setIssuedTo] = useState('')
  const [purpose, setPurpose] = useState('')
  const [expected, setExpected] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  const lines = floatLines(part?.cells ?? [], branchId)
  const line = lines.find((c) => c.quality === quality) ?? lines[0]
  const code = props.myBranches.find((b) => b.id === branchId)?.code ?? ''

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    const q = Number(quantity)
    if (!part) { setError('Pick the part first.'); return }
    if (!line) { setError(`${code} has no float stock of ${part.partCode}.`); return }
    if (!Number.isInteger(q) || q < 1) { setError('Quantity must be a whole number, 1 or more.'); return }
    if (q > line.quantity) { setError(`${code} holds ${line.quantity} float, so ${q} cannot be issued.`); return }
    setSaving(true)
    try {
      const { data } = await sparePartsApi.issueFloat({
        branchId, partId: part.partId, quality: line.quality, quantity: q, issuedTo: issuedTo.trim(),
        purpose: purpose.trim() || undefined, expectedReturn: expected || undefined,
      })
      props.onDone(`${data.floatNo}: ${q} × ${part.partCode} issued to ${issuedTo.trim()}. Mark it returned on the Float tab.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not issue this float.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {props.myBranches.length > 1 && (
        <Field label="Issue from branch">
          <select value={branchId} onChange={(e) => setBranchId(Number(e.target.value))} style={inputStyle}>
            {props.myBranches.map((b) => <option key={b.id} value={b.id}>{b.name} ({b.code})</option>)}
          </select>
        </Field>
      )}
      <Field label="Part">
        <PartPicker value={part} onChange={setPart} branches={props.allBranches} autoFocus={!props.initialPart} type="FLOAT" inStockOnly />
      </Field>
      {part && (lines.length === 0
        ? <Hint><strong>{code}</strong> has no float stock of this part.</Hint>
        : <Hint><strong>{code}</strong> holds <strong>{line?.quantity}</strong> float{line?.bin ? <> in <span style={mono}>{line.bin}</span></> : null}.</Hint>)}
      {lines.length > 1 && (
        <Field label="Which float stock?">
          <select value={line?.quality ?? ''} onChange={(e) => setQuality(e.target.value)} style={inputStyle}>
            {lines.map((c) => <option key={c.quality} value={c.quality}>{lineLabel(c)} — {c.quantity}</option>)}
          </select>
        </Field>
      )}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
        <Field label="Quantity">
          <input type="number" min={1} step={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} required style={inputStyle} />
        </Field>
        <Field label="Issued to" hint="Who is taking it">
          <TextInput value={issuedTo} onChange={setIssuedTo} required maxLength={120} placeholder="e.g. Ramesh, showroom" />
        </Field>
        <Field label="Return expected on" hint="Optional">
          <input type="date" min={istToday()} value={expected} onChange={(e) => setExpected(e.target.value)} style={inputStyle} />
        </Field>
      </div>
      <Field label="Used for" hint="Optional">
        <TextInput value={purpose} onChange={setPurpose} maxLength={500} />
      </Field>
      <ErrorBanner message={error} />
      <Buttons saving={saving} label="Issue float" onCancel={props.onCancel} />
    </form>
  )
}

/** Some or all of the units came back. */
export function FloatReturnModal(props: { row: FloatRow; onClose: () => void; onDone: (message: string) => void }) {
  const r = props.row
  const [quantity, setQuantity] = useState(String(r.qtyOut))
  const [bin, setBin] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    const q = Number(quantity)
    if (!Number.isInteger(q) || q < 1 || q > r.qtyOut) { setError(`Return a whole number between 1 and ${r.qtyOut}.`); return }
    setSaving(true)
    try {
      await sparePartsApi.returnFloat(r.id, { quantity: q, bin: bin.trim() || undefined, note: note.trim() || undefined })
      props.onDone(`${r.floatNo}: ${q} × ${r.partCode} back in ${r.branchCode}.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not take this return.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Return float" subtitle={`${r.floatNo} · ${r.partCode} · ${r.branchCode}`} onClose={props.onClose} maxWidth={480}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <Hint><strong>{r.qtyOut}</strong> still with {r.issuedTo}.</Hint>
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
          <Field label="Quantity returned">
            <input type="number" min={1} max={r.qtyOut} step={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} required style={inputStyle} />
          </Field>
          <Field label="Bin number" hint="Only if it goes to a different bin">
            <TextInput value={bin} onChange={setBin} maxLength={60} />
          </Field>
        </div>
        <Field label="Note" hint="Optional: condition on return">
          <TextInput value={note} onChange={setNote} maxLength={300} />
        </Field>
        <ErrorBanner message={error} />
        <Buttons saving={saving} label="Save return" onCancel={props.onClose} />
      </form>
    </Modal>
  )
}

/** Lost or damaged: what is still out is written off with a reason. */
export function FloatCloseModal(props: { row: FloatRow; onClose: () => void; onDone: (message: string) => void }) {
  const r = props.row
  const [reason, setReason] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    setSaving(true)
    try {
      await sparePartsApi.closeFloat(r.id, reason.trim())
      props.onDone(`${r.floatNo} closed: ${r.qtyOut} × ${r.partCode} not returned.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not close this float.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Close as not returned" subtitle={`${r.floatNo} · ${r.partCode} · ${r.branchCode}`} onClose={props.onClose} maxWidth={480}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <Hint>The <strong>{r.qtyOut}</strong> still with {r.issuedTo} will not come back to stock. This cannot be undone.</Hint>
        <Field label="Reason" hint="Required: lost, damaged…">
          <TextInput value={reason} onChange={setReason} required maxLength={500} autoFocus />
        </Field>
        <ErrorBanner message={error} />
        <Buttons saving={saving} label="Close float" onCancel={props.onClose} />
      </form>
    </Modal>
  )
}
