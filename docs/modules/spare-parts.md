# Spare Parts module (`inv_*`)

Local spare parts that are **not** in the OEM (Eicher) stock: parts left over from part
splitting, accidental services and stock differences. Source of the requirement:
`Ooriba_Inventory_Reconciliation_BRD_v1.3` plus the owner's Excel `Spare parts.xlsx`.
Platform rules for modules are in AGENT.md "Modules and module roles".

**Scope of this first drop** (what the client described, smaller than the BRD):
upload their Excel or add a part by hand → everyone searches all branches → bill a part
to a job card → request a part from another branch → the other branch marks Sent (stock
goes down there) → the requester marks Received (stock goes up). An Owner dashboard shows
what is happening across all branches. **Not in this drop:** physical audit and
discrepancy approval, wrong-part-ID investigation, high-value purchase approval (the
client mentioned it; it is not in the BRD — decide before building), vendor ordering.

## Switch, roles, access

| Thing | Rule |
|---|---|
| Switch | `organization.spare_parts_enabled`, default false. Super Admin sets it in Organizations. Off = every `/spare-parts/**` call returns 403 "not enabled". |
| Roles | `INVENTORY_MANAGER`, `STORE_KEEPER` (primary roles, branches via `user_branch_access`) — or an Owner-granted extra role. |
| See | Owner, Inventory Manager, Store Keeper: stock of **all** branches. Nobody else. |
| Act | Only at the caller's own branch(es). While switched, only the one branch picked. The Owner not switched = view only. |
| Permissions | Owner-editable grid per role (`inv_role_permission`); defaults below. Server-enforced. |

Permission grid (defaults — a missing row means the default):

| Permission | Store Keeper | Inventory Manager |
|---|---|---|
| `BILL_PART` bill a part to a job card | yes | yes |
| `RAISE_REQUEST` raise a branch request | yes | yes |
| `SEND_RECEIVE` mark Sent / Received / Decline | yes | yes |
| `UPLOAD_ADD` upload Excel / add a part | no | yes |
| `CORRECT_QTY` correct a quantity | no | yes |
| `EXPORT` export to Excel | no | yes |
| `CHANGE_PART_ID` change a part's ID (special; rev 100) | no | yes |

Fixed (not in the grid): searching all branches (both roles), assigning the roles
(Owner), the Owner dashboard (Owner).

## Tables

| Table | Holds |
|---|---|
| `inv_part` | Part master per org: `part_code` (upper-case, no spaces, unique per org), description, unit price (org-wide; the last upload that carries a price sets it). |
| `inv_stock` | One row per **line**: branch + part + type + quality (rev 106): bin, `quantity` (running total, never negative). |
| `inv_movement` | **The ledger.** Append-only, signed `qty_change`, `qty_after`, type, reference (job card / request), user, acting role. Never updated or deleted. |
| `inv_import` | One row per confirmed upload: file name, mode (ADD / SET), row counts, user. |
| `inv_transfer` | A branch request: requesting branch, supplying branch, part, quantities, status, who/when for each step. |
| `inv_role_permission` | The Owner-edited permission grid, per org + role. |
| `inv_part_code_history` | (rev 100) Append-only: every earlier ID of a part (`old_code`, `new_code`, reason, who, when). Search and uploads match these too. |
| `inv_transfer_cost` | (rev 100) Transport cost lines of a request: date, amount, carrier, note; voided (never deleted) with a reason. |
| `inv_transfer_event` | (rev 100) Append-only history of a request: CREATED, EDITED (what changed), COST_ADDED, COST_VOIDED, USED, plus the status steps. |
| `inv_float_issue` | (rev 106) Float parts lent to the showroom: quantity, quality, issued to, used for, expected return, returned, written off. |
| `inv_bin_change` | (rev 106) Append-only: every change of a line's bin number (old, new, who, when). |

Movement types: `UPLOAD_ADD`, `UPLOAD_SET`, `MANUAL_ADD`, `CORRECTION`, `BILLED`,
`TRANSFER_OUT`, `TRANSFER_IN`, `FLOAT_ISSUE`, `FLOAT_RETURN`, `RECLASSIFY`.

## Rules (and why)

- **Stock changes only through the ledger.** `inv_stock.quantity` and the sum of
  `inv_movement.qty_change` for that branch+part must always agree — a test proves it.
- **Whole numbers only.** Quantities are integers; a fractional quantity in a file is an
  error row (the owner's sheet is all whole numbers).
- **Upload asks every time:** *Add to stock* adds the file's quantity; *Set stock to the
  file* sets the quantity of the parts **in the file** and writes one ledger row with the
  difference. Parts not in the file are never touched. Nothing is posted until the user
  confirms the preview. Which quantity is read: `CLOSING QTY` if the sheet has it,
  otherwise `OPENING QTY`. `BILLED QTY` / `JOB CARD` columns are kept in the ledger note
  only (the closing quantity already reflects them).
- **Branch codes come from DAMS's own branch list** for that org. A code in a file that
  is not a branch of the org is an error row, never guessed.
- **Billing a part:** quantity ≤ branch stock; the job card number is **typed text**
  (Eicher's 10-digit number; stored as text so Excel's `4.01E9` never creeps in). If the
  typed number equals the `dbm_id` of an existing DAMS job card **that is a claim**, the
  bill is refused (BRD LSP-08: local spares only on non-claim cases). No match = allowed.
- **Branch request:** `REQUESTED → SENT → RECEIVED`, or `DECLINED` (supplier, with a
  reason) / `CANCELLED` (requester, only while REQUESTED). A request never changes stock.
  **Sent** takes the quantity out of the supplying branch (it may send fewer than asked,
  never more than it holds); the part is then **in transit**. **Received** adds it to
  the requesting branch (creating the stock row if the branch had none).
- **Role grid is checked on the server** for every action, from the database each time.
- A branch with no stock row for a part simply has quantity 0 there.

## Requests: tracking ID, edit, transport cost, use (rev 100)

- **Tracking ID:** `SP-<id>`, shown on every request, in the ledger reference and in search.
- **Edit:** while **REQUESTED** the requesting branch (RAISE_REQUEST at its branch) may change the quantity (the
  supplier must hold it), the supplying branch, the job card number and the note — never the part (cancel and raise
  a new one). The supplying branch may change the note. After **SENT**, either branch may change only the note.
  RECEIVED / DECLINED / CANCELLED are read-only. Each edit writes an `EDITED` event with old → new.
- **Transport cost:** either branch (acting at it) adds cost lines while the request is REQUESTED, SENT or RECEIVED;
  a wrong line is **voided with a reason**, not deleted. The request shows the total of un-voided lines. It is
  information only: no expense document, no cash-drawer effect (Option B — also raising a DAMS expense — is deferred
  until the module is finalised).
- **Use from the request:** once RECEIVED, the requesting branch with BILL_PART may press **Use on job card** on the
  same request: job card number (prefilled from the request), quantity ≤ received − already used and ≤ what the branch
  holds. Same checks as a normal bill (claim job card refused). It posts a `BILLED` row with `transfer_id` set;
  *used so far* is the sum of those rows. A request can be used in several steps until all received units are used.

## Part IDs that change (rev 100)

A part can be re-numbered by the manufacturer. **Change part ID** (permission `CHANGE_PART_ID`, reason required,
not branch-bound since the part master is org-wide) sets the part's current `part_code` to the new code and writes
one `inv_part_code_history` row. Rules: the new code must not be the current code or any code (current or earlier)
of a *different* part; reusing an earlier code of the *same* part is allowed. Stock rows, the ledger and open
requests follow the part automatically (they reference the part id, not the code). Search (stock, ledger, requests),
Excel upload and manual add resolve **any** earlier code to the current part, and the part shows
"Now EIC3 · earlier EIC2". The Owner enables the permission per role in Masters > Spare Parts (default: Inventory
Manager yes, Store Keeper no).

## Type, quality, float and bins (rev 106)

- **Line:** stock is branch + part + **type** + **quality**, each with its own quantity and bin.
  Types: `NEW`, `USED`, `FLOAT`, `OTHER`. Qualities: `NEW`, `SAME_AS_NEW`, `GOOD`, `OTHERS`, `EMERGENCY_ONLY`.
  Defaults: New → New, Float → Emergency use only, Other → Others; **Used has none and must be chosen**.
  Any quality may be picked for any type. Stock that existed before rev 106 is New / New.
- **Float is lent, never sold.** It cannot be billed to a job card (by a bill, or by using a received request).
  It can be transferred between branches like any other line.
- **Issue / return** (`FLOAT_ISSUE`): issuing records who took it (typed name; the showroom has no login), what for,
  and an optional expected return date; the units leave the Float line (`FL-<id>` is the ledger reference).
  Returns may be partial and go back to the same line, optionally into another bin. Past the expected date an open
  float shows as overdue.
- **Not returned:** a lost or damaged float is closed with a reason (`CORRECT_QTY`, so by default the Inventory
  Manager). No stock moves then: it already left at issue.
- **Change bin** (`CHANGE_BIN`): any line at your branch; blank clears it; old and new are kept.
- **Change type / quality** (`CORRECT_QTY`, reason required): moves some units from one line to another as two
  `RECLASSIFY` ledger rows. This is the deliberate way to turn float stock into sellable stock or the reverse.
- **Branch requests** name the line wanted; Sent takes from it and Received adds to the same type and quality.
- **Upload:** optional `TYPE` and `QUALITY` columns. A blank type means New, so an old sheet only ever touches New
  lines (also in *Set stock to the file*). A Used row without a quality, or an unknown word, is an error row.
  Export writes both columns.

Permission defaults added: `FLOAT_ISSUE` and `CHANGE_BIN` are on for both Store Keeper and Inventory Manager.

## API (all under `/api/v1/spare-parts`, 403 when the module is off)

`GET /access` (any signed-in user — says whether the module is on and what the caller may
do; the shell uses it to show the menu) · `GET /stock?q=&branchId=` ·
`GET /branches` · `POST /imports/preview` (multipart: file) · `POST /imports` (confirm:
mode + rows) · `POST /parts` (add one part + opening quantity) ·
`POST /stock/correct` · `POST /bills` · `GET /movements?...` · `GET /transfers` ·
`POST /transfers` · `POST /transfers/{id}/send|receive|decline|cancel` ·
`GET /dashboard` (Owner, Inventory Manager) · `GET|PUT /permissions` (Owner) ·
`GET /export/stock` (EXPORT permission). **Rev 100:** `GET /transfers/{id}` (row + cost lines + history + uses) ·
`PATCH /transfers/{id}` (edit) · `POST /transfers/{id}/costs` · `POST /transfers/{id}/costs/{costId}/void` ·
`POST /transfers/{id}/use` · `POST /parts/{id}/change-code` · `GET /parts/{id}/history`. Super Admin: `PATCH /admin/organizations/{id}`
now also accepts `sparePartsEnabled`. **Rev 106:** `GET /stock?type=` · `POST /stock/bin` · `POST /stock/reclassify` ·
`GET /parts/{id}/bin-history` · `GET /float-issues?open=` · `POST /float-issues` · `POST /float-issues/{id}/return` ·
`POST /float-issues/{id}/close-not-returned`. Add-part, correct, bill, request and upload bodies take
`partType` / `quality` (blank type = New).

## Still open (ask the client)

1. Full parts list — the sample file has 23 parts in 3 branches; the BRD says 5 branches.
2. High-value purchase approval: buying from a local vendor (existing DAMS expense
   approval already covers over-limit) or ordering from Eicher (out of BRD scope)?
3. Does Sent need a proof reference, and should stock stay "in transit" visible to the
   requester? (Built: yes, shown as in transit.)
