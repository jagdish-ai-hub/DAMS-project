import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import type { MasterRow } from '../api/masters'
import { autofillApi, type AutofillRead } from '../api/receiptAutofill'
import { ErrorBanner, Spinner, ghostBtn } from '../shell/ui'
import AutofillDialog, { type AutofillChoice } from './AutofillDialog'

/**
 * "Fill from invoice PDF" on New Receipt (rev 107, trial). Shows nothing unless the organization's flag is on.
 * The chosen PDF is handed back to the form, which attaches it to the receipt when it is saved.
 */
export default function AutofillPanel(props: {
  claimTypes: MasterRow[]
  attached: File | null
  onFill: (choice: AutofillChoice, file: File) => void
  onKeep: (file: File | null) => void
}) {
  const [enabled, setEnabled] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [open, setOpen] = useState<{ read: AutofillRead; file: File } | null>(null)
  const input = useRef<HTMLInputElement>(null)

  useEffect(() => {
    let live = true
    autofillApi.status().then(({ data }) => live && setEnabled(data.enabled)).catch(() => {})
    return () => { live = false }
  }, [])

  if (!enabled) return null

  async function pick(e: ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    setError('')
    setBusy(true)
    try {
      const { data } = await autofillApi.read(file)
      setOpen({ read: data, file })
    } catch (err) {
      setError((err as { response?: { data?: { message?: string } } })?.response?.data?.message
        ?? 'Could not read this PDF. Type the receipt as usual.')
    } finally {
      setBusy(false)
    }
  }

  // The trial log is a courtesy: a failure to write it never gets in the cashier's way.
  const log = (confirmed: boolean, changed: string[]) => {
    if (open) autofillApi.outcome(open.read.readId, confirmed, changed).catch(() => {})
  }

  return (
    <div style={{ marginTop: 12 }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap', border: '1.5px dashed var(--navy2)', borderRadius: 10, padding: '10px 14px', background: 'var(--surface)' }}>
        <input ref={input} type="file" accept="application/pdf,.pdf" onChange={pick} aria-label="Invoice PDF" style={{ display: 'none' }} />
        <button type="button" onClick={() => input.current?.click()} disabled={busy}
          style={{ ...ghostBtn, minHeight: 40, display: 'inline-flex', alignItems: 'center', gap: 8 }}>
          {busy && <Spinner />} Fill from invoice PDF
        </button>
        <span style={{ fontSize: '0.76rem', color: 'var(--muted)', flex: '1 1 220px' }}>
          Trial. Upload an Eicher tax invoice or claim: you check what was read before anything is filled.
        </span>
      </div>
      <ErrorBanner message={error} />
      {props.attached && (
        <div style={{ fontSize: '0.78rem', color: 'var(--muted)', marginTop: 6, display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
          <span><strong style={{ color: 'var(--ink)' }}>{props.attached.name}</strong> will be attached when you save.</span>
          <button type="button" onClick={() => props.onKeep(null)}
            style={{ background: 'none', border: 'none', color: 'var(--navy2)', fontWeight: 700, fontSize: '0.76rem', cursor: 'pointer', minHeight: 32 }}>
            Do not attach
          </button>
        </div>
      )}
      {open && (
        <AutofillDialog
          read={open.read}
          file={open.file}
          claimTypes={props.claimTypes}
          onConfirm={(choice, changed) => { log(true, changed); setOpen(null); props.onFill(choice, open.file) }}
          onSkip={() => { log(false, []); setOpen(null); props.onKeep(open.file) }}
          onCancel={() => { log(false, []); setOpen(null) }}
        />
      )}
    </div>
  )
}
