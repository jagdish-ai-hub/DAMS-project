import { useEffect, useState, type FormEvent } from 'react'
import { adminApi, type AutofillStats, type Organization, type OrgCreationResult } from '../api/admin'
import {
  card, cardTitle, th, td, primaryBtn, ghostBtn, dangerBtn,
  ErrorBanner, Modal, Badge, Field, TextInput, SkeletonRows, fmtDate,
} from '../shell/ui'

type Flag = 'spare' | 'autofill'
const FLAG_NAME: Record<Flag, string> = { spare: 'Spare Parts', autofill: 'Invoice auto-fill' }
const FLAG_EXPLAINS: Record<Flag, { on: string; off: string }> = {
  spare: {
    on: 'The Owner and anyone given the Inventory Manager or Store Keeper role will see a Spare Parts menu. Nobody else sees any change.',
    off: 'The Spare Parts menu disappears for everyone in this organization and its screens stop working. Nothing is deleted: all stock and history are kept, and it all comes back if you turn it on again.',
  },
  autofill: {
    on: 'Cashiers in this organization will see “Fill from invoice PDF” on New Receipt. It is a trial: they check what was read before anything is filled.',
    off: 'The button disappears from New Receipt. Receipts already saved are not affected.',
  },
}

/**
 * Super Admin panel (Stage 10): list every organization, onboard a new one, toggle
 * active, and permanently delete. No new backend — the Stage 1 admin endpoints already
 * cover it. On create the invite link is shown for the Super Admin to copy and send by
 * hand (v1 has no email provider — plan.md rev 3).
 */
export default function OrganizationsPage() {
  const [orgs, setOrgs] = useState<Organization[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')

  const [orgName, setOrgName] = useState('')
  const [ownerName, setOwnerName] = useState('')
  const [ownerEmail, setOwnerEmail] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [created, setCreated] = useState<OrgCreationResult | null>(null)
  const [copied, setCopied] = useState(false)

  const [busyId, setBusyId] = useState<number | null>(null)
  const [confirmDelete, setConfirmDelete] = useState<Organization | null>(null)
  // rev 94: a feature switch needs a deliberate confirm, because turning it on in a live organization is visible to its people.
  const [confirmSwitch, setConfirmSwitch] = useState<{ org: Organization; flag: Flag } | null>(null)
  // rev 107: how the receipt auto-fill trial is going, for the organizations that have it on.
  const [stats, setStats] = useState<Record<number, AutofillStats>>({})

  async function loadOrgs() {
    setLoading(true)
    try {
      const { data } = await adminApi.listOrganizations()
      setOrgs(data)
      setError('')
      data.filter((o) => o.receiptAutofillEnabled).forEach((o) => {
        adminApi.autofillStats(o.id).then((r) => setStats((prev) => ({ ...prev, [o.id]: r.data }))).catch(() => {})
      })
    } catch {
      setError('Could not load organizations.')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    loadOrgs()
  }, [])

  async function handleCreate(e: FormEvent) {
    e.preventDefault()
    setError('')
    setCreated(null)
    setCopied(false)
    setSubmitting(true)
    try {
      const { data } = await adminApi.createOrganization({ orgName, ownerName, ownerEmail })
      setCreated(data)
      setOrgName('')
      setOwnerName('')
      setOwnerEmail('')
      loadOrgs()
    } catch (err: unknown) {
      setError(
        (err as { response?: { data?: { message?: string } } })?.response?.data?.message
        ?? 'Could not create the organization.',
      )
    } finally {
      setSubmitting(false)
    }
  }

  async function doSwitch({ org, flag }: { org: Organization; flag: Flag }) {
    setBusyId(org.id)
    try {
      if (flag === 'spare') await adminApi.setSparePartsEnabled(org.id, !org.sparePartsEnabled)
      else await adminApi.setReceiptAutofillEnabled(org.id, !org.receiptAutofillEnabled)
      setConfirmSwitch(null)
      await loadOrgs()
    } catch {
      setError(`Could not change ${FLAG_NAME[flag]} for "${org.name}".`)
      setConfirmSwitch(null)
    } finally {
      setBusyId(null)
    }
  }

  async function toggleActive(org: Organization) {
    setBusyId(org.id)
    try {
      await adminApi.toggleActive(org.id, !org.active)
      await loadOrgs()
    } catch {
      setError(`Could not update "${org.name}".`)
    } finally {
      setBusyId(null)
    }
  }

  async function doDelete(org: Organization) {
    setBusyId(org.id)
    try {
      await adminApi.deleteOrganization(org.id)
      setConfirmDelete(null)
      await loadOrgs()
    } catch {
      setError(`Could not delete "${org.name}".`)
    } finally {
      setBusyId(null)
    }
  }

  function copyLink() {
    if (!created) return
    navigator.clipboard?.writeText(created.inviteLink)
    setCopied(true)
    window.setTimeout(() => setCopied(false), 2000)
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
      <h1 style={{ fontSize: '1.15rem', fontWeight: 700, color: 'var(--navy)' }}>Organizations</h1>

      <ErrorBanner message={error} />

      <section style={card}>
        <h2 style={cardTitle}>Onboard a new organization</h2>
        <form onSubmit={handleCreate} style={{ display: 'grid', gap: 12, maxWidth: 'min(460px, 100%)' }}>
          <Field label="Organization name">
            <TextInput value={orgName} onChange={setOrgName} required />
          </Field>
          <Field label="First owner — name">
            <TextInput value={ownerName} onChange={setOwnerName} required />
          </Field>
          <Field label="First owner — email">
            <TextInput value={ownerEmail} onChange={setOwnerEmail} type="email" required />
          </Field>
          <button type="submit" disabled={submitting} style={{ ...primaryBtn(submitting), minHeight: 38 }}>
            {submitting ? 'Creating…' : 'Create organization & invite owner'}
          </button>
        </form>

        {created && (
          <div style={{
            marginTop: 14, background: 'var(--green-bg)', border: '1px solid #BFE3CD',
            borderRadius: 8, padding: '12px 14px', fontSize: '0.82rem',
          }}>
            <div style={{ fontWeight: 700, color: 'var(--green)', marginBottom: 6 }}>
              “{created.orgName}” created (org #{created.orgId}).
            </div>
            <div style={{ color: 'var(--ink)', marginBottom: 6 }}>
              Send this invite link to the owner — they set their own password:
            </div>
            <code style={{
              display: 'block', background: '#fff', border: '1px solid var(--line)',
              borderRadius: 6, padding: '8px 10px', wordBreak: 'break-all', fontSize: '0.78rem',
            }}>
              {created.inviteLink}
            </code>
            <button type="button" onClick={copyLink} style={{ ...ghostBtn, minHeight: 36, marginTop: 8 }}>
              {copied ? 'Copied ✓' : 'Copy link'}
            </button>
          </div>
        )}
      </section>

      <section style={card}>
        <h2 style={cardTitle}>All organizations</h2>
        {loading ? (
          <SkeletonRows rows={5} height={44} />
        ) : orgs.length === 0 ? (
          <p style={{ color: 'var(--muted)', fontSize: '0.85rem' }}>No organizations yet.</p>
        ) : (
          <div style={{ overflowX: 'auto', WebkitOverflowScrolling: 'touch' }}>
            <table style={{ width: '100%', borderCollapse: 'collapse', minWidth: 640, fontSize: '0.84rem' }}>
              <thead>
                <tr>
                  <th style={th}>#</th>
                  <th style={th}>Name</th>
                  <th style={th}>Created</th>
                  <th style={th}>Cashier access</th>
                  <th style={th}>Spare Parts</th>
                  <th style={th}>Invoice auto-fill (trial)</th>
                  <th style={th}>Status</th>
                  <th style={th}></th>
                </tr>
              </thead>
              <tbody>
                {orgs.map((org) => (
                  <tr key={org.id}>
                    <td style={td}>{org.id}</td>
                    <td style={{ ...td, fontWeight: 600 }}>{org.name}</td>
                    <td style={td}>{fmtDate(org.createdAt)}</td>
                    <td style={td}>{org.multiBranchCashierAccess ? 'All branches' : 'Home branch'}</td>
                    <td style={td}>
                      <Switch label={`Spare Parts for ${org.name}`} on={org.sparePartsEnabled} disabled={busyId === org.id}
                        onClick={() => setConfirmSwitch({ org, flag: 'spare' })} />
                    </td>
                    <td style={td}>
                      <Switch label={`Invoice auto-fill for ${org.name}`} on={org.receiptAutofillEnabled} disabled={busyId === org.id}
                        onClick={() => setConfirmSwitch({ org, flag: 'autofill' })} />
                      {org.receiptAutofillEnabled && stats[org.id] && (
                        <div style={{ fontSize: '0.7rem', color: 'var(--muted)', whiteSpace: 'nowrap' }}>
                          {stats[org.id].read} PDFs · {stats[org.id].confirmedUnchanged} right · {stats[org.id].confirmedChanged} corrected · {stats[org.id].skipped} skipped · {stats[org.id].failed} failed
                        </div>
                      )}
                    </td>
                    <td style={td}>
                      <Badge tone={org.active ? 'green' : 'gray'}>{org.active ? 'Active' : 'Inactive'}</Badge>
                    </td>
                    <td style={{ ...td, textAlign: 'right', whiteSpace: 'nowrap' }}>
                      <button
                        type="button"
                        onClick={() => toggleActive(org)}
                        disabled={busyId === org.id}
                        style={{ ...ghostBtn, minHeight: 36, padding: '4px 12px' }}
                      >
                        {org.active ? 'Deactivate' : 'Activate'}
                      </button>
                      <button
                        type="button"
                        onClick={() => setConfirmDelete(org)}
                        disabled={busyId === org.id}
                        style={{ ...ghostBtn, color: 'var(--red)', borderColor: '#EBC2C2', marginLeft: 8, minHeight: 36, padding: '4px 12px' }}
                      >
                        Delete
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      {confirmSwitch && (() => {
        const { org, flag } = confirmSwitch
        const on = flag === 'spare' ? org.sparePartsEnabled : org.receiptAutofillEnabled
        return (
          <Modal
            title={`Turn ${FLAG_NAME[flag]} ${on ? 'off' : 'on'}?`}
            subtitle={org.name}
            onClose={() => setConfirmSwitch(null)}
            footer={(
              <>
                <button type="button" style={{ ...ghostBtn, minHeight: 38 }} onClick={() => setConfirmSwitch(null)}>Cancel</button>
                <button type="button" style={{ ...primaryBtn(busyId === org.id), minHeight: 38 }} disabled={busyId === org.id}
                  onClick={() => doSwitch(confirmSwitch)}>
                  {on ? 'Turn off' : 'Turn on'}
                </button>
              </>
            )}
          >
            <p style={{ fontSize: '0.86rem', color: 'var(--ink)', lineHeight: 1.55, margin: 0 }}>{FLAG_EXPLAINS[flag][on ? 'off' : 'on']}</p>
          </Modal>
        )
      })()}

      {confirmDelete && (
        <DeleteOrgModal
          org={confirmDelete}
          busy={busyId === confirmDelete.id}
          onCancel={() => setConfirmDelete(null)}
          onConfirm={() => doDelete(confirmDelete)}
        />
      )}
    </div>
  )
}

function Switch(props: { label: string; on: boolean; disabled: boolean; onClick: () => void }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={props.on}
      aria-label={props.label}
      onClick={props.onClick}
      disabled={props.disabled}
      style={{
        display: 'inline-flex', alignItems: 'center', gap: 8, border: 'none', background: 'none', cursor: 'pointer',
        minHeight: 36, padding: 0, fontSize: '0.8rem', fontWeight: 700, color: props.on ? 'var(--green)' : 'var(--muted)',
      }}
    >
      <span aria-hidden="true" style={{
        width: 34, height: 20, borderRadius: 999, position: 'relative', flexShrink: 0,
        background: props.on ? 'var(--green)' : '#C5CBD6', transition: 'background var(--dur) var(--ease)',
      }}>
        <span style={{
          position: 'absolute', top: 2, left: props.on ? 16 : 2, width: 16, height: 16, borderRadius: '50%',
          background: '#fff', boxShadow: '0 1px 2px rgba(16,24,40,.3)', transition: 'left var(--dur) var(--ease)',
        }} />
      </span>
      {props.on ? 'On' : 'Off'}
    </button>
  )
}

function DeleteOrgModal(props: {
  org: Organization
  busy: boolean
  onCancel: () => void
  onConfirm: () => void
}) {
  const [typed, setTyped] = useState('')
  const match = typed.trim() === props.org.name

  return (
    <Modal title="Delete organization" subtitle={props.org.name} onClose={props.onCancel}>
      <p style={{ fontSize: '0.84rem', color: 'var(--ink)', margin: 0 }}>
        This permanently deletes <strong>{props.org.name}</strong> and all of its data —
        branches, users, masters, job cards, documents, audit history. This cannot be undone.
      </p>
      <Field label={`Type the organization name to confirm`}>
        <TextInput value={typed} onChange={setTyped} placeholder={props.org.name} />
      </Field>
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 10, flexWrap: 'wrap' }}>
        <button type="button" onClick={props.onCancel} style={{ ...ghostBtn, minHeight: 36, padding: '6px 14px' }} disabled={props.busy}>Cancel</button>
        <button
          type="button"
          onClick={props.onConfirm}
          disabled={!match || props.busy}
          style={{ ...dangerBtn, minHeight: 36, padding: '6px 14px', opacity: !match || props.busy ? 0.5 : 1 }}
        >
          {props.busy ? 'Deleting…' : 'Delete permanently'}
        </button>
      </div>
    </Modal>
  )
}
