import { useEffect, useState, type FormEvent } from 'react'
import { apiMessage, sparePartsApi, type PartCodeHistoryRow, type StockRow } from '../api/spareParts'
import { ErrorBanner, Field, Modal, Spinner, TextInput, fmtDateTime, ghostBtn, inputStyle, primaryBtn } from '../shell/ui'
import { Hint, mono } from './spareUi'

/**
 * Special operation: give a part a new ID (a manufacturer can re-number a part — EIC2 in 2024, EIC3 in 2026 — while older
 * vehicles still come in with the old one). The part, its stock and its history stay the same; the old ID keeps finding it.
 */
export default function ChangePartIdModal(props: { row: StockRow; onClose: () => void; onDone: (message: string) => void }) {
  const { row } = props
  const [newCode, setNewCode] = useState('')
  const [reason, setReason] = useState('')
  const [history, setHistory] = useState<PartCodeHistoryRow[]>([])
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    let cancelled = false
    sparePartsApi.partHistory(row.partId).then(({ data }) => { if (!cancelled) setHistory(data) }).catch(() => undefined)
    return () => { cancelled = true }
  }, [row.partId])

  async function submit(e: FormEvent) {
    e.preventDefault()
    setError('')
    setSaving(true)
    try {
      const { data } = await sparePartsApi.changePartCode(row.partId, { newCode: newCode.trim(), reason: reason.trim() })
      props.onDone(`${data.oldCode} is now ${data.newCode}. Searching for ${data.oldCode} still finds this part.`)
    } catch (err) {
      setError(apiMessage(err, 'Could not change the part ID.'))
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="Change part ID" subtitle={`${row.partCode} · ${row.description}`} onClose={props.onClose} maxWidth={500}>
      <form onSubmit={submit} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <Hint>
          Use this when the manufacturer gives the same part a new ID. Stock and history stay on the part, and
          <strong> {row.partCode}</strong> stays searchable as an earlier ID.
        </Hint>
        <Field label="New part ID">
          <input value={newCode} onChange={(e) => setNewCode(e.target.value)} required maxLength={40} autoFocus
            placeholder="e.g. EIC3" style={{ ...inputStyle, ...mono }} />
        </Field>
        <Field label="Reason" hint="Required. It is kept in the part's ID history.">
          <TextInput value={reason} onChange={setReason} maxLength={500} required placeholder="e.g. Eicher re-numbered this part in 2026" />
        </Field>
        {history.length > 0 && (
          <div>
            <div style={{ fontSize: '0.76rem', fontWeight: 600, color: 'var(--muted)', marginBottom: 4 }}>Earlier changes</div>
            <ul style={{ margin: 0, paddingLeft: 18, fontSize: '0.8rem', display: 'flex', flexDirection: 'column', gap: 2 }}>
              {history.map((h, i) => (
                <li key={i}><span style={mono}>{h.oldCode} → {h.newCode}</span> · {h.reason} · {h.userName} · {fmtDateTime(h.changedAt)}</li>
              ))}
            </ul>
          </div>
        )}
        <ErrorBanner message={error} />
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 9 }}>
          <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={props.onClose}>Cancel</button>
          <button type="submit" disabled={saving} style={{ ...primaryBtn(saving), minHeight: 38, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            {saving && <Spinner />} Change ID
          </button>
        </div>
      </form>
    </Modal>
  )
}
