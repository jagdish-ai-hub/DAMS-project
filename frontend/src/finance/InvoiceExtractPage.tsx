import { useCallback, useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react'
import { useNavigate } from 'react-router-dom'
import { invoiceExtractApi, type ExtractItem, type InvoiceExtract, type SavedInvoiceRow } from '../api/invoiceExtract'
import { apiError } from '../review/reviewShared'
import { card, cardTitle, ErrorBanner, fmtDateTime, ghostBtn, primaryBtn, Badge, Spinner, td, th } from '../shell/ui'
import { buildInvoiceCsv } from './invoiceExtractCsv'
import HelpButton from '../help/HelpButton'

/**
 * Extract invoice — a TEST tool (AGENT.md "Extract invoice", rev 98). The Finance Manager uploads an Eicher dealer PDF
 * (customer tax invoice, warranty / AMC claim or counter-sale spares invoice), the server reads it, and this page shows what was found: header, Spares,
 * Lube and Labour tables, free-under-warranty items, printed totals — and whether every figure reconciles with the
 * totals the document prints. Reading saves nothing. Before saving, **Edit** lets every figure be corrected (the checks re-run as
 * it changes); **Save** keeps the result as a record (rev 102) — with a warning, not a block, when checks fail or the document
 * number is already saved. A CSV can be downloaded. Where a record feeds into DAMS is decided later.
 */

const money = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const fmt = (v: number | undefined | null) => (v === undefined || v === null ? '' : money.format(v))

type ColSpec = { key: keyof ExtractItem; label: string; kind: 'text' | 'num' | 'qty' }
const COLS: ColSpec[] = [
  { key: 'sno', label: '#', kind: 'text' },
  { key: 'code', label: 'Code', kind: 'text' },
  { key: 'hsnSac', label: 'HSN / SAC', kind: 'text' },
  { key: 'gstRate', label: 'GST %', kind: 'qty' },
  { key: 'description', label: 'Description', kind: 'text' },
  { key: 'qty', label: 'Qty', kind: 'qty' },
  { key: 'uom', label: 'UoM', kind: 'text' },
  { key: 'manHr', label: 'Man hrs', kind: 'qty' },
  { key: 'ratePerHr', label: 'Rate / hr', kind: 'num' },
  { key: 'unitAmount', label: 'Unit price / rate', kind: 'num' },
  { key: 'discount', label: 'Discount', kind: 'num' },
  { key: 'handling', label: 'Handling', kind: 'num' },
  { key: 'taxable', label: 'Taxable', kind: 'num' },
  { key: 'cgst', label: 'CGST', kind: 'num' },
  { key: 'sgst', label: 'SGST', kind: 'num' },
  { key: 'igst', label: 'IGST', kind: 'num' },
  { key: 'kfc', label: 'KFC', kind: 'num' },
  { key: 'tds', label: 'TDS', kind: 'num' },
  { key: 'total', label: 'Total', kind: 'num' },
]

/** What the document says, without the checks — used to tell whether anything was edited. */
function contentKey(d: InvoiceExtract): string {
  return JSON.stringify([d.header, d.spares, d.lube, d.labour, d.freeItems, d.totals, d.hsnSummary])
}

type Confirm = { kind: 'checks'; failed: number } | { kind: 'duplicate'; rows: SavedInvoiceRow[] } | null

export default function InvoiceExtractPage() {
  const navigate = useNavigate()
  const fileInput = useRef<HTMLInputElement>(null)
  const [file, setFile] = useState<File | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [read, setRead] = useState<InvoiceExtract | null>(null)       // exactly as the reader returned it
  const [draft, setDraft] = useState<InvoiceExtract | null>(null)     // what is shown, and what Save keeps
  const [editing, setEditing] = useState(false)
  const [rechecking, setRechecking] = useState(false)
  const [saving, setSaving] = useState(false)
  const [savedId, setSavedId] = useState<number | null>(null)
  const [confirm, setConfirm] = useState<Confirm>(null)
  const [viewing, setViewing] = useState<SavedInvoiceRow | null>(null) // a saved record opened from the list (read-only)
  const [saved, setSaved] = useState<SavedInvoiceRow[] | null>(null)
  const recheckSeq = useRef(0)

  const loadSaved = useCallback(async () => {
    try {
      const { data } = await invoiceExtractApi.listSaved()
      setSaved(data)
    } catch (e) {
      setSaved([])
      setError(apiError(e, 'Could not load the saved invoices.'))
    }
  }, [])

  useEffect(() => { void loadSaved() }, [loadSaved])

  // While editing, the checks follow the figures: re-run on the server shortly after the last keystroke.
  const draftKey = draft ? contentKey(draft) : ''
  useEffect(() => {
    if (!editing || !draft) return
    const seq = ++recheckSeq.current
    setRechecking(true)
    const timer = window.setTimeout(async () => {
      try {
        const { data } = await invoiceExtractApi.recheck(draft)
        if (seq !== recheckSeq.current) return
        setDraft((d) => (d ? { ...d, checks: data.checks, problems: data.problems, checksPassed: data.checksPassed, checksTotal: data.checksTotal } : d))
      } catch (e) {
        if (seq === recheckSeq.current) setError(apiError(e, 'Could not re-check the edited figures.'))
      } finally {
        if (seq === recheckSeq.current) setRechecking(false)
      }
    }, 500)
    return () => window.clearTimeout(timer)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [draftKey, editing])

  async function readPdf() {
    if (!file) return
    setBusy(true)
    setError('')
    setRead(null)
    setDraft(null)
    setViewing(null)
    setSavedId(null)
    setConfirm(null)
    setEditing(false)
    try {
      const { data } = await invoiceExtractApi.extract(file)
      setRead(data)
      setDraft(data)
    } catch (e) {
      setError(apiError(e, 'Could not read this PDF.'))
    } finally {
      setBusy(false)
    }
  }

  function clear() {
    recheckSeq.current++
    setFile(null)
    setRead(null)
    setDraft(null)
    setViewing(null)
    setSavedId(null)
    setConfirm(null)
    setEditing(false)
    setRechecking(false)
    setError('')
    if (fileInput.current) fileInput.current.value = ''
  }

  function discardEdits() {
    recheckSeq.current++
    setDraft(read)
    setEditing(false)
    setRechecking(false)
  }

  function startSave() {
    if (!draft) return
    const failed = draft.checks.filter((c) => !c.ok).length + draft.problems.length
    if (failed > 0 || draft.checksTotal === 0) {
      setConfirm({ kind: 'checks', failed: draft.checksTotal === 0 ? -1 : failed })
      return
    }
    void doSave(false)
  }

  async function doSave(confirmDuplicate: boolean) {
    if (!read || !draft) return
    setSaving(true)
    setError('')
    try {
      const { data } = await invoiceExtractApi.save(read, draft, confirmDuplicate)
      if (!data.saved) {
        setConfirm({ kind: 'duplicate', rows: data.duplicates })
        return
      }
      setConfirm(null)
      setEditing(false)
      setSavedId(data.id ?? null)
      await loadSaved()
    } catch (e) {
      setError(apiError(e, 'Could not save this invoice.'))
    } finally {
      setSaving(false)
    }
  }

  async function openSaved(id: number) {
    setError('')
    try {
      const { data } = await invoiceExtractApi.getSaved(id)
      setRead(null)
      setDraft(data.invoice)
      setViewing(data.row)
      setSavedId(null)
      setConfirm(null)
      setEditing(false)
      window.scrollTo({ top: 0, behavior: 'smooth' })
    } catch (e) {
      setError(apiError(e, 'Could not open this saved invoice.'))
    }
  }

  function download() {
    if (!draft) return
    const blob = new Blob([buildInvoiceCsv(draft)], { type: 'text/csv;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${draft.fileName.replace(/\.pdf$/i, '')}-extracted.csv`
    document.body.appendChild(a)
    a.click()
    a.remove()
    URL.revokeObjectURL(url)
  }

  const edited = !!read && !!draft && contentKey(read) !== contentKey(draft)
  const empty = !!draft && draft.spares.length + draft.lube.length + draft.labour.length + draft.freeItems.length === 0
  const justRead = !!read && savedId === null

  let actions: ReactNode = null
  if (draft && viewing) {
    actions = <button type="button" onClick={download} disabled={empty} style={{ ...ghostBtn, minHeight: 38 }}>Download CSV</button>
  } else if (draft && read) {
    actions = (
      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
        {justRead && !editing && <button type="button" onClick={() => setEditing(true)} style={{ ...ghostBtn, minHeight: 38 }}>Edit</button>}
        {editing && <button type="button" onClick={() => setEditing(false)} style={{ ...ghostBtn, minHeight: 38 }}>Done editing</button>}
        {editing && edited && <button type="button" onClick={discardEdits} style={{ ...ghostBtn, minHeight: 38 }}>Discard edits</button>}
        <button type="button" onClick={download} disabled={empty} style={{ ...ghostBtn, minHeight: 38 }}>Download CSV</button>
        {savedId !== null
          ? <span role="status" style={{ alignSelf: 'center', fontWeight: 700, color: 'var(--green)', fontSize: '0.86rem' }}>✓ Saved (record #{savedId})</span>
          : <button type="button" onClick={startSave} disabled={saving || rechecking || empty} style={{ ...primaryBtn(saving || rechecking || empty), minHeight: 38 }}>
              {saving ? <><Spinner /> Saving…</> : rechecking ? 'Re-checking…' : 'Save'}
            </button>}
      </div>
    )
  }

  return (
    <div style={{ maxWidth: 1180, margin: '0 auto', display: 'flex', flexDirection: 'column', gap: 14 }}>
      <button type="button" onClick={() => navigate('/app')}
        style={{ background: 'none', border: 'none', color: 'var(--navy)', fontSize: '0.82rem', fontWeight: 600, cursor: 'pointer', padding: '4px 0', alignSelf: 'flex-start' }}>
        ← Approvals & Claims
      </button>
      <div style={{ display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between', gap: 12 }}>
        <div>
          <h1 style={{ fontSize: '1.3rem', color: 'var(--navy)', marginBottom: 4, display: 'flex', alignItems: 'center', gap: 10 }}>
            Extract invoice <Badge tone="amber">Beta</Badge>
          </h1>
          <div style={{ fontSize: '0.85rem', color: 'var(--muted)', maxWidth: 760 }}>
            Upload an Eicher dealer <strong>tax invoice</strong>, <strong>warranty / AMC claim</strong> or <strong>counter-sale spares invoice</strong> PDF.
            It is read and shown below. <strong>Edit</strong> any figure that was read wrongly, then <strong>Save</strong> to keep it as a record —
            nothing is posted to a job card, receipt or expense.
          </div>
        </div>
        <HelpButton slug="extracting-an-invoice" />
      </div>

      <section style={card}>
        <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
          <input ref={fileInput} type="file" accept="application/pdf,.pdf" aria-label="PDF file"
            onChange={(e) => { setFile(e.target.files?.[0] ?? null); setRead(null); setDraft(null); setViewing(null); setSavedId(null); setConfirm(null); setEditing(false); setError('') }}
            style={{ fontSize: '0.85rem', maxWidth: '100%' }} />
          <button type="button" onClick={readPdf} disabled={!file || busy} style={primaryBtn(!file || busy)}>
            {busy ? <><Spinner /> Reading…</> : 'Read the PDF'}
          </button>
          {(file || draft) && <button type="button" onClick={clear} style={{ ...ghostBtn, minHeight: 34 }}>Clear</button>}
        </div>
      </section>

      <ErrorBanner message={error} />

      {viewing && (
        <section style={{ ...card, borderLeft: '4px solid var(--navy)' }} role="status">
          <strong>Saved record #{viewing.id}</strong>
          {viewing.edited && <> <Badge tone="amber">Edited after reading</Badge></>}
          <div style={{ fontSize: '0.8rem', color: 'var(--muted)', marginTop: 2 }}>
            Saved by {viewing.savedByName ?? '—'} · {fmtDateTime(viewing.savedAt)}. A saved record is not changed — to correct it, read the PDF again and save a new copy.
          </div>
        </section>
      )}

      {confirm && (
        <section style={{ ...card, borderLeft: '4px solid var(--amber)' }} role="alertdialog" aria-label="Confirm save">
          {confirm.kind === 'checks' ? (
            <div style={{ fontSize: '0.88rem' }}>
              <strong>{confirm.failed < 0 ? 'Nothing on this document could be checked.' : `${confirm.failed} check${confirm.failed === 1 ? '' : 's'} do not pass.`}</strong>
              {' '}Save it anyway? The record will show how many checks passed.
            </div>
          ) : (
            <div style={{ fontSize: '0.88rem' }}>
              <strong>This invoice number is already saved.</strong>
              <ul style={{ margin: '6px 0', paddingLeft: 18, fontSize: '0.8rem', color: 'var(--muted)' }}>
                {confirm.rows.map((r) => <li key={r.id}>Record #{r.id} — {r.fileName}, saved {fmtDateTime(r.savedAt)}{r.savedByName ? ` by ${r.savedByName}` : ''}</li>)}
              </ul>
              Save another copy?
            </div>
          )}
          <div style={{ display: 'flex', gap: 8, marginTop: 10 }}>
            <button type="button" disabled={saving} onClick={() => void doSave(confirm.kind === 'duplicate')} style={primaryBtn(saving)}>
              {confirm.kind === 'duplicate' ? 'Save another copy' : 'Save anyway'}
            </button>
            <button type="button" onClick={() => setConfirm(null)} style={{ ...ghostBtn, minHeight: 34 }}>Cancel</button>
          </div>
        </section>
      )}

      {draft && (
        <Result r={draft} base={read ?? draft} editing={editing} edited={edited} rechecking={rechecking} actions={actions} onChange={setDraft} />
      )}

      <SavedList rows={saved} onOpen={(id) => void openSaved(id)} />
    </div>
  )
}

function SavedList({ rows, onOpen }: { rows: SavedInvoiceRow[] | null; onOpen: (id: number) => void }) {
  return (
    <section style={{ ...card, padding: 0, overflow: 'hidden' }} aria-label="Saved invoices">
      <h2 style={{ ...cardTitle, padding: '16px 18px 0', margin: '0 0 10px' }}>
        Saved invoices {rows && <span style={{ fontWeight: 400, color: 'var(--muted)' }}>— {rows.length === 100 ? 'latest 100' : rows.length}</span>}
      </h2>
      {rows === null ? (
        <div style={{ padding: '0 18px 16px', color: 'var(--muted)', fontSize: '0.85rem' }}>Loading…</div>
      ) : rows.length === 0 ? (
        <div style={{ padding: '0 18px 16px', color: 'var(--muted)', fontSize: '0.85rem' }}>Nothing saved yet. Read a PDF and press Save.</div>
      ) : (
        <div style={{ overflowX: 'auto' }}>
          <table style={{ ...tableStyle, minWidth: 760 }}>
            <thead>
              <tr style={{ background: 'var(--bg)' }}>
                <th style={th}>#</th><th style={th}>Document</th><th style={th}>Invoice / claim no</th><th style={th}>Job card</th><th style={th}>Vehicle</th>
                <th style={{ ...th, textAlign: 'right' }}>Amount</th><th style={th}>Checks</th><th style={th}>Saved</th><th style={th} />
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td style={td}>{r.id}</td>
                  <td style={td}>{r.documentLabel}{r.edited && <> <Badge tone="amber">Edited</Badge></>}</td>
                  <td style={{ ...td, fontFamily: 'Consolas, monospace' }}>{r.docNo ?? ''}</td>
                  <td style={td}>{r.jobCardNo ?? ''}</td>
                  <td style={td}>{r.vehicleNo ?? ''}</td>
                  <td style={{ ...td, textAlign: 'right' }}>{fmt(r.grandTotal)}</td>
                  <td style={{ ...td, color: r.checksTotal > 0 && r.checksPassed === r.checksTotal ? 'var(--green)' : 'var(--red)', fontWeight: 600 }}>{r.checksPassed}/{r.checksTotal}</td>
                  <td style={td}>{fmtDateTime(r.savedAt)}<div style={{ fontSize: '0.72rem', color: 'var(--muted)' }}>{r.savedByName ?? ''}</div></td>
                  <td style={td}><button type="button" onClick={() => onOpen(r.id)} style={{ ...ghostBtn, minHeight: 30 }} aria-label={`Open saved invoice ${r.id}`}>Open</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

const editBox: CSSProperties = { font: 'inherit', fontSize: '0.8rem', padding: '4px 6px', border: '1px solid var(--line)', borderRadius: 6, background: 'var(--card, #fff)', color: 'inherit', boxSizing: 'border-box' }

function NumInput({ value, onChange, label, width = 92 }: { value: number | undefined | null; onChange: (v: number | undefined) => void; label: string; width?: number }) {
  return (
    <input type="number" step="any" aria-label={label} value={value ?? ''} style={{ ...editBox, width, textAlign: 'right' }}
      onChange={(e) => onChange(e.target.value === '' ? undefined : Number(e.target.value))} />
  )
}

function Result({ r, base, editing, edited, rechecking, actions, onChange }: {
  r: InvoiceExtract; base: InvoiceExtract; editing: boolean; edited: boolean; rechecking: boolean; actions: ReactNode; onChange: (d: InvoiceExtract) => void
}) {
  const failed = r.checks.filter((c) => !c.ok)
  const allOk = r.checksTotal > 0 && failed.length === 0 && r.problems.length === 0
  return (
    <>
      <section style={{ ...card, borderLeft: `4px solid ${allOk ? 'var(--green)' : r.checksTotal === 0 ? 'var(--amber)' : 'var(--red)'}` }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}>
          <div style={{ flex: 1, minWidth: 260 }}>
            <div style={{ fontWeight: 700, color: 'var(--ink)' }}>{r.documentLabel} {edited && <Badge tone="amber">Edited</Badge>}</div>
            <div style={{ fontSize: '0.8rem', color: 'var(--muted)', marginTop: 2 }}>
              {r.fileName} · {r.spares.length} spares · {r.lube.length} lube · {r.labour.length} labour
              {r.freeItems.length > 0 ? ` · ${r.freeItems.length} replaced free under warranty` : ''}
            </div>
            <div role="status" style={{ marginTop: 8, fontSize: '0.86rem', fontWeight: 600, color: allOk ? 'var(--green)' : r.checksTotal === 0 ? 'var(--amber)' : 'var(--red)' }}>
              {rechecking
                ? 'Re-checking the figures…'
                : allOk
                  ? `All ${r.checksTotal} checks passed — every figure adds up to what the document prints.`
                  : r.checksTotal === 0
                    ? 'Nothing could be checked — this does not look like one of the invoice formats this tool reads.'
                    : `${failed.length} of ${r.checksTotal} checks failed — do not rely on this read; see the checks below.`}
            </div>
            {editing && (
              <div style={{ marginTop: 6, fontSize: '0.78rem', color: 'var(--muted)' }}>
                Editing — change any figure below; the checks follow it. When saved, the record is marked “Edited” and keeps the figures as first read.
              </div>
            )}
          </div>
          {actions}
        </div>
        {r.problems.length > 0 && (
          <ul style={{ margin: '10px 0 0', paddingLeft: 18, fontSize: '0.8rem', color: 'var(--red)' }}>
            {r.problems.map((p, i) => <li key={i}>{p}</li>)}
          </ul>
        )}
      </section>

      {r.header.length > 0 && (
        <section style={card} aria-label="Document details">
          <h2 style={cardTitle}>Document details</h2>
          <dl style={{ margin: 0, display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(260px, 1fr))', gap: '10px 22px' }}>
            {r.header.map((f, i) => (
              <div key={f.label} style={{ minWidth: 0 }}>
                <dt style={{ fontSize: '0.72rem', fontWeight: 700, color: 'var(--muted)', textTransform: 'uppercase', letterSpacing: '0.04em' }}>{f.label}</dt>
                <dd style={{ margin: '2px 0 0', fontSize: '0.88rem', overflowWrap: 'anywhere' }}>
                  {editing
                    ? <input aria-label={f.label} value={f.value} style={{ ...editBox, width: '100%' }}
                        onChange={(e) => onChange({ ...r, header: r.header.map((h, k) => (k === i ? { ...h, value: e.target.value } : h)) })} />
                    : f.value}
                </dd>
              </div>
            ))}
          </dl>
        </section>
      )}

      <ItemsTable title="Spares" items={r.spares} baseItems={base.spares} editing={editing} onChange={(items) => onChange({ ...r, spares: items })} />
      <ItemsTable title="Lube" items={r.lube} baseItems={base.lube} editing={editing} onChange={(items) => onChange({ ...r, lube: items })} />
      <ItemsTable title="Labour" items={r.labour} baseItems={base.labour} editing={editing} onChange={(items) => onChange({ ...r, labour: items })} />

      {r.freeItems.length > 0 && (
        <section style={{ ...card, padding: 0, overflow: 'hidden' }} aria-label="Replaced under warranty">
          <h2 style={{ ...cardTitle, padding: '16px 18px 0', margin: '0 0 10px' }}>Replaced under warranty / AMC / FOC <span style={{ fontWeight: 400, color: 'var(--muted)' }}>— listed, not charged</span></h2>
          <div style={{ overflowX: 'auto' }}>
            <table style={tableStyle}>
              <thead><tr style={{ background: 'var(--bg)' }}><th style={th}>#</th><th style={th}>Item code</th><th style={th}>Description</th><th style={{ ...th, textAlign: 'right' }}>Quantity</th></tr></thead>
              <tbody>
                {r.freeItems.map((f, i) => {
                  const set = (patch: Partial<typeof f>) => onChange({ ...r, freeItems: r.freeItems.map((x, k) => (k === i ? { ...x, ...patch } : x)) })
                  return editing ? (
                    <tr key={i}>
                      <td style={td}>{f.sno}</td>
                      <td style={td}><input aria-label={`Free item ${i + 1} code`} value={f.itemCode ?? ''} style={{ ...editBox, width: 130 }} onChange={(e) => set({ itemCode: e.target.value })} /></td>
                      <td style={td}><input aria-label={`Free item ${i + 1} description`} value={f.description ?? ''} style={{ ...editBox, width: '100%', minWidth: 200 }} onChange={(e) => set({ description: e.target.value })} /></td>
                      <td style={{ ...td, textAlign: 'right' }}><NumInput label={`Free item ${i + 1} quantity`} value={f.quantity} onChange={(v) => set({ quantity: v })} width={80} /></td>
                    </tr>
                  ) : (
                    <tr key={i}><td style={td}>{f.sno}</td><td style={{ ...td, fontFamily: 'Consolas, monospace' }}>{f.itemCode}</td><td style={td}>{f.description}</td><td style={{ ...td, textAlign: 'right' }}>{f.quantity}</td></tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {r.totals.length > 0 && (
        <section style={card} aria-label="Printed totals">
          <h2 style={cardTitle}>Totals printed on the document</h2>
          <dl style={{ margin: 0, display: 'grid', gridTemplateColumns: 'minmax(180px, 320px) auto', rowGap: 6, columnGap: 24, fontSize: '0.86rem', justifyContent: 'start', alignItems: 'center' }}>
            {r.totals.map((t, i) => (
              <div key={t.label} style={{ display: 'contents' }}>
                <dt style={{ color: 'var(--muted)' }}>{t.label}</dt>
                <dd style={{ margin: 0, fontWeight: 700, textAlign: 'right' }}>
                  {editing
                    ? <NumInput label={t.label} value={t.value} width={130}
                        onChange={(v) => onChange({ ...r, totals: r.totals.map((x, k) => (k === i ? { ...x, value: v ?? 0 } : x)) })} />
                    : fmt(t.value)}
                </dd>
              </div>
            ))}
          </dl>
        </section>
      )}

      {r.hsnSummary.length > 0 && (
        <details style={card} open={editing}>
          <summary style={{ cursor: 'pointer', fontWeight: 700, fontSize: '0.9rem' }}>HSN summary ({r.hsnSummary.length})</summary>
          <table style={{ ...tableStyle, marginTop: 8, maxWidth: 520 }}>
            <thead><tr style={{ background: 'var(--bg)' }}><th style={th}>HSN / SAC</th><th style={{ ...th, textAlign: 'right' }}>Taxable</th><th style={{ ...th, textAlign: 'right' }}>Total with tax</th></tr></thead>
            <tbody>
              {r.hsnSummary.map((h, i) => {
                const set = (patch: Partial<typeof h>) => onChange({ ...r, hsnSummary: r.hsnSummary.map((x, k) => (k === i ? { ...x, ...patch } : x)) })
                return editing ? (
                  <tr key={i}>
                    <td style={td}><input aria-label={`HSN ${i + 1}`} value={h.hsn} style={{ ...editBox, width: 110 }} onChange={(e) => set({ hsn: e.target.value })} /></td>
                    <td style={{ ...td, textAlign: 'right' }}><NumInput label={`HSN ${h.hsn} taxable`} value={h.taxable} onChange={(v) => set({ taxable: v })} /></td>
                    <td style={{ ...td, textAlign: 'right' }}><NumInput label={`HSN ${h.hsn} total`} value={h.total} onChange={(v) => set({ total: v })} /></td>
                  </tr>
                ) : (
                  <tr key={i}><td style={td}>{h.hsn}</td><td style={{ ...td, textAlign: 'right' }}>{fmt(h.taxable)}</td><td style={{ ...td, textAlign: 'right' }}>{fmt(h.total)}</td></tr>
                )
              })}
            </tbody>
          </table>
        </details>
      )}

      <details style={card} open={failed.length > 0}>
        <summary style={{ cursor: 'pointer', fontWeight: 700, fontSize: '0.9rem' }}>
          Checks — {r.checksPassed} of {r.checksTotal} passed
        </summary>
        <p style={{ fontSize: '0.78rem', color: 'var(--muted)', margin: '6px 0 8px' }}>
          Each line is recomputed (amount − discount = taxable, taxable + tax = total, tax = rate % of taxable), then the sections, the invoice total and the HSN summary are matched to the totals the document prints.
        </p>
        <ul style={{ listStyle: 'none', margin: 0, padding: 0, fontSize: '0.8rem' }}>
          {[...failed, ...r.checks.filter((c) => c.ok)].map((c, i) => (
            <li key={i} style={{ padding: '3px 0', color: c.ok ? 'var(--muted)' : 'var(--red)', fontWeight: c.ok ? 400 : 700 }}>
              {c.ok ? '✓' : '✗'} {c.name}{!c.ok && c.detail ? ` — ${c.detail}` : ''}
            </li>
          ))}
        </ul>
      </details>
    </>
  )
}

function ItemsTable({ title, items, baseItems, editing, onChange }: {
  title: string; items: ExtractItem[]; baseItems: ExtractItem[]; editing: boolean; onChange: (items: ExtractItem[]) => void
}) {
  if (items.length === 0 && !editing) {
    return (
      <section style={card} aria-label={title}>
        <h2 style={{ ...cardTitle, margin: 0 }}>{title} <span style={{ fontWeight: 400, color: 'var(--muted)' }}>— none on this document</span></h2>
      </section>
    )
  }
  // Show only the columns this document actually has (a tax invoice has no man-hours; a claim has no UoM). While editing, the
  // columns are the ones the document had when it was read, so an emptied cell can be filled in again.
  const probe = editing ? [...baseItems, ...items] : items
  const cols = COLS.filter((c) => probe.some((i) => i[c.key] !== undefined && i[c.key] !== null && i[c.key] !== ''))
  const sum = (key: 'taxable' | 'total') => items.reduce((a, i) => a + (i[key] ?? 0), 0)
  const setCell = (n: number, key: keyof ExtractItem, value: string | number | undefined) =>
    onChange(items.map((it, k) => (k === n ? { ...it, [key]: value } : it)))
  return (
    <section style={{ ...card, padding: 0, overflow: 'hidden' }} aria-label={title}>
      <h2 style={{ ...cardTitle, padding: '16px 18px 0', margin: '0 0 10px' }}>{title} <span style={{ fontWeight: 400, color: 'var(--muted)' }}>— {items.length} {items.length === 1 ? 'line' : 'lines'}</span></h2>
      <div style={{ overflowX: 'auto' }}>
        <table style={{ ...tableStyle, minWidth: 720 }}>
          <thead>
            <tr style={{ background: 'var(--bg)' }}>
              {cols.map((c) => <th key={c.key} style={{ ...th, textAlign: c.kind === 'text' ? 'left' : 'right', whiteSpace: 'nowrap' }}>{c.label}</th>)}
              {editing && <th style={th} />}
            </tr>
          </thead>
          <tbody>
            {items.map((i, n) => (
              <tr key={n}>
                {cols.map((c) => {
                  const v = i[c.key]
                  const label = `${title} line ${n + 1} ${c.label}`
                  return (
                    <td key={c.key} style={{ ...td, textAlign: c.kind === 'text' ? 'left' : 'right', fontFamily: c.key === 'code' || c.key === 'hsnSac' ? 'Consolas, monospace' : undefined, minWidth: c.key === 'description' ? 200 : undefined }}>
                      {editing
                        ? c.kind === 'num' || c.kind === 'qty'
                          ? <NumInput label={label} value={v as number | undefined} width={c.kind === 'qty' ? 70 : 92} onChange={(x) => setCell(n, c.key, x)} />
                          : <input aria-label={label} value={(v as string | undefined) ?? ''} style={{ ...editBox, width: c.key === 'description' ? '100%' : c.key === 'sno' || c.key === 'uom' ? 56 : 120 }}
                              onChange={(e) => setCell(n, c.key, e.target.value)} />
                        : c.kind === 'num' ? fmt(v as number | undefined) : (v as string | number | undefined) ?? ''}
                    </td>
                  )
                })}
                {editing && (
                  <td style={td}>
                    <button type="button" aria-label={`Remove ${title} line ${n + 1}`} onClick={() => onChange(items.filter((_, k) => k !== n))}
                      style={{ ...ghostBtn, minHeight: 28, padding: '0 8px', color: 'var(--red)' }}>✕</button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
          {items.length > 0 && (
            <tfoot>
              <tr style={{ background: 'var(--bg)', fontWeight: 700 }}>
                {cols.map((c, idx) => (
                  <td key={c.key} style={{ ...td, textAlign: c.kind === 'text' ? 'left' : 'right' }}>
                    {idx === 0 ? 'Sum' : c.key === 'taxable' ? fmt(sum('taxable')) : c.key === 'total' ? fmt(sum('total')) : ''}
                  </td>
                ))}
                {editing && <td style={td} />}
              </tr>
            </tfoot>
          )}
        </table>
      </div>
      {editing && (
        <div style={{ padding: '10px 18px 14px' }}>
          <button type="button" onClick={() => onChange([...items, { sno: String(items.length + 1) }])} style={{ ...ghostBtn, minHeight: 32 }}>+ Add {title.toLowerCase()} line</button>
        </div>
      )}
    </section>
  )
}

const tableStyle: CSSProperties = { width: '100%', borderCollapse: 'collapse', fontSize: '0.8rem' }
