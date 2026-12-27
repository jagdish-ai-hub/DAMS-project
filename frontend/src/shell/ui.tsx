import { type CSSProperties, type ReactNode, useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { useExitGhost } from './motion'

/** Small shared building blocks in the same inline-style idiom as the rest of the app. */

/** ₹ with Indian digit grouping, rounded to whole rupees — matches the mockups. */
export function inr(n: number | null | undefined): string {
  const v = Math.round(n || 0)
  // The sign goes in front of the rupee mark: "−₹1,500", not "₹-1,500" (a month's Collections can dip
  // below zero when a claim closes lower than the payments already counted).
  return (v < 0 ? '−' : '') + '₹' + Math.abs(v).toLocaleString('en-IN')
}

/*
 * Dates in DAMS are always branch-local (India). Every date is shown the same way
 * to every viewer regardless of their machine's timezone or locale:
 *   - calendar dates ('yyyy-mm-dd' from the API) are formatted from their parts,
 *     never through `new Date(str)` — which parses as UTC midnight and would slip
 *     to the previous day for a viewer in the Americas.
 *   - instants (ISO-8601 UTC from the API) are converted to Asia/Kolkata and
 *     labelled IST, so an overseas employee reads the same wall-clock time the
 *     branch did.
 * Storage and the wire format stay ISO; only display goes through here.
 */

const MONTHS = [
  'January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December',
]

const IST = 'Asia/Kolkata'

/** '2026-08-07' → '7 August 2026'. Returns '—' for null/empty, echoes anything unparseable. */
export function fmtDate(iso: string | null | undefined): string {
  if (!iso) return '—'
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso)
  if (!m) return iso
  return `${Number(m[3])} ${MONTHS[Number(m[2]) - 1]} ${m[1]}`
}

/** '2026-08-07' → '7 Aug 2026'. */
export function fmtDateShort(iso: string | null | undefined): string {
  if (!iso) return '—'
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(iso)
  if (!m) return iso
  return `${Number(m[3])} ${MONTHS[Number(m[2]) - 1].slice(0, 3)} ${m[1]}`
}

/** ISO-8601 UTC instant → '7 August 2026, 3:12 pm IST' (India time, for every viewer). */
export function fmtDateTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = new Intl.DateTimeFormat('en-GB', {
    timeZone: IST, day: 'numeric', month: 'long', year: 'numeric',
    hour: 'numeric', minute: '2-digit', hour12: true,
  }).formatToParts(d).reduce<Record<string, string>>((a, x) => { a[x.type] = x.value; return a }, {})
  return `${p.day} ${p.month} ${p.year}, ${p.hour}:${p.minute} ${(p.dayPeriod || '').toLowerCase()} IST`
}

/** Today's calendar date in India as 'yyyy-mm-dd' — for form defaults and date `max=` guards. */
export function istToday(): string {
  const p = new Intl.DateTimeFormat('en-CA', {
    timeZone: IST, year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts(new Date()).reduce<Record<string, string>>((a, x) => { a[x.type] = x.value; return a }, {})
  return `${p.year}-${p.month}-${p.day}`
}

/** An instant's calendar date in India as 'yyyy-mm-dd'. */
export function istDateOf(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const p = new Intl.DateTimeFormat('en-CA', {
    timeZone: IST, year: 'numeric', month: '2-digit', day: '2-digit',
  }).formatToParts(d).reduce<Record<string, string>>((a, x) => { a[x.type] = x.value; return a }, {})
  return `${p.year}-${p.month}-${p.day}`
}

/**
 * rev 104 — "entered 17 Nov 2026" for a payment line saved on a different day than its payment date,
 * else ''. Shows a mistyped payment date at a glance.
 */
export function enteredNote(paymentDate: string, enteredAt: string | null | undefined): string {
  if (!enteredAt) return ''
  const day = istDateOf(enteredAt)
  return day && day !== paymentDate.slice(0, 10) ? `entered ${fmtDateShort(day)}` : ''
}

/** Up to two uppercase initials from a name, for avatar chips. */
export function initials(name: string): string {
  return name
    .split(' ')
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0])
    .join('')
    .toUpperCase()
}

export const card: CSSProperties = {
  background: 'var(--surface)',
  border: '1px solid var(--line)',
  borderRadius: 'var(--radius)',
  boxShadow: 'var(--shadow)',
  padding: '20px 22px',
}

export const cardTitle: CSSProperties = {
  fontSize: '0.92rem',
  fontWeight: 700,
  color: 'var(--ink)',
  marginBottom: 14,
}

export const th: CSSProperties = { padding: '7px 10px', fontWeight: 600, textAlign: 'left', color: 'var(--muted)' }
export const td: CSSProperties = { padding: '10px', borderTop: '1px solid var(--line)', verticalAlign: 'middle' }

export function primaryBtn(disabled = false): CSSProperties {
  return {
    // Same navy, lit very slightly from above; disabled stays flat navy2 as before.
    background: disabled ? 'var(--navy2)' : 'linear-gradient(180deg, var(--navy2) -60%, var(--navy) 100%)',
    color: '#fff',
    border: 'none',
    borderRadius: 8,
    padding: '9px 14px',
    fontWeight: 700,
    fontSize: '0.85rem',
    letterSpacing: '0.01em',
    cursor: disabled ? 'not-allowed' : 'pointer',
    boxShadow: disabled ? 'none' : 'inset 0 1px 0 rgba(255,255,255,.14), 0 1px 2px rgba(16,24,40,.14), 0 3px 8px -2px rgba(31,56,100,.35)',
  }
}

export const ghostBtn: CSSProperties = {
  background: 'transparent',
  border: '1px solid var(--line)',
  borderRadius: 7,
  padding: '5px 11px',
  fontSize: '0.78rem',
  fontWeight: 600,
  color: 'var(--navy)',
  cursor: 'pointer',
  boxShadow: 'var(--shadow-xs)',
}

export const dangerBtn: CSSProperties = {
  ...ghostBtn,
  color: 'var(--red)',
  borderColor: '#EBC2C2',
}

export const inputStyle: CSSProperties = {
  border: '1.5px solid var(--line)',
  borderRadius: 8,
  padding: '9px 11px',
  fontSize: '0.86rem',
  outline: 'none',
  width: '100%',
}

export function Field(props: {
  label: string
  children: ReactNode
  hint?: string
}) {
  return (
    <label style={{ display: 'flex', flexDirection: 'column', gap: 5 }}>
      <span style={{ fontSize: '0.76rem', fontWeight: 600, color: 'var(--muted)' }}>{props.label}</span>
      {props.children}
      {props.hint && <span style={{ fontSize: '0.72rem', color: 'var(--faint)' }}>{props.hint}</span>}
    </label>
  )
}

export function TextInput(props: {
  value: string
  onChange: (v: string) => void
  type?: string
  placeholder?: string
  required?: boolean
  maxLength?: number
  disabled?: boolean
  autoFocus?: boolean
}) {
  return (
    <input
      type={props.type ?? 'text'}
      value={props.value}
      placeholder={props.placeholder}
      required={props.required}
      maxLength={props.maxLength}
      disabled={props.disabled}
      autoFocus={props.autoFocus}
      onChange={(e) => props.onChange(e.target.value)}
      style={{ ...inputStyle, background: props.disabled ? 'var(--bg)' : '#fff' }}
    />
  )
}

export function ErrorBanner({ message }: { message: string }) {
  const ref = useRef<HTMLDivElement>(null)
  // Scroll the banner into view without yanking the page behind a modal.
  // `nearest` keeps the closest scroll container stable; `center` scrolled every
  // ancestor, including the page behind the modal.
  useEffect(() => {
    if (message) {
      ref.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
    }
  }, [message])
  if (!message) return null
  return (
    <div ref={ref} role="alert" className="dams-anim-error" style={{
      background: 'var(--red-bg)', border: '1px solid #EBC2C2', borderLeft: '3px solid var(--red)', color: 'var(--red)',
      borderRadius: 8, padding: '10px 12px', fontSize: '0.82rem',
    }}>
      {message}
    </div>
  )
}

export function Modal(props: { title: string; subtitle?: string; onClose: () => void; children: ReactNode; footer?: ReactNode; maxWidth?: number; zIndex?: number }) {
  const { onClose } = props
  // Closing plays an exit however the modal is dismissed — see useExitGhost.
  const ghostRef = useExitGhost<HTMLDivElement>()
  // Header gains a hairline shadow once the body scrolls beneath it.
  const [scrolled, setScrolled] = useState(false)
  useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        e.stopPropagation()
        onClose()
      }
    }
    document.addEventListener('keydown', onKey)
    // Lock background scroll while any modal is open — prevents the page behind
    // from scrolling and double scrollbars. Single modal at a time; nested modals
    // stack but the lock is idempotent.
    const prevOverflow = document.body.style.overflow
    const prevPaddingRight = document.body.style.paddingRight
    const scrollbarW = window.innerWidth - document.documentElement.clientWidth
    document.body.style.overflow = 'hidden'
    if (scrollbarW > 0) document.body.style.paddingRight = `${scrollbarW}px`
    return () => {
      document.removeEventListener('keydown', onKey)
      document.body.style.overflow = prevOverflow
      document.body.style.paddingRight = prevPaddingRight
    }
  }, [onClose])

  // Portalled to document.body so a Modal opened from inside another popup
  // (history drawer → View documents, etc.) escapes the parent card's entrance
  // transform — a transformed ancestor would otherwise trap `position:fixed`
  // descendants and clip their shadow/window. Same look, just correct stacking.
  // `onClick` (not `onMouseDown`) so scrollbar drags / text-selection drags don't
  // dismiss the modal. Backdrop click closes; card click stops propagation.
  return createPortal(
    <div
      ref={ghostRef}
      className="dams-anim-backdrop dams-backdrop dams-modal-backdrop"
      role="dialog"
      aria-modal="true"
      aria-label={props.title}
      onClick={props.onClose}
      style={{
        position: 'fixed', inset: 0, background: 'rgba(16,24,40,.45)',
        display: 'flex', justifyContent: 'center',
        padding: 'clamp(12px, 3vh, 32px) clamp(10px, 3vw, 16px)', zIndex: props.zIndex ?? 50, overflowY: 'auto',
      }}
    >
      <div
        className="dams-anim-modal dams-modal-card"
        onClick={(e) => e.stopPropagation()}
        style={{
          background: 'var(--surface)', borderRadius: 'var(--radius-lg)', boxShadow: 'var(--shadow-pop)',
          width: '100%', maxWidth: props.maxWidth ?? 460, margin: 'auto 0',
          maxHeight: 'min(calc(100dvh - 32px), 720px)', display: 'flex', flexDirection: 'column',
        }}
      >
        <div className="dams-modal-head" data-scrolled={scrolled || undefined} style={{
          display: 'flex', alignItems: 'flex-start', justifyContent: 'space-between',
          padding: '16px 20px', borderBottom: '1px solid var(--line)', flexShrink: 0,
        }}>
          <div>
            <h3 style={{ fontSize: '1.05rem', fontWeight: 700, color: 'var(--navy)', margin: 0 }}>{props.title}</h3>
            {props.subtitle && (
              <div style={{ fontSize: '0.8rem', color: 'var(--muted)', marginTop: 2 }}>{props.subtitle}</div>
            )}
          </div>
          <button
            type="button"
            onClick={props.onClose}
            aria-label="Close"
            style={{
              background: 'none', border: 'none', fontSize: '1.2rem', color: 'var(--muted)',
              cursor: 'pointer', minWidth: 44, minHeight: 44, display: 'flex', alignItems: 'center',
              justifyContent: 'center', borderRadius: 8, margin: '-8px -10px -8px 0',
            }}
          >
            ✕
          </button>
        </div>
        <div
          onScroll={(e) => setScrolled(e.currentTarget.scrollTop > 2)}
          style={{ padding: '18px 20px', display: 'flex', flexDirection: 'column', gap: 14, overflowY: 'auto', flex: 1, minHeight: 0 }}
        >
          {props.children}
        </div>
        {props.footer && (
          <div style={{
            padding: '12px 20px', borderTop: '1px solid var(--line)', flexShrink: 0,
            display: 'flex', justifyContent: 'flex-end', gap: 9, background: 'var(--surface)',
            borderBottomLeftRadius: 'var(--radius-lg)', borderBottomRightRadius: 'var(--radius-lg)',
          }}>
            {props.footer}
          </div>
        )}
      </div>
    </div>,
    document.body,
  )
}

/** Shimmer placeholder block — use while a panel's data is loading. */
export function Skeleton({ width = '100%', height = 14, radius = 6, style }: {
  width?: number | string
  height?: number | string
  radius?: number
  style?: CSSProperties
}) {
  return (
    <span
      className="dams-skeleton"
      style={{ display: 'block', width, height, borderRadius: radius, ...style }}
    />
  )
}

/** A stack of skeleton bars — the default stand-in for a loading list or table. */
export function SkeletonRows({ rows = 4, height = 40, gap = 10 }: { rows?: number; height?: number; gap?: number }) {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap }}>
      {Array.from({ length: rows }).map((_, i) => <Skeleton key={i} height={height} style={{ animationDelay: `${i * 90}ms` }} />)}
    </div>
  )
}

/** Spinning ring that inherits the current text colour — sized in `em`. Drop inside a busy button. */
export function Spinner({ style }: { style?: CSSProperties }) {
  return <span className="dams-spinner" style={style} aria-hidden="true" />
}

/** What a workflow status is called on screen (rev 109): a submitted entry says who it is waiting for. */
export function statusText(status: string): string {
  return status === 'SUBMITTED' ? 'Waiting for accountant' : status
}

export function Badge({ children, tone = 'gray' }: { children: ReactNode; tone?: 'green' | 'amber' | 'gray' | 'red' | 'blue' | 'purple' }) {
  const map = {
    green: { c: 'var(--green)', b: 'var(--green-bg)' },
    amber: { c: 'var(--amber)', b: 'var(--amber-bg)' },
    gray: { c: 'var(--gray)', b: 'var(--gray-bg)' },
    red: { c: 'var(--red)', b: 'var(--red-bg)' },
    blue: { c: 'var(--blue)', b: 'var(--blue-bg)' },
    purple: { c: 'var(--purple)', b: 'var(--purple-bg)' },
  }[tone]
  return (
    <span style={{
      fontSize: '0.72rem', fontWeight: 700, color: map.c, background: map.b,
      borderRadius: 999, padding: '2px 9px', whiteSpace: 'nowrap',
      // A hairline in the badge's own colour gives the pill a crisp, printed edge.
      boxShadow: `inset 0 0 0 1px color-mix(in srgb, ${map.c} 16%, transparent)`,
      letterSpacing: '0.01em',
    }}>
      {children}
    </span>
  )
}
