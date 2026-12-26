import { useEffect, useState, type FormEvent } from 'react'
import { apiMessage, sparePartsApi, type BinChangeRow, type PartQuality, type PartType, type SpareBranch, type StockRow } from '../api/spareParts'
import { ErrorBanner, Field, Modal, Spinner, TextInput, fmtDateTime, ghostBtn, inputStyle, primaryBtn } from '../shell/ui'
import { useSpareAccess } from './SpareAccessContext'
import { TypeQualityFields, lineKey, lineLabel } from './stockLine'
import { Hint, mono } from './spareUi'

/** For one stock line: change its bin number, or move some of it to another type / quality. */
export default function StockLineModal(props: {
  row: StockRow
  myBranches: SpareBranch[]
  onClose: () => void
  onDone: (message: string) => void
}) {
  const { can } = useSpareAccess()
  const lines = props.row.cells.filter((c) => props.myBranches.some((b) => b.id === c.branchId)
    && (can('CHANGE_BIN', c.branchId) || can('CORRECT_QTY', c.branchId)))
  const id = (c: StockRow['cells'][number]) => `${c.branchId}/${lineKey(c)}`
  const [chosen, setChosen] = useState(lines[0] ? id(lines[0]) : '')
  const line = lines.find((c) => id(c) === chosen) ?? lines[0]
  const code = (branchId: number) => props.myBranches.find((b) => b.id === branchId)?.code ?? ''

  const mayBin = !!line && can('CHANGE_BIN', line.branchId)
  const mayType = !!line && can('CORRECT_QTY', line.branchId) && line.quantity > 0
  const [tab, setTab] = useState<'bin' | 'type'>('bin')
  const showing = tab === 'bin' && mayBin ? 'bin' : mayType ? 'type' : 'bin'

  const [bin, setBin] = useState(line?.bin ?? '')
  const [toType, setToType] = useState<PartType>('USED')
  const [toQuality, setToQuality] = useState<PartQuality | ''>('')
  const [quantity, setQuantity] = useState('1')
  const [reason, setReason] = useState('')
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  const [history, setHistory] = useState<BinChangeRow[]>([])

  useEffect(() => {
    sparePartsApi.binHistory(props.row.partId).then(({ data }) => setHistory(data)).catch(() => setHistory([]))
  }, [props.row.partId])

  async function submit(e: FormEvent) {
    e.preventDefault()
    if (!line) return
    setError('')
    const base = { branchId: line.branchId, partId: props.row.partId, partType: line.partType, quality: line.quality }
    const q = Number(quantity)
    if (showing === 'type') {
      if (toQuality === '') { setError('Choose the quality.'); return }
      if (toType === line.partType && toQuality === line.quality) { setError('Choose a different type or quality.'); return }
      if (!Number.isInteger(q) || q < 1 || q > line.quantity) { setError(`Enter a whole number between 1 and ${line.quantity}.`); return }
    } else if (bin.trim() === (line.bin ?? '')) {
      setError('Enter a different bin number.'); return
    }
    setSaving(true)
    try {
      if (showing === 'bin') {
        await sparePartsApi.changeBin({ ...base, bin: bin.trim() })
        props.onDone(`${props.row.partCode} at ${code(line.branchId)}: bin is now ${bin.trim() || 'blank'}.`)
      } else {
        await sparePartsApi.reclassify({ ...base, toType, toQuality: toQuality as PartQuality, quantity: q, reason: reason.trim() })
        props.onDone(`${q} × ${props.row.partCode} at ${code(line.branchId)} changed to ${lineLabel({ partType: toType, quality: toQuality as PartQuality })}.`)
      }
    } catch (err) {
      setError(apiMessage(err, 'Could not save this change.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Bin number and type" subtitle={`${props.row.partCode} · ${props.row.description}`} onClose={props.onClose} maxWidth={560}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <Field label="Stock line">
          <select value={line ? id(line) : ''} style={inputStyle}
            onChange={(e) => { setChosen(e.target.value); setBin(lines.find((c) => id(c) === e.target.value)?.bin ?? ''); setError('') }}>
            {lines.map((c) => <option key={id(c)} value={id(c)}>{code(c.branchId)} · {lineLabel(c)} · {c.quantity}{c.bin ? ` · ${c.bin}` : ''}</option>)}
          </select>
        </Field>
        {mayBin && mayType && (
          <div role="tablist" style={{ display: 'flex', gap: 8 }}>
            {([['bin', 'Change bin'], ['type', 'Change type / quality']] as const).map(([key, label]) => (
              <button key={key} type="button" role="tab" aria-selected={showing === key} onClick={() => { setTab(key); setError('') }}
                style={{ ...ghostBtn, minHeight: 36, background: showing === key ? 'var(--navy3)' : '#fff' }}>
                {label}
              </button>
            ))}
          </div>
        )}
        {showing === 'bin' ? (
          <Field label="New bin number" hint="Leave blank to clear it">
            <TextInput value={bin} onChange={setBin} maxLength={60} placeholder="e.g. BOX-2" />
          </Field>
        ) : (
          <>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(150px, 1fr))', gap: 12 }}>
              <TypeQualityFields type={toType} quality={toQuality} typeLabel="Change to type" qualityLabel="Quality"
                onChange={(t, q) => { setToType(t); setToQuality(q) }} />
              <Field label="Quantity">
                <input type="number" min={1} max={line?.quantity} step={1} value={quantity} onChange={(e) => setQuantity(e.target.value)} required style={inputStyle} />
              </Field>
            </div>
            <Field label="Reason" hint="Required. It is kept in the history.">
              <TextInput value={reason} onChange={setReason} required maxLength={400} />
            </Field>
          </>
        )}
        {history.length > 0 && (
          <div>
            <Hint>Earlier bin changes</Hint>
            <ul style={{ margin: '4px 0 0', paddingLeft: 18, fontSize: '0.76rem', color: 'var(--muted)' }}>
              {history.slice(0, 5).map((h) => (
                <li key={h.id}>
                  {h.branchCode} {lineLabel(h)}: <span style={mono}>{h.oldBin ?? 'blank'}</span> → <span style={mono}>{h.newBin ?? 'blank'}</span> · {h.userName} · {fmtDateTime(h.changedAt)}
                </li>
              ))}
            </ul>
          </div>
        )}
        <ErrorBanner message={error} />
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 9 }}>
          <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={props.onClose}>Cancel</button>
          <button type="submit" disabled={saving || !line} style={{ ...primaryBtn(saving || !line), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            {saving && <Spinner />} Save
          </button>
        </div>
      </form>
    </Modal>
  )
}
