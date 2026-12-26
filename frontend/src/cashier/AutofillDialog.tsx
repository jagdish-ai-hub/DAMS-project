import { useEffect, useMemo, useState, type FormEvent, type ReactNode } from 'react'
import type { JobCardSearchHit } from '../api/jobCards'
import type { MasterRow } from '../api/masters'
import { autofillApi, type AutofillMatch, type AutofillRead } from '../api/receiptAutofill'
import { Modal, ghostBtn, inputStyle, primaryBtn } from '../shell/ui'

/** What the cashier confirmed in the popup — the New Receipt form is filled from this and nothing else. */
export interface AutofillChoice {
  values: {
    customerName: string; phone: string; vehicleNo: string; chassisNo: string; gstNo: string
    jobCardNo: string; invoiceNo: string; invoiceAmount: string; claimTypeId: number | ''
  }
  /** `id` null = a new customer, created by the server when the receipt is saved. */
  customer: { id: number | null; name: string; rename: boolean }
  vehicleId: number | null
  /** Set when the cashier chose to add the receipt to a job card that already has this number. */
  jobCard: JobCardSearchHit | null
}

type Values = AutofillChoice['values']

/** '' = not chosen yet; 'record' = the vehicle's owner under the recorded name; a number = that customer. */
type Pick = '' | 'record' | 'rename' | 'new' | number

export function claimTypeFor(kind: 'WARRANTY' | 'AMC' | null, claimTypes: MasterRow[]): number | '' {
  if (!kind) return ''
  const hit = claimTypes.find((c) => (kind === 'AMC' ? /amc/i.test(c.name) : /warr|wrnty/i.test(c.name) && !/amc/i.test(c.name)))
  return hit?.id ?? ''
}

function initialValues(read: AutofillRead, claimTypes: MasterRow[]): Values {
  const f = read.fields
  return {
    customerName: f.customerName ?? '', phone: f.phone ?? '', vehicleNo: f.vehicleNo ?? '', chassisNo: f.chassisNo ?? '',
    gstNo: f.gstNo ?? '', jobCardNo: f.jobCardNo ?? '', invoiceNo: f.invoiceNo ?? '',
    invoiceAmount: f.invoiceAmount != null ? String(f.invoiceAmount) : '', claimTypeId: claimTypeFor(f.claimKind, claimTypes),
  }
}

/** Pre-select only what is certain. A name on its own never picks a customer. */
function defaultPick(match: AutofillMatch, name: string): Pick {
  if (match.vehicle) return match.vehicle.sameName || !name.trim() ? 'record' : ''
  if (match.candidates.length === 0) return 'new'
  return match.candidates.find((c) => c.matchedOn === 'MOBILE' && c.sameName)?.customerId ?? ''
}

export default function AutofillDialog(props: {
  read: AutofillRead
  file: File
  claimTypes: MasterRow[]
  onConfirm: (choice: AutofillChoice, changed: string[]) => void
  onSkip: () => void
  onCancel: () => void
}) {
  const initial = useMemo(() => initialValues(props.read, props.claimTypes), [props.read, props.claimTypes])
  const [v, setV] = useState<Values>(initial)
  const [match, setMatch] = useState<AutofillMatch | null>(null)
  const [matching, setMatching] = useState(true)
  const [matchFailed, setMatchFailed] = useState(false)
  const [pick, setPick] = useState<Pick>('')
  const [link, setLink] = useState(true)

  const set = <K extends keyof Values>(k: K, value: Values[K]) => setV((prev) => ({ ...prev, [k]: value }))

  // Who and what these values already match; asked again (after a pause) whenever one of them is edited.
  useEffect(() => {
    let cancelled = false
    setMatching(true)
    const t = setTimeout(() => {
      autofillApi.match({
        customerName: v.customerName, phone: v.phone, vehicleNo: v.vehicleNo, jobCardNo: v.jobCardNo, invoiceNo: v.invoiceNo,
      })
        .then(({ data }) => {
          if (cancelled) return
          setMatch(data)
          setPick(defaultPick(data, v.customerName))
          setLink(true)
          setMatchFailed(false)
          setMatching(false)
        })
        .catch(() => { if (!cancelled) { setMatch(null); setMatchFailed(true); setMatching(false) } })
    }, match ? 400 : 0)
    return () => { cancelled = true; clearTimeout(t) }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [v.customerName, v.phone, v.vehicleNo, v.jobCardNo, v.invoiceNo])

  const jobCard = match?.jobCard ?? null
  const linking = jobCard != null && link
  const customerFromJob = linking && jobCard.customerId != null
  const needsPick = !customerFromJob && match != null && (match.vehicle != null || match.candidates.length > 0)
  const ready = !matching && (matchFailed || (match != null && (!needsPick || pick !== '')))

  function openPdf() {
    const url = URL.createObjectURL(props.file)
    window.open(url, '_blank', 'noopener')
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  }

  function confirm(e: FormEvent) {
    e.preventDefault()
    if (!ready) return
    const changed = (Object.keys(initial) as (keyof Values)[])
      .filter((k) => String(v[k]).trim() !== String(initial[k]).trim())
      .map((k) => (k === 'claimTypeId' ? 'claimType' : k))
    const owner = match?.vehicle ?? null
    let customer: AutofillChoice['customer'] = { id: null, name: v.customerName.trim(), rename: false }
    if (owner) {
      customer = pick === 'rename'
        ? { id: owner.customerId, name: v.customerName.trim(), rename: true }
        : { id: owner.customerId, name: owner.customerName, rename: false }
    } else if (typeof pick === 'number') {
      const c = match!.candidates.find((x) => x.customerId === pick)!
      customer = { id: c.customerId, name: c.name, rename: false }
    }
    props.onConfirm({ values: v, customer, vehicleId: owner?.vehicleId ?? null, jobCard: linking ? jobCard : null }, changed)
  }

  const f = props.read.fields
  const failed = props.read.checksTotal - props.read.checksPassed

  return (
    <Modal title="Check what was read" subtitle={`${props.read.documentLabel} · ${props.file.name}`} onClose={props.onCancel} maxWidth={640}>
      <form onSubmit={confirm} style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', gap: 10, flexWrap: 'wrap', alignItems: 'center' }}>
          <span style={{ fontSize: '0.78rem', color: 'var(--muted)' }}>Correct anything that is wrong. Nothing is filled until you confirm.</span>
          <button type="button" onClick={openPdf} style={{ ...ghostBtn, minHeight: 34, padding: '4px 12px', fontSize: '0.78rem' }}>Open PDF</button>
        </div>

        {failed > 0 && (
          <Notice tone="amber">
            {failed} of {props.read.checksTotal} totals on this PDF do not add up. Check the amount against the document.
          </Notice>
        )}
        {match && match.invoiceOn.length > 0 && (
          <Notice tone="red">Invoice {v.invoiceNo} is already on {match.invoiceOn.join(', ')}.</Notice>
        )}

        <div style={grid}>
          <Box label="Job card / DBM ID"><input value={v.jobCardNo} onChange={(e) => set('jobCardNo', e.target.value)} style={inputStyle} /></Box>
          <Box label="Vehicle number"><input value={v.vehicleNo} onChange={(e) => set('vehicleNo', e.target.value.toUpperCase())} disabled={linking && jobCard.vehicleId != null} style={inputStyle} /></Box>
        </div>
        {f.poNumber && <Hint>PO number on the PDF: {f.poNumber}</Hint>}
        {jobCard && (
          <label style={{ display: 'flex', gap: 8, alignItems: 'flex-start', fontSize: '0.82rem', background: 'var(--navy3)', borderRadius: 8, padding: '10px 12px' }}>
            <input type="checkbox" checked={link} onChange={(e) => setLink(e.target.checked)} style={{ marginTop: 3 }} />
            <span>
              Add this receipt to the existing job <strong>{jobCard.reference}</strong>
              {jobCard.customerName ? ` (${jobCard.customerName}${jobCard.vehicleNo ? `, ${jobCard.vehicleNo}` : ''})` : ''}.
              Its own invoice and job details are used.
            </span>
          </label>
        )}
        {match?.jobCardNote && <Notice tone="amber">{match.jobCardNote}</Notice>}

        <div style={grid}>
          <Box label="Customer name"><input value={v.customerName} onChange={(e) => set('customerName', e.target.value)} disabled={customerFromJob} style={inputStyle} /></Box>
          <Box label="Mobile"><input type="tel" inputMode="tel" value={v.phone} onChange={(e) => set('phone', e.target.value)} disabled={customerFromJob} style={inputStyle} /></Box>
        </div>
        {f.billToText && <Hint>Bill to on the PDF: {f.billToText}</Hint>}

        <div role="group" aria-label="Which customer" style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
          {matching ? <Hint>Looking for this customer…</Hint>
            : matchFailed ? <Notice tone="amber">Could not check for an existing customer. Check the name on the form before saving.</Notice>
            : customerFromJob ? <Hint>The customer comes from the job: <strong>{jobCard.customerName}</strong>.</Hint>
            : match?.vehicle ? (
              match.vehicle.sameName || !v.customerName.trim()
                ? <Notice tone="green">Existing customer: <strong>{match.vehicle.customerName}</strong> (vehicle {match.vehicle.vehicleNo} is on record).</Notice>
                : (
                  <>
                    <Notice tone="amber">Vehicle {match.vehicle.vehicleNo} is on record under <strong>{match.vehicle.customerName}</strong>. Which name is right?</Notice>
                    <Choice checked={pick === 'record'} onSelect={() => setPick('record')}>Keep “{match.vehicle.customerName}”</Choice>
                    <Choice checked={pick === 'rename'} onSelect={() => setPick('rename')}>Update their name to “{v.customerName.trim()}” when I save</Choice>
                  </>
                )
            ) : match && match.candidates.length > 0 ? (
              <>
                <Hint>Possible existing customers:</Hint>
                {match.candidates.map((c) => (
                  <Choice key={c.customerId} checked={pick === c.customerId} onSelect={() => setPick(c.customerId)}>
                    {c.name}{c.phone ? ` · ${c.phone}` : ''} <span style={{ color: 'var(--muted)' }}>({c.matchedOn === 'MOBILE' ? 'same mobile' : 'similar name'})</span>
                  </Choice>
                ))}
                <Choice checked={pick === 'new'} onSelect={() => setPick('new')}>New customer{v.customerName.trim() ? ` “${v.customerName.trim()}”` : ''}</Choice>
              </>
            ) : <Notice tone="blue">New customer: will be created when you save the receipt.</Notice>}
        </div>

        <div style={grid}>
          <Box label="Chassis number"><input value={v.chassisNo} onChange={(e) => set('chassisNo', e.target.value.toUpperCase())} disabled={linking} style={inputStyle} /></Box>
          <Box label="GST number"><input value={v.gstNo} onChange={(e) => set('gstNo', e.target.value.toUpperCase())} disabled={linking} style={inputStyle} /></Box>
          <Box label="Invoice number"><input value={v.invoiceNo} onChange={(e) => set('invoiceNo', e.target.value)} disabled={linking} style={inputStyle} /></Box>
          <Box label="Invoice amount"><input type="number" min={0} step="0.01" value={v.invoiceAmount} onChange={(e) => set('invoiceAmount', e.target.value)} disabled={linking} style={inputStyle} /></Box>
          <Box label="Claim type">
            <select value={v.claimTypeId} onChange={(e) => set('claimTypeId', e.target.value === '' ? '' : Number(e.target.value))} disabled={linking} style={inputStyle}>
              <option value="">— Not a claim —</option>
              {props.claimTypes.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
          </Box>
        </div>
        <Hint>The payment itself (amount received, mode, date) is not on the invoice: enter it on the form.</Hint>

        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 9, flexWrap: 'wrap' }}>
          <button type="button" style={{ ...ghostBtn, minHeight: 40 }} onClick={props.onSkip}>Skip, type myself</button>
          <button type="submit" style={{ ...primaryBtn(!ready), minHeight: 40 }} disabled={!ready}>Confirm and fill</button>
        </div>
      </form>
    </Modal>
  )
}

const grid = { display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))', gap: 10 } as const

function Box(props: { label: string; children: ReactNode }) {
  return (
    <label style={{ display: 'flex', flexDirection: 'column', gap: 4, fontSize: '0.74rem', fontWeight: 600, color: 'var(--muted)' }}>
      {props.label}
      {props.children}
    </label>
  )
}

function Hint({ children }: { children: ReactNode }) {
  return <div style={{ fontSize: '0.76rem', color: 'var(--muted)' }}>{children}</div>
}

const TONES = {
  amber: { background: 'var(--amber-bg)', color: 'var(--amber)' },
  red: { background: 'var(--red-bg, #FDECEC)', color: 'var(--red)' },
  green: { background: 'var(--green-bg, #E8F6EE)', color: 'var(--green)' },
  blue: { background: 'var(--navy3)', color: 'var(--navy)' },
}

function Notice(props: { tone: keyof typeof TONES; children: ReactNode }) {
  return <div role="status" style={{ ...TONES[props.tone], borderRadius: 8, padding: '8px 11px', fontSize: '0.8rem' }}>{props.children}</div>
}

function Choice(props: { checked: boolean; onSelect: () => void; children: ReactNode }) {
  return (
    <label style={{ display: 'flex', gap: 8, alignItems: 'center', minHeight: 34, fontSize: '0.82rem', cursor: 'pointer' }}>
      <input type="radio" name="autofill-customer" checked={props.checked} onChange={props.onSelect} />
      <span>{props.children}</span>
    </label>
  )
}
