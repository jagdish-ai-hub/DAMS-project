import type { Role } from '../auth/AuthContext'

/**
 * Help Center (Stage 11) — role-scoped, step-by-step articles authored as Markdown and
 * bundled with the frontend. No backend, no `help_article` table. Each article file lives
 * at `help/<role>/<slug>.md`; this manifest fixes their order and display titles, and maps
 * the signed-in role to its article set.
 */

export type HelpRole = 'cashier' | 'accountant' | 'finance-manager' | 'owner' | 'super-admin' | 'spare-parts'

export type HelpEntry = { slug: string; title: string }

export const HELP_MANIFEST: Record<HelpRole, HelpEntry[]> = {
  cashier: [
    { slug: 'your-role-in-dams', title: 'Your role in DAMS' },
    { slug: 'where-is-my-entry', title: 'Where is my entry — and what’s next?' },
    { slug: 'finding-a-customer', title: 'Finding a customer' },
    { slug: 'creating-a-receipt', title: 'Creating a receipt' },
    { slug: 'filling-from-an-invoice', title: 'Filling a receipt from an invoice PDF' },
    { slug: 'adding-a-payment', title: 'Adding a payment' },
    { slug: 'recording-an-expense', title: 'Recording an expense' },
    { slug: 'cash-in-and-out', title: 'Cash in and out' },
    { slug: 'closing-the-day', title: 'Closing the day' },
    { slug: 'fixing-a-queried-entry', title: 'Fixing a queried entry' },
  ],
  accountant: [
    { slug: 'your-role-in-dams', title: 'Your role in DAMS' },
    { slug: 'where-is-it', title: 'Where is it — and what’s next?' },
    { slug: 'reviewing-the-queue', title: 'Reviewing the queue' },
    { slug: 'reviewing-cash', title: 'Reviewing cash movements' },
    { slug: 'setting-the-branch-opening', title: 'Setting a branch’s opening cash' },
    { slug: 'overriding-an-amount', title: 'Overriding an amount' },
    { slug: 'correcting-a-date', title: 'Correcting a date' },
    { slug: 'closing-an-expense', title: 'Closing an expense' },
  ],
  'finance-manager': [
    { slug: 'your-role-in-dams', title: 'Your role in DAMS' },
    { slug: 'where-is-it', title: 'Where is it — and what’s next?' },
    { slug: 'approving-entries', title: 'Approving entries' },
    { slug: 'correcting-a-date', title: 'Correcting a date' },
    { slug: 'closing-a-claim', title: 'Closing a claim' },
    { slug: 'extracting-an-invoice', title: 'Extract invoice (test tool)' },
    { slug: 'override-audit', title: 'Override audit' },
  ],
  owner: [
    { slug: 'your-role-in-dams', title: 'Your role in DAMS' },
    { slug: 'where-is-it', title: 'Where is it — and who is holding it?' },
    { slug: 'reading-the-dashboard', title: 'Reading the dashboard' },
    { slug: 'comparing-branches', title: 'Comparing branches' },
    { slug: 'team-and-branches', title: 'Team & branches' },
    { slug: 'reopening-a-closed-day', title: 'Reopening a closed day' },
    { slug: 'masters', title: 'Masters' },
    { slug: 'spare-parts', title: 'Spare Parts' },
  ],
  'super-admin': [
    { slug: 'your-role-in-dams', title: 'Your role in DAMS' },
    { slug: 'onboarding-an-organization', title: 'Onboarding an organization' },
    { slug: 'spare-parts-switch', title: 'Turning Spare Parts on' },
  ],
  // Inventory Manager and Store Keeper share one set: the screens are the same, the buttons differ by what the Owner allows.
  'spare-parts': [
    { slug: 'your-role-in-spare-parts', title: 'Your role in Spare Parts' },
    { slug: 'finding-and-billing-a-part', title: 'Finding and using a spare' },
    { slug: 'float-types-and-bins', title: 'Float parts, types and bins' },
    { slug: 'asking-another-branch', title: 'Asking another branch for a part' },
    { slug: 'uploading-your-stock-sheet', title: 'Uploading your stock sheet' },
  ],
}

export const ROLE_TO_HELP: Record<Role, HelpRole> = {
  CASHIER: 'cashier',
  ACCOUNTANT: 'accountant',
  FINANCE_MANAGER: 'finance-manager',
  OWNER: 'owner',
  SUPER_ADMIN: 'super-admin',
  INVENTORY_MANAGER: 'spare-parts',
  STORE_KEEPER: 'spare-parts',
}

// Every article body, bundled as a raw string at build time.
const BODIES = import.meta.glob('./*/*.md', { query: '?raw', import: 'default', eager: true }) as Record<string, string>

export function articleBody(role: HelpRole, slug: string): string {
  return BODIES[`./${role}/${slug}.md`] ?? ''
}

/** First `# Heading` line of a body, for search snippets / fallback titles. */
export function firstHeading(body: string): string {
  const m = body.match(/^#\s+(.+)$/m)
  return m ? m[1].trim() : ''
}
