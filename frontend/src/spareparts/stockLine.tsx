import type { PartQuality, PartType, StockCell } from '../api/spareParts'
import { Badge, Field, inputStyle } from '../shell/ui'

/** A stock line is part + type + quality at a branch. The labels and the default quality of each type live here. */

export const TYPE_LABEL: Record<PartType, string> = { NEW: 'New', USED: 'Used', FLOAT: 'Float', OTHER: 'Other' }

export const QUALITY_LABEL: Record<PartQuality, string> = {
  NEW: 'New',
  SAME_AS_NEW: 'Same as new',
  GOOD: 'Good',
  OTHERS: 'Others',
  EMERGENCY_ONLY: 'Emergency use only',
}

/** Filled in when the type is picked. Used has none: the person has to say what condition the part is in. */
export const DEFAULT_QUALITY: Record<PartType, PartQuality | ''> = {
  NEW: 'NEW', USED: '', FLOAT: 'EMERGENCY_ONLY', OTHER: 'OTHERS',
}

type Line = { partType: PartType; quality: PartQuality }

export const isPlain = (l: Line) => l.partType === 'NEW' && l.quality === 'NEW'

/** "New", "Used (Good)", "Float (Emergency use only)". */
export const lineLabel = (l: Line) => (isPlain(l) ? TYPE_LABEL[l.partType] : `${TYPE_LABEL[l.partType]} (${QUALITY_LABEL[l.quality]})`)

export const lineKey = (l: Line) => `${l.partType}/${l.quality}`

/** Lines a branch can bill to a job card: it holds some, and it is not float. */
export const sellable = (cells: StockCell[], branchId: number) =>
  cells.filter((c) => c.branchId === branchId && c.quantity > 0 && c.partType !== 'FLOAT')

export const floatLines = (cells: StockCell[], branchId: number) =>
  cells.filter((c) => c.branchId === branchId && c.quantity > 0 && c.partType === 'FLOAT')

/** A small chip for a line that is not plain New stock. */
export function LineBadge({ line }: { line: Line }) {
  if (isPlain(line)) return null
  return <Badge tone={line.partType === 'FLOAT' ? 'amber' : line.partType === 'USED' ? 'blue' : 'gray'}>{lineLabel(line)}</Badge>
}

/** Type and quality pickers. Changing the type refills the quality with that type's own default. */
export function TypeQualityFields(props: {
  type: PartType
  quality: PartQuality | ''
  onChange: (type: PartType, quality: PartQuality | '') => void
  typeLabel?: string
  qualityLabel?: string
}) {
  return (
    <>
      <Field label={props.typeLabel ?? 'Type'}>
        <select value={props.type} onChange={(e) => { const t = e.target.value as PartType; props.onChange(t, DEFAULT_QUALITY[t]) }} style={inputStyle}>
          {(Object.keys(TYPE_LABEL) as PartType[]).map((t) => <option key={t} value={t}>{TYPE_LABEL[t]}</option>)}
        </select>
      </Field>
      <Field label={props.qualityLabel ?? 'Quality'}>
        <select value={props.quality} required onChange={(e) => props.onChange(props.type, e.target.value as PartQuality | '')} style={inputStyle}>
          {props.quality === '' && <option value="">Choose…</option>}
          {(Object.keys(QUALITY_LABEL) as PartQuality[]).map((q) => <option key={q} value={q}>{QUALITY_LABEL[q]}</option>)}
        </select>
      </Field>
    </>
  )
}
