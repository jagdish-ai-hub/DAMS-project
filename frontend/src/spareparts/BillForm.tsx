import { useMemo, useState, type FormEvent } from 'react'
import { apiMessage, sparePartsApi, type SpareBranch, type StockRow } from '../api/spareParts'
import { ErrorBanner, Field, TextInput, ghostBtn, inputStyle, primaryBtn, Spinner } from '../shell/ui'
import { Hint, PartPicker, mono } from './spareUi'
import { floatLines, lineKey, lineLabel, sellable } from './stockLine'

/**
 * Use a spare on a job card: the branch quantity goes down. The job card number is typed (Eicher's own number). The server
 * refuses a claim job card and anything above what the branch holds; this form only helps the person see those numbers first.
 */
export default function BillForm(props: {
  /** Branches the caller may act at. */
  myBranches: SpareBranch[]
  allBranches: SpareBranch[]
  initialPart?: StockRow | null
  initialBranchId?: number | null
  onDone: (message: string) => void
  onCancel?: () => void
}) {
  const [part, setPart] = useState<StockRow | null>(props.initialPart ?? null)
  const [branchId, setBranchId] = useState<number>(props.initialBranchId ?? props.myBranches[0]?.id ?? 0)
  const [quantity, setQuantity] = useState('1')
  const [jobCard, setJobCard] = useState('')
  const [vehicle, setVehicle] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  const [chosen, setChosen] = useState('')
  // Only stock that may be sold is offered: float is lent, never billed.
  const lines = useMemo(() => sellable(part?.cells ?? [], branchId), [part, branchId])
  const line = lines.find((c) => lineKey(c) === chosen) ?? lines[0]
  const held = line?.quantity ?? 0
  const floatHeld = floatLines(part?.cells ?? [], branchId).reduce((n, c) => n + c.quantity, 0)
  const branchCode = props.myBranches.find((b) => b.id === branchId)?.code ?? ''
  const qty = Number(quantity)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    if (!part) { setError('Pick the part first.'); return }
    if (!Number.isInteger(qty) || qty < 1) { setError('Quantity must be a whole number, 1 or more.'); return }
    if (qty > held) { setError(`${branchCode} holds ${held} of ${part.partCode}, so ${qty} cannot be used.`); return }
    if (!line) { setError(`${branchCode} holds 0 of ${part.partCode} that can be used.`); return }
    setSaving(true)
    try {
      const { data } = await sparePartsApi.bill({
        branchId, partId: part.partId, partType: line.partType, quality: line.quality, quantity: qty, jobCardNo: jobCard.trim(),
        vehicleNo: vehicle.trim() || undefined, note: note.trim() || undefined,
      })
      props.onDone(`Used ${qty} × ${part.partCode} on job card ${jobCard.trim()}. ${branchCode} now holds ${data.quantityAfter}.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not use this spare.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {props.myBranches.length > 1 && (
        <Field label="Use from branch">
          <select value={branchId} onChange={(e) => setBranchId(Number(e.target.value))} style={inputStyle}>
            {props.myBranches.map((b) => <option key={b.id} value={b.id}>{b.name} ({b.code})</option>)}
          </select>
        </Field>
      )}
      <Field label="Part">
        <PartPicker value={part} onChange={setPart} branches={props.allBranches} autoFocus={!props.initialPart} />
      </Field>
      {part && (
        <Hint>
          <strong>{branchCode}</strong> holds <strong>{held}</strong> of this part{line && lines.length === 1 && lineKey(line) !== 'NEW/NEW' && <> ({lineLabel(line)})</>}
          {part.cells.some((c) => c.branchId !== branchId && c.quantity > 0) && (
            <> · other branches: {props.allBranches.filter((b) => b.id !== branchId)
              .map((b) => ({ code: b.code, qty: part.cells.reduce((n, c) => (c.branchId === b.id ? n + c.quantity : n), 0) }))
              .filter((b) => b.qty > 0).map((b) => `${b.code} ${b.qty}`).join(', ')}</>
          )}
          .{floatHeld > 0 && <> {floatHeld} float cannot be used on a job card.</>}
        </Hint>
      )}
      {lines.length > 1 && (
        <Field label="Which stock?">
          <select value={line ? lineKey(line) : ''} onChange={(e) => setChosen(e.target.value)} style={inputStyle}>
            {lines.map((c) => <option key={lineKey(c)} value={lineKey(c)}>{lineLabel(c)} — {c.quantity}{c.bin ? ` · ${c.bin}` : ''}</option>)}
          </select>
        </Field>
      )}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 12 }}>
        <Field label="Quantity">
          <input type="number" min={1} step={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} required style={inputStyle} />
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
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 9 }}>
        {props.onCancel && <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={props.onCancel}>Cancel</button>}
        <button type="submit" disabled={saving} style={{ ...primaryBtn(saving), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
          {saving && <Spinner />} Use this spare
        </button>
      </div>
    </form>
  )
}
