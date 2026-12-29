# DAMS — Build Plan

> Source of truth alongside AGENT.md. All decisions here are locked unless
> AGENT.md is updated first.

---

## Revision log

- **rev 110 (2026-12-29)** — **The cashier can correct a submitted entry until it is verified.** Owner report: after
  submit, lines were locked even though nobody had checked them. New `POST /receipts|expenses|cash-documents/{id}/revise`
  (one transaction: header, changed / new / removed lines, mandatory reason) writes a `SUBMITTED` audit row with
  `changedByCashier`, the reason and old → new figures; no migration. Lines already verified or approved, and lines an
  Accountant added, overrode or re-dated, stay locked (`CashierEditLock`). Verify / direct approve take what the
  reviewer saw (`seenSubmittedAt`, `seenAmount`) and answer 409 if the cashier changed it since.

- **rev 109 (2026-12-27)** — **"Waiting for accountant" and "Fully paid" are two labels.** My Entries showed a green
  `SETTLED` in place of the review status, so a receipt still waiting for the accountant looked approved (owner report).
  Submitted entries now read *Waiting for accountant* on every screen that shows a status, and a fully paid receipt gets
  a second *Fully paid* label. Display only: stored statuses, API values and Excel downloads are unchanged.

- **rev 108 (2026-12-26)** — **Spare Parts Excel upload never reached the server.** `previewImport` posted `FormData` without
  overriding the axios client's default `Content-Type: application/json`, so axios serialised the form to JSON
  (`{"file":{},...}`) and dropped the file. Fixed with the same `multipart/form-data` header every other upload sends;
  `api/spareParts.upload.test.ts` asserts what reaches the adapter. Frontend only; no API or schema change.

- **rev 107 (2026-12-26)** — **Receipt auto-fill from an invoice PDF (trial, behind a feature flag).** Owner request: upload
  and auto-fill the receipt, with a popup to confirm and edit first, the existing customer fetched or a new one offered.
  *Flag:* `organization.receipt_autofill_enabled`, off by default, Super Admin switch; `V56` turns it on for the demo
  organization (the oldest) only. *Server:* `com.dams.receiptautofill` — `GET /receipt-autofill/status`, `POST /read`
  (reuses the Extract-invoice reader; nothing leaves the server), `POST /match` (vehicle, else mobile / name; job card by
  number; invoice already on a receipt), `POST /read/{id}/outcome`; trial log `receipt_autofill_read` (no customer details).
  *Screens:* "Fill from invoice PDF" + "Check what was read" popup on New Receipt, filled boxes marked, PDF attached on
  save; Super Admin switch with read / right / corrected / skipped / failed counts. Also fixed: the reader missed a total
  the PDF prints with one decimal (`1,944,895.3`). Expense auto-fill left out: those attachments are mostly photos.

- **rev 106 (2026-12-26)** — **Spare Parts: stock type, quality, float issue/return, change bin.** Owner request: "add a
  field to store type as New, Used, Float, Other … float can be issued but can't be sold … used by the show room, returned
  after usage … also update bin number option … quality needs to be stored". A stock line is now branch + part + type +
  quality, so New and Used units of one part sit side by side with their own bins; existing stock becomes New / New.
  *Database:* `V55` (inv_* only): `part_type`, `quality` on `inv_stock` (the unique key widens to include them),
  `inv_movement`, `inv_transfer`; new `inv_float_issue`, `inv_bin_change`; movement types `FLOAT_ISSUE`, `FLOAT_RETURN`,
  `RECLASSIFY`. *Server:* `SparePartsFloatService`, `SparePartsLineService`; bill refuses float; new permissions
  `FLOAT_ISSUE`, `CHANGE_BIN` (both on for both roles). *Screens:* type filter and lines on Stock, "Issue float",
  "Bin / type", a Float tab, type/quality on add, upload, correct, bill and request. *Decisions taken:* one part number
  can hold several types; "update bin number option" = change the bin of existing stock; a float that does not come back
  is closed with a reason by the Inventory Manager. Spec: `docs/modules/spare-parts.md`.

- **rev 105 (2026-12-20)** — **Spare Parts upload shows the real reason.** Trigger: on the live site "Check the file" on a one-row
  stock sheet returned "An unexpected error occurred — check logs for requestId …". The same file previews correctly on a local run
  (new part and existing part, Add and Set modes), the database log is clean, and no handled refusal applies, so the cause is a
  server-side exception that could not be read from the screen. `SparePartsImportService.preview` and `confirm` now catch any
  unplanned exception, log it in full with the request id, and return a 400 that names the step ("while checking / posting it"), the
  exception and its message, and the request id. Planned refusals (`DamsException`), database-constraint and access-denied errors
  pass through unchanged; a failed confirm still rolls the whole upload back. Tests: two cases in `SparePartsImportFlowTest`.
  This change finds the cause; it does not by itself fix it.
- **rev 104 (2026-12-15)** — **Customer Payment timeline shows the payment date.** Trigger: a cash line typed 16 Dec (should be
  16 Nov) appeared under "17 Nov" in the customer's Payment timeline but under 16 Dec in cash flow, because the timeline printed
  the day the line was *saved* (`created_at`) while the drawer, day close and exports use the line's own `transaction_date`.
  Rule now stated: money screens use the payment date; workflow screens (review queue grouping, pending work, My Entries) use the
  submitted/entered date. `CustomerHistoryResponse.TimelineEntry` now carries `date` (the payment date, `LocalDate`) and
  `enteredAt` (instant saved); both timeline screens (customer card in global search, cashier home) show the payment date with a
  small "entered 17 Nov 2026" when the entry day differs (India time). No migration. Tests: `CustomerHistoryBranchScopeTest`
  (timeline date), `enteredNote.test.ts`. Checked locally: API returns both fields; the screen shows "10 Jul 2026 · entered 17 Jul 2026".
- **rev 103 (2026-12-14)** — **Correct date on a reviewed entry.** Trigger: a Jeypore receipt's ₹1,650 cash line was typed
  16 Dec instead of 16 Nov, so it was missing from the 16 Nov cash flow (day close variance +₹1,650) and would double-count on
  16 Dec. The screens cap the date at today but the server never refused a future date, and once reviewed the cashier's lines are
  locked. Owner-approved plan (item 1 only; a blanket server-side future-date check on create/save was declared **not required**).
  Migration **V54** (add-only): widens the `audit_event` event-type CHECK with `DATE_CORRECTED`. New endpoints (Accountant or
  Finance Manager): `POST /receipts/{id}/lines/{lineNo}/correct-date`, `POST /expenses/{id}/lines/{lineNo}/correct-date`,
  `POST /cash-documents/{id}/correct-date`, body `{newDate, reason}`. `DateCorrectionService` enforces: reason required; new date ≠
  old and not in the future; document not DRAFT / QUERIED / REJECTED; branch scope + maker-checker (`requireCanReview`, Owner not
  allowed); for cash-affecting entries (cash-mode lines, every cash movement) neither the old nor the new date may be on/before the
  branch's latest closed cash day (`CashDateLock.lockedThrough`). Audit keeps line no/id, old date, new date and reason; History
  reads "Corrected a date: A → B" with the reason as the note; Recent activity lists it. Frontend: **Correct date** beside each line
  date (receipt/expense, shared `RecordCard`) and beside the date of a cash movement (`CashRecordCard`) on the Accountant and
  Finance Manager review panes; the editor stays open with the typed reason when the server refuses. Tests: `DateCorrectionServiceTest`
  (13), security tests (Accountant/FM 200; Owner/Cashier 403; blank reason/missing date 400), `correctDate.test.tsx`. Verified on a
  local run: non-cash line into a closed day 200, cash line/movement into a closed day 409, future 400, queried receipt 409, Owner and
  Cashier 403, audit rows written, button shown on the Accountant's Approved receipt.
- **rev 102 (2026-12-13)** — **Extract invoice: Edit and Save.** Owner request: "give save button after extraction and an edit
  button before saving". Decisions (owner-confirmed): Save **keeps a record** only (no job card / receipt / expense is touched);
  Edit covers **everything on the screen**; failed checks and duplicate document numbers **warn, never block**. Migration **V53**
  (add-only): `extracted_invoice` (document type/label, file name, doc no., job card, vehicle, grand total, checks passed/total,
  `edited`, `read_json`, `saved_json`, saved by/at). New endpoints (Finance Manager only): `POST /invoice-extract/recheck`,
  `POST /invoice-extract/saved` (returns `saved:false` + the earlier records until `confirmDuplicate`), `GET /invoice-extract/saved`,
  `GET /invoice-extract/saved/{id}`. `InvoiceExtractor.recheck` runs the same checks on an edited document; the server never
  trusts the browser's checks. Saved records are append-only; org purge deletes them first. Screen: Edit / Done editing / Discard
  edits / Save (with "Save anyway" and "Save another copy" confirmations) and a Saved invoices list that opens a record read-only.
  Button renamed "Extract invoice (beta)". Tests: `ExtractedInvoiceServiceTest`, security tests, page tests.
- **rev 101 (2026-12-11)** — **Extract invoice: new formats and the errors the first formats showed.** Owner uploaded seven real
  PDFs that "show many errors". (1) **AMC Claim-Invoice** (`AMC_CLAIM`) is read with the warranty-claim reader — it was being
  mistaken for an empty tax invoice. The claim reader now also reads the **Lube** table (heading-less continuation pages for
  Parts, Labour and Lube; amounts printed in brackets are negative; numbers wrapped inside narrow cells are rejoined).
  (2) **Counter-sale spares invoice** (`SPARES_COUNTER`): one parts table, "Spare Parts Total / Part Taxable Amount / GST @ r % /
  Sub Total / Gross Total / Round Off / Total Invoice Amount", HSN summary; checked line by line and against every printed total.
  (3) **Fixes:** a labour line with "Ded. in Amt" (e.g. Deputation charge) is checked as man-hr x rate + deduction; man-hours are
  printed to 2 decimals so the product is allowed half a hundredth of an hour; the labour code column no longer swallows the first
  word of the description; a tax-invoice **labour table with a KFC column** reads 7 amounts per row; an amount the PDF itself cut
  short (`660,152.5`) is completed from rate x qty - discount only when what is printed is the start of it, and the check list
  says so. The 22-page invoice now reconciles 892/892. Fixtures (sanitised) and tests: `InvoiceExtractorNewFormatsTest`.
- **rev 100 (2026-12-10)** — **Spare Parts: request tracking, edit, transport cost, use-from-request, changeable part IDs.**
  Owner request. (1) A request's `SP-<id>` is its tracking ID and carries **transport cost lines** (cost only; raising a DAMS
  expense is deferred — "Option B later, after the module is finalised"). (2) **Edit a request:** requesting branch changes
  quantity / supplying branch / job card / note while REQUESTED, never the part; after Sent only the note; all edits kept in a
  request history. (3) **Change part ID** as a special permissioned action with a reason, keeping every earlier ID so search,
  uploads and manual add find the part by any ID (real case: EIC2 in 2024, EIC3 in 2026, old cars still arrive with the old
  part). (4) **Use on job card from the received request** instead of a separate bill (BILLED ledger row linked to the request).
  *Migration:* V52 (add-only) — `inv_part_code_history`, `inv_transfer_cost`, `inv_transfer_event`; no existing row changes.
  *Docs:* AGENT.md, `docs/modules/spare-parts.md`, help pages for the Spare Parts roles.

- **rev 99 (2026-11-20)** — **Database connections give up after 3 s and retry, instead of hanging 10–15 s.** Intermittent
  `Connect timed out` / `UnknownHostException` / "Connection is not available" errors (Nov 10–11) and failing GitHub SSH pulls
  (Nov 20) trace to packet loss on the VPS→Neon and VPS→GitHub routes in third-party carrier networks (provider's own first hops
  clean; `dams-netmon` shows ~20% of Neon TCP connects failing since Nov 19, none Nov 15–18). Not a Neon, DAMS or VPS fault.
  *Change:* `hikari.data-source-properties.connectTimeout: 3` in `application.yml` (pgjdbc default 10 s). Hikari's 15 s
  `connection-timeout` now fits ~4 attempts. No schema change, no compute cost (a dropped connect never reaches Neon; the setting
  covers the TCP connect only, not login, so Neon wake-ups are unaffected).

- **rev 98 (2026-11-18)** — **Extract invoice — a test tool on the Finance Manager's dashboard.** Owner request: upload an Eicher
  dealer PDF, show the extracted Spares / Lube / Labour table, export CSV; where to integrate it into DAMS is decided later.
  Prototype first (Python on `pdftotext -bbox`, 4 real documents: two customer tax invoices — CGST+SGST and IGST layouts —, a
  ₹0 warranty invoice and a Warranty Claim-Invoice): rows are rebuilt from word positions (descriptions, part numbers and even
  amounts wrap over lines), and **every document is checked against the totals it prints** — line arithmetic, section totals,
  invoice total, HSN summary. Result: 132 / 132 checks pass, row counts match a by-eye reading. The self-checks found four real
  parsing gaps while building (a table row on a page with no repeated header, a lube table headed "Part Description", the
  claim labour header, and a CGST+SGST rate that is per component). Ported to Java in the backend
  (`com.dams.invoiceextract`: `PdfTextReader` runs `pdftotext` on a temp file and deletes it; `InvoiceExtractor`;
  `POST /api/v1/invoice-extract`, **Finance Manager only**, PDF only, ≤ 5 MB, ≤ 30 pages) — **no new Java library and nothing
  stored**; the backend image gets `poppler-utils` (`apk add`). Screen: **Extract invoice (test)** button on Approvals & Claims →
  `/app/invoice-extract` (details, Spares / Lube / Labour, free-under-warranty items, printed totals, HSN summary, checks with
  failures first, Download CSV). Tests use sanitised fixtures (names, phones, PAN, GSTIN, addresses, vehicle / chassis replaced;
  amounts real). Not decided yet: where the read feeds DAMS (e.g. pre-fill a receipt, save lines on the job card).
- **rev 97 (2026-11-12)** — **The Accountant can set a branch's opening cash on a screen.** Bug report: Jeypore's (org 4) day
  close fails with "not set — ask your Accountant to set the branch opening". Cause: the rule (AGENT.md, since the first
  cash stage) says the Accountant sets each branch's one-time opening, but `POST /cash/opening` had **no screen anywhere**
  (nothing in `frontend/src` called `cashApi.setOpening`), so a new organisation's branches could never close a day; the
  demo branches only worked because their openings were seeded / set by hand (plan rev 17). Jeypore and Berhampur of org 4
  have no opening row and no closes. Fix: Accountant menu **Branch opening** (`accountant/BranchOpeningPage`) listing the
  Accountant's branches — *Set* (amount + date, read-only) or *Not set* with date + amount form ("0 if empty"), once per
  branch, before its first close; new `GET /cash/openings` (Accountant / Owner / FM; scoped to visible branches);
  `setOpening` now refuses a future date; cashier messages say "menu: Branch opening"; Help article
  `setting-the-branch-opening`. No migration. The live Jeypore opening is entered by that branch's Accountant (the amount
  is theirs to know), not guessed.
- **rev 96 (2026-11-12)** — **Short demo stock for Spare Parts.** Owner: "add some for each branch, not a long list". V51
  (demo organization only, idempotent, skipped if the org already has any part) adds six parts across the three branches
  (17 stock rows), each written as a stock row plus one `MANUAL_ADD` ledger row so Stock, History and Overview agree.
  Berhampur holds no clutch plate on purpose, so a branch request can be tried.
- **rev 95 (2026-11-12)** — **Spare Parts demo logins, module on for the demo org.** Owner request. V50 (idempotent) switches
  `organization.spare_parts_enabled` on for the organization that owns `owner@jjmotors.demo` and adds
  `inventory@jjmotors.demo` (INVENTORY_MANAGER; Jeypore, Berhampur, Rayagada) and `storekeeper@jjmotors.demo` (STORE_KEEPER;
  Rayagada), passwords `inventory123` / `storekeeper123`, same convenience as the V5 logins. README and AGENT.md list them.
  Other organizations stay off — Super Admin still switches them individually.
- **rev 94 (2026-11-12)** — **Spare Parts module (local spare stock per branch), requested by the owner; BUILT, NOT YET
  DEPLOYED.** First module under the new "modules" rules (AGENT.md "Modules and module roles"; spec in
  `docs/modules/spare-parts.md`). *Why now:* the dealership wants to use godown stock across branches (Excel `Spare parts.xlsx`,
  BRD v1.3). *What:* upload their Excel (asked every time: Add to stock / Set stock to the file) or add a part by hand; search every
  branch; bill a part to a **non-claim** job card (typed Eicher number; refused if DAMS already has it as a claim job card);
  branch requests REQUESTED -> SENT (supplier's stock goes down, "on the road") -> RECEIVED (requester's goes up); Owner dashboard.
  **Two new roles** `INVENTORY_MANAGER`, `STORE_KEEPER` (branches like an Accountant; also Owner-grantable extra roles), their
  powers an **Owner-editable grid** in Masters -> Spare Parts (server-enforced). **Switch:** `organization.spare_parts_enabled`,
  OFF by default, set per organization by Super Admin (Organizations page, with a confirm). *How:* migration **V49** (renumbered from V49 when merged with revs 91–93, which already own V49–V48), add-only
  (`inv_part`, `inv_stock`, `inv_movement` = append-only ledger, `inv_import`, `inv_transfer`, `inv_role_permission`, the switch column,
  two widened CHECK lists); package `com.dams.spareparts`; `StockLedgerService` is the only code that changes a quantity;
  `.xlsx` read with the JDK only (no POI: Metaspace, rev 90). *Existing code touched (small):* `Role` (+2, `usesBranchAccessRows()`),
  `BranchScope` (new roles see no finance data), `UserService`/`AuthService` (new roles like Accountant; role switch offers them
  only while the module is on), `OrganizationPurgeService` (+ module data, history blocks deletion), `AdminOrgController/Service`
  (switch), `DocumentHistoryService`/`EventType` (+1 event), frontend shell/Team/Masters/Organizations. *Tests:* backend 512 pass
  (+63 new; 11 skipped = Docker-only), frontend 129 pass; the Docker-only `MigrationV49Test` (real Postgres: entity/migration match,
  `ON CONFLICT`, constraints) has NOT been run locally and must pass in CI / on a machine with Docker before deploy. *Not done:* Neon
  practice run of V49, deploy, switching on for the demo organization, `scripts/generate-db-diagram.py` (DATABASE.md), and the open
  client questions listed in the spec. Handover: `docs/modules/spare-parts-handover.md`.
- **rev 93 (2026-11-11)** — **QR payments are tagged to a bank.** Owner request: "Enable bank selection even for QR pay —
  the transaction needs to be tagged to which bank payment was done." The bank requirement was already a per-mode tick
  (`requires_bank`, enforced in `ReceiveDocumentService` / `ExpenseDocumentService`, and the bank dropdown on both forms
  and the Add Payment dialog follows it); QR / UPI just shipped with it off. V48 turns it on for settlement modes
  **QR / UPI** and **Adv-QR** and the expense mode **QR / UPI** in every org; new orgs get the same defaults from
  `MasterProvisioningService` (and copy the template org). Existing lines without a bank are untouched; the bank is
  only demanded when such a line is edited or its document resubmitted. No new endpoint, field or screen — Masters'
  tick lets the Owner switch it off per org.
- **rev 92 (2026-11-10)** — **A closed expense reopens when the cashier adds a line; My Entries can show everything.**
  (1) `ExpenseDocumentService.addLine` refused CLOSED expenses since rev 74 auto-closed them, so "Add Expense" on a
  settled expense failed. It now works on VERIFIED / APPROVED / **CLOSED** — existing lines stay locked, the expense drops
  back to SUBMITTED with a `reopenedFrom` audit event — and is refused only for REJECTED, awaiting FM pre-approval, or a
  claim closed by Close Claim. The form had a second bug: saving an existing expense always patched the header first,
  which the server rejects once reviewed, so a new row on a reviewed expense never saved; the patch is now skipped
  unless the expense is a draft or queried. (2) `GET /my-entries` takes `limit` (default 50, max 1000), `from`, `to`;
  the page gets a date range, a *Load more* button and a count (the list used to stop at the newest 50).
- **rev 91 (2026-11-10)** — **Cash and bank receipts never go to the Finance Manager, decided by the owner.** Bug report
  (new organisation): cash receipts "still going to finance". Cause: the Accountant's direct approval was bulk-only
  and all-cash-only, so **Verify** (the normal click) always sent them to Finance — 8 all-cash and ~25 UPI / bank
  receipts were waiting there. Now a receipt with no claim, a status other than Credit, and every line in a settlement
  mode ticked **"No Finance step needed"** (`settlement_mode.skips_finance`, V47; Cash, QR / UPI, Bank ticked by
  default, copied from the template org to new organisations) goes **VERIFIED → APPROVED in the same step** when the
  Accountant verifies it (single and bulk); direct approve of a SUBMITTED receipt uses the same eligibility. The org
  switch `accountant_direct_approve_cash` still gates it. Masters gets the tick box; the Accountant's bucket is renamed
  *Cash & bank*.
- **rev 90 (2026-11-07)** — **Backend froze every ~1.5 days: the JVM's Metaspace (loaded-class storage) hit its 128 MB cap.**
  Diagnosed read-only on the VPS from a thread dump taken during a freeze: Metaspace used 126.7 of 128 MiB (class space 16.7 MiB,
  ~24k classes) while the heap was only 65 of 448 MiB — so it was never a heap or RAM problem. The first
  `OutOfMemoryError: Metaspace` came ~39 h after the container started (Nov 6 06:05), then 84 failed requests; the JVM's
  `VM Thread` sat at ~100% of a core running GC that could not free class metadata, other threads were idle, and the 10 s
  liveness check kept answering (slowly), so Docker saw `healthy` and never restarted it. Restarts only reset the clock. The
  128 m cap had been in `compose.prod.yml` since v1; the stack (Hibernate + ByteBuddy, AWS SDK S3 with three HTTP clients,
  springdoc, Security, AspectJ) leaves little headroom under it. **Changes (compose only, no application code):**
  `MaxMetaspaceSize` 128m → **256m**; container `mem_limit` 640m → **1g** (the old limit was at 98%, so raising only Metaspace
  would have swapped a JVM freeze for a Docker OOM-kill; the VPS had ~1.9 GB available); **`-XX:+ExitOnOutOfMemoryError`** so a
  future OOM restarts the container in ~30 s instead of hanging; **`-Xlog:gc+metaspace=info:stdout`** so Metaspace over time is in
  `docker logs`. **Not yet proven:** whether Metaspace levels off below 256 m or keeps growing (a leak). After deploy, check
  `docker logs dams-backend-1 | grep Metaspace` after a day or two: flat = the cap was the whole problem; a steady climb = find
  what is generating classes (next candidates: drop springdoc/Swagger from prod, remove the unused netty/url-connection AWS
  HTTP clients).
- **rev 89 (2026-11-03)** — **OORIBA logo on the login page, requested by the owner.** The brand panel's free space
  under the chips shows the OORIBA logo straight on the blue panel — no white card — with white lettering. The SVGs are
  **traced from the owner's own artwork** (colour-separated, vectorised), not redrawn: `frontend/src/assets/ooriba-logo.svg`
  keeps the original colours (orange #DD771F, blue #0F4A9C, green #147F38, black text); `ooriba-logo-on-dark.svg` (used on
  the login) has white text and lighter blue / green tints (#3B86E6 / #27A04F) because the original blue nearly vanishes on
  the navy panel. "Powered by OORIBA" sits under the logo. The "Test phase · seeded demo dealership" line is removed. Hidden on phones with the rest of the panel,
  as before. Frontend only.
- **rev 88 (2026-11-03)** — **The demo org's lists and Owner switches become the standard for every organization,
  decided by the owner (one-time copy, not a sync).** V46 adds `organization.master_template` (at most one, partial unique
  index), marks the oldest organization (the V5 demo dealership, now OORIBA MOTORS DEMO) and, for every other organization
  that has recorded nothing (no job cards, receipts, expenses, cash movements or vendors), replaces its master lists with
  copies of the template's active items (flags, limits, sort order, receipt-status roles; retired statuses left out) and
  copies `accountant_direct_approve_cash` / `multi_branch_cashier_access`. `MasterProvisioningService.provisionDefaults` now
  copies from the template for a new organization; the old built-in catalogue is kept only for a database with no
  template. Not copied: UPI IDs, vendors, users, transactions, name. Verified on a Neon branch of production: after V46 all
  nine lists match the demo in ORGD and OORIBA MOTORS, both switches copied, the demo's own rows untouched.
- **rev 87 (2026-11-03)** — **Receipt and expense form changes, and both exports in the accounts team's v2 layouts,
  requested by the owner** (from `DAMS_Accounts_Reciept_Export_Layoutv2.0.xlsx` and `DAMS_Expenses_Export_Lyt.xlsx`).
  *Receipt page:* a Claim Type other than "Not a claim" sets the status to "Awaiting Claim" (looked up by name among the
  statuses the Cashier may pick) and going back restores the earlier status unless the Cashier chose another one since; a
  picked customer's GST No fills the GST# box and switches the receipt to B2B (also when the customer arrives through a
  vehicle or the `customerId` link); the settlement-line Remarks column is wider. *Expense page:* Transfer to Claim reads
  Yes / No (the "the manufacturer will repay it" text is gone), the Remark column is wider, and "Invoice #" is now
  "Invoice/Claim" (also on the review details for an expense). *Exports* (`ExportService`): the receipt file moves to
  v2 codes (TXNDT … INVNO, INVAMT, TXNCTG, TXNAMT, OVDRAMT) with a new CLMAMT after TXNAMT; the expense file follows the
  new expense layout (27 columns, Job Card Ref becomes OORID). CLMAMT = the amount claimed, using the dashboard's own
  definition (claim expense total / claim receipt invoice amount), written once per transaction. Two extra columns,
  chosen by the owner, close both files: CLMFNLAMT (final amount from Close Claim) and CLMOVDRMRK (override reason) —
  these two codes are ours, not from the sheets. The totals row is placed by column position. The cash export and the
  two older receipt exports are unchanged. No migration.
- **rev 86 (2026-11-02)** — **Invoice # on the review details, bug report from the Accountant.** The shared review card
  (`review/reviewShared.tsx`, used by the Accountant, Finance Manager and Owner) showed the invoice *amount* but never the
  invoice *number*, although both receipt and expense responses carry `invoiceNo`. It now shows an "Invoice #" row beside
  Job card / DBM (a dash when empty). Frontend only; test added in `documentsAndGst.test.tsx`.
- **rev 85 (2026-10-31)** — **Accountant receipt export in the accounts team's layout, requested by the owner** (from
  `DAMS_Accounts_Export_Layout.xlsx`). The Pending & closed receipts CSV (`ExportService.receiptListCsv`) now writes the coded
  headers TRNSCDT … LNRMRK in the new order, then TRNSCSTS / WRKFLWSTS / CLMCTG moved to the end and a new CUSTGST column
  (`customer.gst_no`, rev 84). Customer Phone and Job Card Ref are dropped. Row rules are unchanged (one row per line, transaction
  amount once per transaction, closing Total row — now placed by column position, since the old code found columns by header
  name). The expense and cash list exports and the two older receipt exports (date window, by ids) keep their layouts. No
  migration. Left exactly as written in the sheet: TRNSCREF is used for both Document No and Transaction Ref, and the line amount
  code is LMAMT.
- **rev 84 (2026-10-20)** — **GST No on the customer master, requested by the owner.** `customer.gst_no` (V45, VARCHAR(15),
  nullable) — optional, kept by the Owner in Masters → Customers (column, add/edit field, included in the search). Free text up to
  15 characters, stored trimmed and upper-cased, no GSTIN format check (job cards accept any too). Same rule as address: omitted
  leaves it alone (a cashier's name / phone edit never erases it), `""` clears it. Standalone — it does not pre-fill or change the
  job card's own `gst_no`.
- **rev 83 (2026-10-20)** — **A claim expense may be entered at ₹0, requested by the owner.** Receipts already allowed a
  ₹0 line on a claim (rev 33); expenses blocked it (`@Positive`, and the cashier form dropped ₹0 rows). Now an
  expense line may be ₹0 when the expense is a claim: its job card has a Claim Type (anything but None) **or** its
  status is Transfer to Claim. A plain expense still must be > 0 and negatives are always refused. Backend:
  `ExpenseLineInput.amount` is `@PositiveOrZero`; `ExpenseDocumentService.applyLineInput` enforces the real rule via
  `allowsZeroAmount`; `patch` and the reviewer status change refuse to take an expense off the claim while it holds a
  ₹0 line. `JobCardSearchHit` gains `claim` so the form knows the picked job card is a claim. `NewExpensePage.lineHasAmount()`
  mirrors it. The Accountant's line-override stays > 0. No migration.
- **rev 82 (2026-10-17)** — **Finance Manager branch access and cashier entry improvements, requested by the owner.** Finance Managers can be assigned selected branches. Receive Entry fields were rearranged, with Customer Type below Job ID and a Clear button for new entries. Expense Entry fields were rearranged, with Clear for new entries and saved receiver contact autofill. Customer-linked expenses show the Job Card, Expense ID and Ooriba ID together in a consistent small font.
- **rev 81 (2026-10-17)** — **Finance Manager branch access.** Primary Finance Managers and extra Finance Manager grants are assigned to one or more branches. V44 preserves existing access by expanding existing primary and extra Finance Manager access to all branches in their organization at migration time; Owners can then narrow assignments in Team & Branches. Acting Finance Manager sessions, review queues, dashboards, branch listings, claim closing, Override Audit, and AI branch summaries follow the same scope.
- **rev 80 (2026-10-16)** — **Document-flow help pages with Mermaid diagrams, and a database diagram at the project
  root, requested by the owner.** (1) Every role (cashier, accountant, finance manager, owner) gets a *Where is it — and
  what's next?* Help page: receipt, expense and cash diagrams (expense split into "getting it submitted" and "after it
  is submitted"), the role's own steps highlighted, a "your steps" list, where to find it in the app, and a table of what
  every status means. The Help Center now draws ```` ```mermaid ```` blocks (`help/MermaidDiagram.tsx`; the `mermaid`
  package, pinned `11.17.2`, is loaded on demand and runs in strict mode; the owner approved adding it). `npm audit`
  flags a low-severity advisory fixed only in 12.2.0, released under two weeks ago, so it stays on 11.17.2.
  (2) `DATABASE.md` at the project root holds the whole schema as Mermaid ER diagrams — an overview and seven groups —
  generated from the migrated database by `scripts/generate-db-diagram.py` (34 tables, 89 foreign keys at V43).
- **rev 79 (2026-10-16)** — **Docs sync, no code change.** `plan.md`'s Flyway migration table and API endpoint list
  now include V39–V43 and the rev 74–77 endpoints (request-approval / pre-approve / approve bodies, vendor search and
  category mapping, customer master, vehicle rename / move). The Help Center pages for the cashier's expense form, the
  Finance Manager's approvals and claims, and the Owner's Masters now describe auto-close, the reason and comment,
  the Transfer to Claim dropdown, vendor search and mapping, and the Customers list.
- **rev 78 (2026-10-16)** — **Claim guidance on the approval request, wording only.** A Transfer to Claim expense that
  needs Finance Manager approval has two Finance Manager steps (approve the request, then Close Claim after the
  Accountant verifies). The FM's request card and its approve message now say so — the card used to say the request
  wouldn't come back to them, which is wrong for claims — and the cashier's approved banner says the FM closes the
  claim after verification. No rule or data change.
- **rev 77 (2026-10-15)** — **Customer master list and master-list search, decided by the owner.** (1) The Owner's
  Receivers / vendors list gets a search box (name or phone). (2) New Masters → Customers list: name, mobile,
  vehicles, address, with a search box (name, mobile, vehicle, address); the Owner adds and edits everything,
  including renaming / adding vehicle numbers. `customer.address` (V42) is new and optional — no form asks for it
  yet; a PATCH without `address` leaves it alone, `""` clears it. Endpoints: `GET /customers/master` (Owner, whole
  org), Owner added to `POST` / `PATCH /customers`, `PATCH /vehicles/{id}` (Owner, rename, unique per org).
  (4) Owner can move a vehicle to another customer (`PATCH /vehicles/{id}/customer`, migration V43 adds the
  `VEHICLE_MOVED` audit event): only the vehicle's owner changes — existing job cards / receipts / expenses stay
  with the customer they were recorded for.
- **rev 76 (2026-10-13)** — **Expense approval reason and comment, Transfer to Claim dropdown, vendor mapping and
  search, decided by the owner.** (1) Sending an expense for FM review needs a mandatory reason
  (`expense_document.approval_reason`, `POST /expenses/{id}/request-approval {reason}`); the FM's Approve
  (pre-approve and approve) takes an optional comment (`approval_comment`, optional body `{comment}`), both shown on
  the FM, Accountant and Owner cards and in the audit detail. (2) Transfer to Claim is a Yes / No dropdown on the
  expense form that switches the `triggers_claim` status; the old button is gone. (3) `receiver_category` maps each
  vendor to many expense categories (V41, backfilled from past expenses); `GET /receivers/search?q=&categoryId=`
  lists mapped vendors first; a vendor typed fresh on an expense is mapped to its category; the Owner edits the
  mapping in Masters → Vendors. Migration V41.
- **rev 75 (2026-10-13)** — **Cashier Receive / Expense Entry form layout and receiver contact.** Receive:
  move `DAMS-Receive-ID` to the top-right of the heading; place Transaction Type below Status and Invoice
  Amount below Transaction Type; rename `Job Card / DBM` to `Job ID / PO / SO`. Expense: move
  `DAMS-Expenses-ID` to the top-right of the heading; put Expenses Category and Receiver Contact below
  Receiver Name; order the right column as Status, Vehicle #, Invoice #. Receiver Contact is sent on create
  and edit and updates the existing receiver's phone when a non-empty number is provided. No migration:
  reuse the existing nullable `receiver.phone` column. Verified: frontend production build and all 28
  `ExpenseDocumentServiceTest` tests pass.
- **rev 74 (2026-10-10)** — **Expenses auto-close at their last approval step, decided by the owner.** Verified
  expenses sat at VERIFIED until the Accountant pressed a separate Close expense. Now `ReviewService` closes an
  expense in the same transaction as the step that completes it: Accountant verify (also bulk verify and
  resubmit-to-FM) when no Finance Manager step is needed, Finance Manager approve otherwise. Transfer to Claim stays
  with the FM's Close Claim. Close expense remains for already-verified rows. No migration.
- **rev 73 (2026-10-09)** — **Dashboard items C and D, decided by the owner.** (C) Collections for a closed receipt
  claim uses the Finance Manager's final amount: the difference between it and the approved payment lines is a
  labelled "Claim final amount adjustment" dated on the close day (job card's branch), carried through the KPI,
  trend, branch table, mode split and drill-down; not cash, so the drawer / Cash in hand are untouched. Live
  data: 9 closed claims differ (e.g. JC-95 lines ₹1,000 vs final ₹5,200; JC-24/36/48 ₹16,500 vs ₹15,000).
  (D) Outstanding drops job cards that only have blank DRAFT receipts (3 live: JC-28/40/52, ₹15,600); the two with
  rejected receipts (JC-26, JC-82, ₹93,000) stay. AGENT.md updated first.
- **rev 72 (2026-10-09)** — **Documents and GST on the review screens.** Bug reports (live receipts OOR-OCT26-R-011 /
  R-012): (1) a queried receipt could not take a new attachment; (2) the Accountant could not see an uploaded
  document; (3) nor the Finance Manager; (4) GST details not shown. Causes, checked in the live DB: R-011 was
  `settled` (fully paid) while QUERIED and both `AttachmentService.receiveOwner` and the form's `attachFrozen`
  treated *settled* as frozen; R-012's file was frozen the moment it settled, so the Cashier could not replace
  it once queried; and the shared `RecordCard` (Accountant, FM, Owner) had no documents section or GST line.
  Fix: receipts freeze only at APPROVED / REJECTED (what AGENT.md already said); settling no longer freezes
  files; V40 un-freezes files wrongly frozen on receipts that were never approved; `RecordCard` gets a Documents
  section (view for all; the Accountant can also upload and add notes, not remove) and Customer type + GST #
  rows (number for B2B, blank for B2C). Owner decisions: Accountant may upload; GST blank for B2C.
- **rev 71 (2026-10-09)** — **Owner dashboard brought in line with the current workflows.** Audit against the live
  DB found: Cash in hand = last close + *today's* movement only (OOJ/OOB last closed 30 Aug, so weeks of cash were
  ignored); approved-only KPIs hid ₹9.26 L awaiting approval with no hint; "pending review" sat under Cash in hand;
  the activity feed skipped ~23% of events (payments added, overrides, status changes…). Built: running cash
  position (new `DrawerService.runningPositions` + `GET /dashboard/cash-breakdown`, signed rows summing to the
  card), "awaiting approval" sub-line on Collections / Expenses (`DashboardKpis.collectionsAwaiting/expensesAwaiting`),
  wider activity feed, and the new **Stuck with whom** card (`GET /dashboard/pending-work`, `PendingWorkService`) with a
  details modal. AGENT.md updated first. **Not done, awaiting the owner's rule:** (C) closed claims in Collections
  at the FM final amount instead of the cashier's lines; (D) Outstanding excluding draft-only / no-live-receipt
  job cards. The Cash page's one-day drawer formula is unchanged.
- **rev 70 (2026-10-09)** — **Vehicle owner vs typed customer: ask, never switch silently.** Bug report: after a
  completed entry a different customer name was pasted, yet the new entry saved under the previous name. Cause:
  `PartyResolver` adopted a known vehicle's owner whenever a customer *name* was typed without an id, ignoring the
  typed name (the previous entry's vehicle number was still in the form). AGENT.md "Linking" updated first.
  Frontend: on Save Draft / Submit / Send for Review (Receipt and Expense, new documents), if the typed vehicle
  number belongs to another customer, a dialog with two option boxes — "XYZ is correct" / "Update the name to BCD"
  (rename via the existing `PATCH /customers/{id}`, phone preserved) — and a Proceed button. No check while typing.
  Server: `PartyResolver` now rejects a typed name that differs from the vehicle owner's (409) on both the
  typed-number and picked-vehicle paths; same name (case/space-insensitive) or no name is unchanged. No migration.
- **rev 69 (2026-10-09)** — **Accountant "Credit" bucket = the Credit status.** Bug report: receipt for Manoj
  (₹3,000 cash + ₹4,000 bank, status Received) appeared under Credit. Cause: the bucket was "non-claim and not
  all-cash", so any bank/UPI/mixed receipt landed there. Decision (user): Credit holds only receipts whose
  business status is "Credit"; it clears when the status is changed to Received (Accountant) or the Cashier adds
  settlement lines and flips it. AGENT.md updated first. `ReviewQueueItem.isCredit` added (receipts; false
  elsewhere); frontend `inBucket('credit')` = `!isClaim && isCredit`. `isCashEligible` and every approve rule
  unchanged. Known consequence: a Received receipt that is part/all non-cash is in neither Cash nor Credit and
  shows under All only. Backend `ReviewServiceTest` +1, frontend `accountant/creditBucket.test.tsx` (3), both
  mutation-checked.
- **rev 68 (2026-10-10)** — **Optional Contact and Chassis # on a receipt.** Request: add a contact number and
  a chassis number to the receipt, after the name, and show them on the Accountant and Finance Manager pages
  next to the vehicle number; pre-fill contact from the last saved number. AGENT.md "Linking" updated first.
  **V39** adds nullable `job_card.contact_phone` (32) and `job_card.chassis_no` (40); no backfill, so older
  receipts show "—". Stored on the **job card** (per receipt), deliberately not on the customer or vehicle
  masters: a typed contact can never overwrite a saved customer phone, and the customer/vehicle matching code
  (`PartyResolver`) is untouched. Chassis is normalised uppercase / no spaces (`JobCard.normaliseChassis`).
  Flow: `CreateReceiptRequest` and `JobCardCreate/PatchRequest` carry both (patch: `""` clears, null leaves);
  `JobCardResponse` and `ReceiveDocumentResponse` return them. A receipt that **links an existing job card**
  only fills a blank one, never overwrites (`ReceiveDocumentService.create`), and the form shows an already
  recorded value read-only so a paste is never silently ignored. A brand-new customer typed with a contact
  also gets it as their saved phone; an existing customer's phone is never rewritten.
  **Prefill:** `CustomerResponse.lastContactPhone` = the newest contact saved on any of that customer's job
  cards (`JobCardRepository.findContactPhonesNewestFirst`), falling back to the customer's own phone. The form
  fills Contact on picking a customer (or a vehicle's owner, or "New receipt for this customer"), and
  **clears it again if the customer changes** — until the cashier types their own number, which then sticks.
  A number prefilled for one customer must never ride along to the next (the same class of bug as the
  stale-customer report).
  UI: `NewReceiptPage` — Contact directly under Customer Name, Chassis # directly under Vehicle #;
  `RecordCard` (shared by the Accountant and Finance Manager) shows both beside Vehicle #. Not changed:
  printed receipt, Cashier Home, Expenses. Left alone as asked: the "Credit" bucket label and the
  customer/vehicle conflict handling.
  Verified: `mvn test` 379 green (5 new: inline create carries both, linking fills blanks only, search returns
  the newest saved contact per customer, chassis normaliser); `tsc`/`eslint`/`vitest` clean (40 passing, 10
  new — and mutation-checked: breaking the prefill, or letting a stale number stick, fails them); production
  build contains the fields; in real Chromium against the built app picking a customer filled Contact, the
  chassis upper-cased as typed, and the Accountant card showed both. **Not verified:** the V39 migration on the
  live database — check after deploy that both columns exist.

- **rev 67 (2026-10-08)** — **Accountant "Pending & closed" window: Export to Excel.** Request: a button at
  the window's bottom-right that downloads everything listed plus each transaction's settlement lines.
  Confirmed choices: **CSV (no new library)**; **exactly the rows the filters show** — untouched filters =
  the tile's own default. AGENT.md #5 updated first (an on-screen list export is allowed; still no ledger /
  Tally feed). No migration.
  - **Endpoint:** `POST /api/v1/export/review-list` `{type: receipt|expense|cash, ids}` (OWNER / FM /
    ACCOUNTANT; ids in on-screen order, max 10,000; POST so a long list can't overflow the URL).
    `ExportService.exportReviewListCsv` loads exactly those documents (`findByOrgIdAndIdIn`, new on the
    three document repositories), keeps the caller's order, and drops ids outside the caller's branches or
    in a state the window never lists (draft / queried / rejected). Party, category and amount come from
    `ReviewService.toReceiptItems / toExpenseItems / toCashItems` (now public) so the file matches the row
    on screen by construction.
  - **CSV shape (UTF-8 BOM):** one row per settlement / expense line with the transaction's details
    repeated; a transaction with no lines still gets one row; **Transaction Amount** only on a
    transaction's first row, so the column sums to the window's total; closing **Total** row (count,
    transaction total, line total). Status column uses the window's labels (Pending / Verified / Closed)
    next to the raw workflow status; Submitted On is the IST date. Cash movements have no lines — one row each.
  - **Frontend:** `DrilldownModal` gets a `Modal` footer — hint text left, **Export to Excel** right
    (disabled when the list is empty); `exportApi.downloadReviewList` unwraps the server's JSON error from
    the blob response. Help: `accountant/reviewing-the-queue.md`.
  - **Known, not changed here:** the window's Date column and date filter read the first 10 characters of
    `submittedAt`, which the API sends as UTC — an entry submitted 00:00–05:30 IST shows (and filters as)
    the previous day, while the export's Submitted On is the IST date.
  - Verified: backend `mvn -o test` 374 run / 0 failed (new `ExportServiceReviewListTest` ×3); frontend
    `tsc`, `eslint`, `vitest` (30) clean; built bundle contains the footer button and the
    `/api/v1/export/review-list` call. **Not yet run against the live API or seen rendered in a browser.**

- **rev 66 (2026-10-06)** — **Finance page: "Claims dashboard" collapsed by default; Accountant queue: the
  bulk bar sits right after the open entries.** (1) `ClaimsSummaryCard` is renamed **Claims dashboard**
  (Owner dashboard and Finance page); on the Finance page it is a collapsible header, **closed until
  clicked**, and its numbers are fetched only the first time it is opened (`collapsedByDefault`); the Owner
  dashboard's card is collapsed the same way (it still follows the page's branch / period filters). (2) In the Accountant review queue the bulk bar (Clear / Export /
  Verify (n) — Approve on the cash tab) was rendered after the "Closed entries" list, so it sat at the very
  bottom below every closed row. It now renders directly after the open entries and before "Closed entries"
  (still sticky, so it stays at the bottom of the screen while scrolling the open list). Frontend only; no
  migration. Verified: `tsc`, `eslint`, `vitest` (30) clean; in the built bundle the bar's code sits
  between the open list and the "Closed entries" section, and the new title / collapsed prop are present.
  **Not yet seen rendered in a browser.**

- **rev 65 (2026-10-06)** — **Masters: "This change conflicts with an existing record" on every edit
  fixed; retired (deprecated / inactive) statuses leave the dropdowns for new work.** Two requests,
  confirmed: (1) why the conflict error appeared when changing anything — even just a name; (2) drop
  deprecated statuses from dropdowns but keep them visible on old records. AGENT.md updated first.
  - **Cause of the conflict error (code + schema; not reproduced — Docker is unavailable locally and the
    Neon logs showed nothing):** that exact text is the global handler for a *database constraint*
    failure (`DataIntegrityViolationException` → 409), not the name-clash check ("'X' already exists in
    this list"). Editing a **Receipt status** always re-sends its roles, and
    `ReceiveStatusAccessService.replaceRoles` deleted every grant and re-inserted the same ones. The table
    has `UNIQUE (status_id, role)`; the new rows use IDENTITY ids so Hibernate inserts them at persist time
    while the derived `deleteBy…` only removes at flush — insert before delete → duplicate key → 409.
    The mocked unit test (`replaceRoles_clearsTheOldGrantsBeforeWritingTheNewOnes`) could not see this.
    Fix: `replaceRoles` now diffs — rows still wanted are left alone, removed ones are deleted and
    **flushed** before any insert, only genuinely new roles are inserted. A rename now writes no grant rows.
  - **Dropdown rule:** `selectableBy` (the list behind `/masters/receive-statuses/selectable`) now omits
    deprecated as well as inactive statuses. Server: `JobCardService.requireActiveStatus` — reached only
    when a status is newly set (job-card create, incl. via a receipt, or a patch that changes it) — now also
    refuses a deprecated status; a job card already on one keeps it (an unchanged status is not re-checked).
    Inactive was already refused there. `BusinessStatusSelect` takes `currentName`: when the record's own
    value is not among the options it is added as "<name> (retired)" and nothing else retired is — wired into
    the receipt form (incl. a linked existing job) and the review `RecordCard`. Expense statuses have no
    deprecated flag and already show the current one (rev 58), unchanged.
  - **Masters page:** deprecated rows move under a collapsed "Deprecated (n)" heading at the bottom; the
    edit-modal checkbox text now says what it does.
  - Live data at the time: demo org — **Close** (deprecated, still active, 4 job cards), Warranty (4) and CG
    (0) (deprecated + inactive), AMC/WRNTY (inactive, 5 job cards); org 3 — Hold, AMC, CG, WIP, Warranty,
    Close deprecated and active (0 job cards). After this, Close and org 3's six leave the dropdowns.
  - Verified: `mvn test` 371 green (0 failures, 4 Docker-only skips) — `ReceiveStatusAccessServiceTest`
    (same roles → no delete/insert; changed roles → delete, flush, then insert only the new one; no grants
    yet → insert only; deprecated omitted from the selectable list), `JobCardServiceTest` +3 (deprecated
    refused on create and on a status change; a job card already on one keeps it); frontend `tsc`,
    `eslint`, `vitest` (30) clean; built bundle has the "(retired)" option, the collapsed "Deprecated (n)"
    group and the new modal text, and the old text is gone. **The conflict error was not reproduced** (the
    DB-level cause is from the code and the `UNIQUE (status_id, role)` constraint; Neon logs had nothing),
    and nothing has been tried in a browser — after deploy, rename a Receipt status to confirm it saves.

- **rev 64 (2026-10-06)** — **Receipt screen: "Link Job Card" is now a hidden, plainly worded
  "Link an existing job".** The field sat at the top of the form, led its search hint and every
  result with the Ooriba ID (DAMS-Receive-ID) — which a *new* receipt does not have yet (assigned on
  submit) — and pushed the Job Card / DBM number to a second line, so it read as confusing. Chosen
  (confirmed): keep the capability, hide it, move it. AGENT.md "Linking" updated first.
  - `NewReceiptPage.tsx`: removed the top-of-form row; a small **"＋ Link an existing job (optional)"**
    link now sits in the right column **just above the Documents section**. It opens the picker
    (label "Existing job", hint "Search by customer, vehicle no, Job Card / DBM or invoice") and has
    a Hide link; once a job is picked its customer / vehicle / DBM / invoice / category / status lock
    as before. Not shown when editing a saved receipt.
  - `PartyPickers.tsx` `JobCardSearch` gains `partyFirst` + `placeholder`: results lead with
    Customer · Vehicle · DBM, the Ooriba ID / job-card reference and invoice are the small second line.
    The **Expense** screen keeps the Ooriba-first picker unchanged.
  - Not done: the picker does **not** open by itself when arriving from an expense's job card — there is
    no such entry path today (the receipt page only reads `editDoc` and `customerId`); say if wanted.
  Verified: `tsc`, `eslint`, `vitest` (30, incl. the merged maintenance tests) clean; built bundle has the
  new link, hint and "Existing job", none of the old receipt wording, and the link text precedes the
  Documents panel. **Not yet seen rendered in a browser.**

- **rev 63 (2026-10-06)** — **Cashier home: the Queries / Approvals boxes now sit left and right from
  1024px, not only 1280px.** Reported on a 14" laptop: the two message boxes (rev 57) dropped below the
  search instead of beside it. Cause: the three-column layout was gated on Tailwind `xl:` (≥1280px) with
  fixed minimum widths (200+600+200 + gaps), so any window narrower than 1280 CSS px — a 14" laptop at
  125–150% Windows scaling is ~1000–1100px — got the stacked fallback. Fix in `CashierHomePage.tsx`: the
  grid placement classes move from `xl:` to `lg:` and a `lg:` column set
  `minmax(180px,230px) | minmax(0,1fr) | minmax(180px,230px)` sits inside the page column; the original
  wide-screen layout (screen-edge break-out, `xl:`) is unchanged ≥1280px; below 1024px it still stacks.
  Verified in the built stylesheet (`index-*.css`, parsed with postcss): the `lg:` rules are inside
  `@media (min-width:1024px)`, the `xl:` rules inside `(min-width:1280px)` and defined after them so they
  still win on wide screens. **Not yet seen rendered in a browser.** The Accountant / Finance review
  queues already switch at 1024px and are unchanged.

- **rev 62 (2026-10-06)** — **Claims summary: total claimed / received / rejected / still open.**
  Asked for "total amount claimed and total received" on the Owner dashboard and Finance page.
  Decisions (confirmed): show on **both**; count **expense and receipt claims together** (split by
  kind underneath); the part a closed claim did not recover is **"Claim rejected / not recovered"**;
  follows the **dashboard's period** (Today / month-to-date) and branch filter. AGENT.md updated
  (after the code, as in rev 61).
  - `GET /api/v1/dashboard/claims?branchId&period` (Owner + FM, same gate as the rest of
    `DashboardController`) → `ClaimsSummary{period,total,expenses,receipts}`, each `ClaimTotals{count,
    open, claimed, received, rejected, pending}`; computed by the new read-only `ClaimsSummaryService`.
    No migration (reads rev-61 columns, `claim_close`, `job_card`, settlement lines).
  - Definitions: a claim counts in the period it was **raised** — expense `submitted_at`; receipt claim
    = its first live receive document's `submitted_at`. Claimed = expense total (at close:
    `claim_computed_total`) / receipt-claim job card invoice amount (falls back to payments if none).
    Closed: received = final amount, rejected = max(claimed − final, 0). Open: received = payments so
    far (receipt claims; 0 for expenses), pending = max(claimed − received, 0). Claimed = received +
    rejected + pending. DRAFT / REJECTED are not claims; a CLOSED expense with no recorded final amount
    (closed by the Accountant before rev 61) is excluded.
  - Frontend: shared `ClaimsSummaryCard` — on the Owner dashboard it follows the page's period/branch;
    on the FM page it has its own Today / This month toggle. Help: owner `reading-the-dashboard`.
  - Not changed: the **Expenses KPI** still counts line amounts of APPROVED/CLOSED expenses (the money
    actually spent); the existing "Outstanding" list is untouched.
  - Verified: `mvn test` 366 green (0 failures, 4 Docker-only skips) — new `ClaimsSummaryServiceTest`
    (7: all-zero; expense closed short-paid → rejected, open → pending, legacy closed left out; ₹0
    close fully rejected; receipt claim closed vs open; a claim raised before the period excluded;
    total = both kinds and claimed = received + rejected + pending; unknown branch refused); frontend
    `tsc`, `eslint`, `vitest` (22) clean; production bundle has `/api/v1/dashboard/claims` and the
    card's labels. **Not yet verified against the live DB or in a browser.** No migration of its own,
    but the rev-61 columns (V38) must be applied first — the new JPQL reads them.

- **rev 61 (2026-10-06)** — **Transfer-to-Claim expenses are closed by the Finance Manager, with a
  final amount.** Before: marking an expense "Transfer to Claim" only changed its business status;
  routing was unchanged (Accountant verifies and closes it; the FM sees it only if over limit /
  flagged), no claim record, no amount, no FM step. Asked for: Cashier → Accountant → Finance
  Manager, who closes the claim like a receipt claim — enters a different final amount with a
  reason, or queries it back to the Accountant. Decisions (confirmed): final amount = **amount
  actually recovered**; the FM sees a claim expense **only after the Accountant verifies**; an
  **over-limit claim keeps the rev-53 pre-approval** (Close Claim comes on top). AGENT.md written in
  the same change (after the code this time, reversing CLAUDE.md's order).
  - **V38** `expense_document` += `claim_final_amount`, `claim_computed_total` (total at close),
    `claim_overridden`, `claim_override_reason`, `claim_closed_by/_at`; CHECKs (final ≥ 0; reason
    present when overridden); partial index for the "recently closed" list. No audit CHECK change —
    the close is a `CLOSED` event with `claim:true` + final/computed/overridden/reason in `detail`.
  - `POST /api/v1/expenses/{id}/close-claim {finalAmount, reason}` (**FM only**; reuses
    `CloseClaimRequest`: final ≥ 0, reason ≤ 300). Allowed from VERIFIED or APPROVED, only when the
    expense is in a `triggers_claim` status; reason mandatory when final ≠ total; maker-checker via
    `requireCanReview`; writes the fields, sets `CLOSED`, freezes attachments, audits.
  - `ReviewService.closeExpense` (Accountant) now refuses a claim expense ("the Finance Manager
    closes it"). The FM's expense queue: claim expenses (VERIFIED/APPROVED) go under **openClaims**
    (never "awaiting approval", never hidden by a pre-approval); the rev-60 filter applies to the
    rest; **recentlyClosed** = the 12 latest claim-closed expenses. `ReviewQueueItem.isClaim` is now
    set for expenses. `ExpenseDocumentResponse` gains the claim fields.
  - Override Audit includes expense-claim overrides (kind `claim`, before = total at close, after =
    final). History reads "Claim closed — final ₹X (Overridden · Final)".
  - Frontend: FM page — "Open expense claims" + "Recently closed" sections on the Expenses tab, no
    Approve on a claim expense, **Close claim** button + modal (shared with receipts; now generic),
    "Query" label fixed (it goes to the Accountant, rev 49); Accountant page — Close expense hidden
    on a claim expense with an explanatory note, and the Verify toast no longer says "moved to Finance
    Manager" for an in-limit ordinary expense (rev 60); `RecordCard` shows the "Claim closed · Final"
    block (so it appears for Accountant, FM and Owner).
  - Help: FM `closing-a-claim`, Accountant `closing-an-expense`.
  Known limits, not changed: the Owner dashboard's expense KPIs still sum line amounts, not the
  claim's final amount; moving an expense off "Requires Finance Approval" still removes that
  requirement (flagged to the owner, awaiting a decision).
  Verified: `mvn test` 359 green (0 failures, 4 Docker-only skips) — `ReviewServiceTest` +11 (Accountant
  close refused on a claim; FM Close Claim with a different amount + reason / same amount no reason /
  zero / reason missing / not a claim / not yet verified / maker-checker; claim expenses land under
  openClaims even when in limit or pre-approved), `OverrideAuditServiceTest` +1,
  `ReviewControllerSecurityTest` +2 (close-claim is FM only; negative amount 400); frontend `tsc`,
  `eslint`, `vitest` (22) clean; production bundle has `/close-claim`, "Open expense claims", the
  "Final amount recovered" block, the Accountant claim note and the corrected Query / Verify messages.
  **Not yet verified against the live DB or in a browser, and V38 is not applied until CI/CD runs
  Flyway** — until then the app would fail to start on the new `expense_document` columns
  (`ddl-auto: validate`), so deploy the migration together with this code.

- **rev 60 (2026-10-06)** — **FM queue only shows what needs the FM; Owner reopens a mistaken cash
  close; Owner Expenses page.** Three requests, confirmed (AGENT.md updated first):
  1. *FM Expenses queue.* It listed every VERIFIED expense not already pre-approved, including
     in-limit ones in an ordinary status that the Accountant may close alone. Now it lists only
     expenses that are over limit **or** in a `requires_fm_approval` status (the same test
     `closeExpense` applies) and not covered by a pre-approval. Hide only — the FM endpoints still
     work if called directly. `ReviewService.fmExpenseQueue`.
  2. *Reopen a closed cash day (Owner only).* Before: a day close had no undo anywhere — the
     `cash_day_close` row is the lock, and only a manual DB delete could remove it. Now
     `POST /api/v1/cash/reopen-day {branchId, closeDate, reason}` (Owner; reason mandatory)
     reopens the branch's **latest** close only (each day's opening is the previous close's counted
     amount). Storage = **Option 1, confirmed**: the row is deleted and the original close (counted,
     computed, variance, remark, closer, closed-at) + the reason go into a `CASH_REOPENED` audit
     event (`entity CashDayClose`, branch-tagged); no soft-void columns. `CashDrawerResponse` gains
     `reopenable` (close exists and is the branch's latest). **V37** extends the audit CHECK.
  3. *Owner Expenses page* (`/app/expenses`, new nav item; **Cash** also added to the Owner nav).
     `GET /api/v1/review/owner/expenses` (Owner only): every non-draft expense, all branches,
     newest first, capped at 500; filtered client-side by branch / state / date / text. **Oversight +
     status change only (confirmed)** — opens the shared `RecordCard` with the existing rev-58
     status change; no verify / approve / close / override. The Cash page, which previously 400'd for
     an Owner (no branch), now has a branch picker for the Owner, hides cash-in/out and Close Day,
     and shows **Reopen day** on a closed latest day.
  Out of scope, flagged: *Transfer to Claim* on an expense is still only a business-status label —
  it creates no claim record, appears in no FM claims list and tracks no reimbursement.
  Help: owner `reopening-a-closed-day` (new), cashier `closing-the-day`, FM `approving-entries`.
  Verified: `mvn test` 346 green (0 failures, 4 Docker-only skips) — `CashCloseServiceTest` +4
  (latest close deleted + audit snapshot; earlier close refused; not-closed refused; non-Owner
  refused), `ReviewServiceTest` +4 (FM queue drops in-limit / keeps flagged-status; Owner list +
  guard), `CashControllerSecurityTest` (new, 3: Owner only, reason required),
  `ReviewControllerSecurityTest` +1; frontend `tsc`, `eslint`, `vitest` (22) clean; production
  bundle contains `/api/v1/cash/reopen-day`, `/api/v1/review/owner/expenses`, "Reopen day", the
  `/app/expenses` nav and route. **Not yet verified against the live DB or in a browser, and V37
  is not applied until CI/CD runs Flyway** — until then reopening would fail on the audit CHECK.

- **rev 59 (2026-10-06)** — **Owner exempt from maker-checker; blocked entries name who can
  clear them.** Found on the live DB: Owner Priya Nair (user 2) entered OOJ receipt R-001 and
  expenses E-001/E-002 as Cashier (all SUBMITTED, `created_by = last_modified_by = 2`), then
  switched to Accountant / Finance Manager and was blocked by the rev-55 "per person" rule
  ("You created or last edited this entry — maker-checker requires another reviewer"). Not a
  regression — the rule dates from Stage 7 and was never relaxed; it only became reachable once
  one person could hold both roles. Decisions (confirmed): **Owner exempt only** (a user whose
  *own* role is Owner; a switched Accountant/FM is still blocked), and the blocked note **names
  the reviewers who can clear it**. AGENT.md updated first.
  - Backend: `ReviewGuard.requireCanReview` skips the creator/last-modifier check when
    `ReviewGuard.mayReviewOwnEntries(me)` (stored role = OWNER). It is the single server choke
    point for verify / approve / query / reject / override / close / cash / claim close.
  - New `GET /api/v1/review/reviewers?branchId&step=ACCOUNTANT|FINANCE_MANAGER&exclude=…`
    (Accountant + Finance Manager callers, branch-scoped): active holders of that role — by
    primary role (+ branch access for accountants) or an Owner-granted extra role — minus the
    excluded ids. Names only; Owners are not listed.
  - Frontend: `isMakerOf` in `review/reviewShared.tsx` replaces the two copies of the check
    (Accountant + FM pages) and ignores the maker rule for `primaryRole === 'OWNER'`;
    `MakerBlockedNote` says who entered it, in which role, and who can clear it.
  - No migration. Help: `owner/team-and-branches.md` (the Owner is the exception).
  Verified: `mvn test` 334 green (0 failures, 4 Docker-only skips) — new `ReviewerLookupServiceTest`
  (8), `ReviewGuardTest` +5 (Owner passes; switched FM / Cashier / branch scope still enforced),
  `ReviewControllerSecurityTest` +1 (reviewers endpoint: Accountant + FM only); frontend `tsc`,
  `eslint`, `vitest` (22) clean; production build has the `primaryRole==="OWNER"` exemption and the
  new note text, and the old "created or last edited this entry" wording is gone from
  `dist/assets/*.js`. **Not yet verified against the live DB or in a browser** — the three stuck OOJ
  entries (R-001, E-001, E-002) only clear once this is deployed.
  Test note: `makerChecker.test.tsx` exercises the reviewer-lookup failure path by resolving with an
  unusable response, because vitest 3.2.7 reports its own spy bookkeeping of a rejected mock
  promise as an unhandled rejection.

- **rev 58 (2026-10-02)** — **"Ooriba ID" = DAMS-Receive-ID in the job-card picker.** AGENT.md "Linking" updated first.
  No migration. `JobCardRepository.searchForPicker` also matches `receive_document.document_no` (branch scope unchanged);
  `JobCardSearchHit` and `JobCardResponse` gain `receiveDocumentNos` (numbered receipts, newest first, via
  `receiveNumbersFor`). Picker rows lead with the receive ID, falling back to the job-card reference when no numbered
  receipt exists. Tests: `PickerQueriesTest` (+2). Customer / vehicle pickers and branch scope were already built in rev 56.
  Same rev: **customer home** lists expenses linked to the customer directly (no job card) as well as job-card-tagged ones;
  **review pane** shows Ooriba ID / Vehicle # / Job ID·PO·SO; the expense form's typed number field is now labelled
  "Job ID / PO / SO". **Reviewer expense-status change** — V36 (`audit_event` CHECK += `STATUS_CHANGED`; V35 is the
  separate receive `last_modified_by` repair),
  `POST /expenses/{id}/status` (ACCOUNTANT / FINANCE_MANAGER / OWNER, branch-scoped, open workflow states only, no
  workflow/maker change), `ExpenseDocumentResponse.receiveDocumentNos`. Tests: `ExpenseDocumentServiceTest` (+5),
  `CustomerHistoryBranchScopeTest` (+1).
- **rev 57 (2026-09-29)** — **Cashier home message boxes.** AGENT.md updated first. `GET /my-entries/inbox`
  (`CashierInboxService`, no migration): left = QUERIED + recent REJECTED receipts/expenses/cash docs with who/what/when
  from the audit trail; right = FM pre-approval lifecycle of draft expenses. Badges count `needsAction` items only, derived from
  current document state. Frontend `InboxBoxes.tsx` in the side gutters of `CashierHomePage` (≥1280px; stacked below).
  Decisions: Rejected included (7 days, uncounted); unread-style badges yes. Also: rev 56 correction path for an attached
  customer deferred (second attach refused); Query box open now disables Verify/Approve/Close on both review screens.

- **rev 56 (2026-09-29)** — **Link Expense ↔ Job Card ↔ Customer ↔ Vehicle.** AGENT.md "Linking (rev 56)" and
  "Job cards may start from an Expense" added first. Full plan in `plans/expense-jobcard-customer-vehicle-link.md`.
  - `V34__expense_customer_vehicle_link.sql` — `job_card.customer_id` nullable + `vehicle_no_text`;
    `expense_document.customer_id/vehicle_id`; `customer.created_branch_id`; `audit_event` CHECK +=
    `JOB_CARD_CUSTOMER_ATTACHED`.
  - `GET /job-cards?q=` (branch-scoped), `GET /customers/{id}/vehicles`, branch-scoped `GET /customers?q=`,
    `POST /job-cards/{id}/attach-customer` (set once). Expense create may carry `newJobCard`.
  - Shared `CustomerCombobox` / `VehicleCombobox` / `JobCardSearch` on Expense, Receipt, job-card create.

- **rev 55 (2026-09-29)** — **Multi-role users + Switch role.** AGENT.md "Acting roles"
  added first (it previously said "no role-switch toggle anywhere"). Decisions (confirmed):
  Owner ticks extra roles per user (each with branches); Owner can act as any role at any
  branch; an acting session is scoped to the one branch picked; attribution stays the real
  user's id, with `actor_role` on audit events ("Ajay · as Cashier").
  - `V33__user_role_grant_and_actor_role.sql` — `user_role_grant(org_id, user_id, role,
    branch_id)` (FM row has null branch), `audit_event.actor_role`, `audit_event` CHECK +=
    `ROLE_SWITCHED`.
  - JWT `role` claim = **acting role**; new claims `primaryRole`, `actingBranchId`. So
    `@PreAuthorize`, `BranchScope.currentRole()` and every frontend `user.role` gate follow
    the switch. `ActingRoleFilter` re-checks the grant on each request (revoked → 401).
  - Guards switch from `me.getRole()`/`me.getHomeBranchId()` to
    `branchScope.currentRole()`/`branchScope.cashierBranchId(me)`.
  - Endpoints: `GET /auth/switch-options`, `POST /auth/switch-role`; `UserRequest/Response`
    gain `roleGrants`.
  - Frontend: Switch role button beside Help, `RoleSwitchModal` (branch → role),
    `ActingRoleBanner`, Team & Branches extra-role picker. History / Override Audit show
    "Ajay · as Cashier" from `actorRole` (claim-close overrides carry none — they don't go
    through `audit_event`).
  - Decision made while building (superseded by V44): a session acting as **Finance Manager stayed org-wide**
    (FM was an org-wide role); the picked branch was display-only there.
  Verified: `mvn test` 301 green (261 existing + 40 new: `AuthServiceSwitchTest`,
  `ActingRoleScopeTest`, `ActingRoleFilterTest`, `UserServiceTest` +7; 4 Docker-only skips);
  frontend `tsc`, `eslint`, `vitest` (9) clean; production build has the button, banner text
  and both endpoints in `dist/assets/*.js`, and the button carries no responsive-hide class.
  **Not yet checked on the live Neon DB or in a browser** — V33 applies through CI/CD, and the
  Neon MCP connection was down this session.

- **rev 54 (2026-09-27)** — **"Requires Finance Approval" expense status.** A business
  status can now send an expense through the rev 53 FM pre-approval flow even when every
  line is within its limit. AGENT.md closing rule #2 extended first. Decision (confirmed):
  choosing the status switches Submit to **Send for Review** — the cashier still presses it;
  saving doesn't auto-send.
  - `V32__expense_status_requires_fm_approval.sql` — `expense_business_status.requires_fm_approval`
    (default false) and a **Requires Finance Approval** row (flag true, sorted last) for every
    existing organization (`ON CONFLICT (org_id, name)` sets the flag on an existing
    same-named row). New orgs get it from `MasterProvisioningService`. New migration rather
    than editing V31, in case V31 has already run somewhere.
  - Checked by flag, never the label: `ExpenseDocumentService.statusRequiresFmApproval` +
    private `requiresFmApproval` (= `over_limit` OR the status flag) now drive the first-submit
    gate and `requestApproval`'s eligibility; `ReviewService.closeExpense` uses the same pair.
    Messages say which reason applies. `ExpenseDocumentResponse.needsFmApproval`;
    `MasterRequest/Response.requiresFmApproval` (Owner-editable, expense-statuses only).
  - Frontend: `NewExpensePage` switches to Send for Review when the chosen status is flagged
    (with a banner saying why); Accountant Close + `RecordCard` note use `needsFmApproval`;
    FM request card / detail wording no longer assumes over-limit; Owner Masters gains a
    "Needs FM approval" column + tick box on Expense statuses (and the sub-category limit
    hint no longer says "flagged, not blocked").
  - Help: `owner/masters.md`, `cashier/recording-an-expense.md`,
    `finance-manager/approving-entries.md`, `accountant/closing-an-expense.md`.
  - Tests: `ExpenseDocumentServiceTest` +3 (status blocks submit within limits, status request
    goes PENDING, submit once approved), `ReviewServiceTest` +2 (close refused / allowed with
    pre-approval for a flagged status).
  Verified: `mvn test` 261 green (0 failures/errors, 4 pre-existing Docker-only skips);
  frontend `tsc`, `eslint`, `vitest` clean; production build green with the new tick box,
  `needsFmApproval` and the status banner present in `dist/assets/*.js`. Not checked on the
  live Neon DB (MCP connection timed out); V32 applies through CI/CD.

- **rev 53 (2026-09-27)** — **Finance Manager pre-approval of over-limit expenses.** An
  expense with any line above its sub-category limit can no longer be submitted straight
  away: the Cashier presses **Send for Review** instead of Submit, the FM approves or queries
  it, and only then does the Cashier submit it. AGENT.md closing rule #2 updated first.
  Decisions (confirmed with the user): after an approved submit the Accountant verifies and
  closes it with **no second FM approval**; a total raised **above** the approved amount
  needs approval again (same or lower submits directly); the FM can **Approve or Query**
  (no Reject).
  - **Model** — pre-approval is its own small state machine on the still-DRAFT document, so
    the review workflow, queues, dashboards and numbering are untouched: `V31__expense_pre_approval.sql`
    adds `pre_approval_status` (NULL / PENDING / APPROVED / QUERIED, CHECKed),
    `pre_approved_amount`, `pre_approved_by`, `pre_approved_at`, `approval_requested_at`, a
    partial index for the FM's pending list, and widens `audit_event_event_type_chk` with
    `APPROVAL_REQUESTED` / `PRE_APPROVED` (the FM's query reuses `QUERIED` with
    `preApproval: true`). New enum `PreApprovalStatus`.
  - **Cashier** — `POST /expenses/{id}/request-approval` (DRAFT, over-limit, lines present;
    refused when within every limit or already covered). While PENDING the draft is locked:
    patch / add / update / delete line / transfer-to-claim / submit all 409. The first
    submit (`submitInternal`, not a resubmit) refuses an over-limit document unless
    `ExpenseDocumentService.preApprovalCovers(doc, total)` — approved and total ≤ approved
    amount. Fixed alongside: `create()` recomputed `over_limit` only *after* a
    submit-on-create, so the gate would have read a stale flag — it now recomputes first.
  - **FM** — `GET /review/fm/expense-requests`, `POST /expenses/{id}/pre-approve` (stores the
    total as the approved amount, never touches `last_modified_by`), `POST
    /expenses/{id}/query-approval` (note required). `fmExpenseQueue` leaves out verified
    expenses the FM already pre-approved (still covered), so they don't come back for a
    second approval.
  - **Accountant** — `closeExpense` accepts a covering pre-approval in place of the FM
    Approve for an over-limit expense; past the approved amount the old FM Approve path
    still applies. `ReviewQueueItem` gains `preApproved` + `approvalRequestedAt`;
    `ExpenseDocumentResponse` gains the pre-approval fields + `preApprovalCovers`;
    `MyEntryResponse` gains `preApprovalStatus` + `preApprovalCovers` (an FM query also
    highlights the row as queried).
  - **Frontend** — `NewExpensePage`: Send for Review replaces Submit when over limit and not
    covered (new form or draft); waiting / approved / total-raised / FM-query banners; whole
    form locked (`<fieldset disabled>`) while waiting. `MyEntriesPage`: "Waiting for FM
    approval" / "Approved — ready to submit" / "Queried by FM" badges and Open & Submit /
    Fix & Resend actions. `FmQueuePage`: new `ExpenseRequestBanner` card at the top on every
    tab (click opens the request), "Approval requests from cashiers" section in the Expenses
    tab, Approve / Query on an open request. Accountant: "Pre-approved by FM" tag, Close
    enabled from VERIFIED when covered, `RecordCard` note explains which approval applies.
    `DocumentHistoryService` renders the new events. AI watchdog's over-limit note no
    longer says "before approving" for a pre-approved expense.
  - Help: `cashier/recording-an-expense.md`, `finance-manager/approving-entries.md`,
    `accountant/closing-an-expense.md`.
  - Note: `V30__expense_document_customer_fields.sql` (+ its entity/DTO/page changes) was
    already in the working tree, uncommitted, from separate work — built on top, not touched.
  - Tests: `ExpenseDocumentServiceTest` +7 (submit refused without approval, create+submit
    refused, request → PENDING + audit, within-limit request refused, PENDING locks the
    draft, submit within approved amount, raised total refused then re-requested),
    `ReviewServiceTest` +7 (close with covering pre-approval, close refused past it,
    pre-approve records total, pre-approve with nothing waiting, query with note, FM request
    list, FM queue excludes pre-approved), `ReviewControllerSecurityTest` +1 (FM-only).
  Verified: `mvn test` 256 green (0 failures/errors, 4 pre-existing Docker-only skips);
  frontend `tsc`, `eslint`, `vitest` clean; production build green, and the new endpoints +
  UI strings ("Send for Review", "Approval requests from cashiers", "Pre-approved by FM", …)
  confirmed present in `dist/assets/*.js`. Not verified on the live Neon DB — the Neon MCP
  connection timed out this session; V31 applies through CI/CD as usual.

- **rev 52 (2026-09-24)** — Bug fix: an Accountant's own "Add Payment" (rev 49) silently
  locked them out of ever resending or verifying that same document — a real backend 409,
  not just a hidden button — found live testing the rev 51 fix (add payment to answer an
  FM query on `OOR-SEP26-R-043`; Resend-to-FM then vanished for that same Accountant).
  `ReceiveDocumentService.addLine()` set `last_modified_by` to whoever added the line,
  Cashier or Accountant alike. For the Cashier that's correct — the maker whose entry the
  Accountant/FM must still check fresh. For the Accountant it directly contradicts the
  precedent everywhere else in the codebase: `ReviewService`'s own header says review
  actions **never** touch `last_modified_by`, "so one accountant may override a line and
  still verify the same document" (rev 13), and `ReviewGuard.requireCanReview()` enforces
  exactly that as a hard 409 the moment `last_modified_by` is the caller. The three-role
  chain (Cashier → Accountant → Finance Manager) *is* the maker-checker — it was never
  meant to require a second person in the same role, confirmed against the live org (one
  Accountant, one Finance Manager, by design). `addLine()` now only sets
  `last_modified_by` on the Cashier path; an Accountant's Add Payment leaves it alone,
  same as a line override, so they can still Resend-to-FM or Verify their own fix — the
  FM's later look stays the genuine independent check. `addedByAccountant` audit marker on
  `LINE_ADDED` is unchanged (still visible in history, just doesn't gate anything).
  Test renamed/reworked: `addPayment_asAccountant_allowedWhileSubmitted_neverTouchesLastModifiedBy`
  (was `...setsLastModifiedByToThatAccountant`, asserting the old, wrong behavior).
  Verified: `mvn test` 241 green (0 failures/errors, 4 pre-existing Docker-only skips).

- **rev 51 (2026-09-23)** — Bug fix: a settled (auto-closed) receipt refused every new
  settlement line outright (`"Document X is settled — it accepts no more payments"`),
  even a non-claim, VERIFIED one a cashier was trying to top up — reported live against
  `OOR-SEP26-R-037` (invoice ₹8,943 = lines total ₹8,943, `settled=true`, `VERIFIED`).
  `settled` is a one-way flag (`settleIfFullyPaid()`) that nothing ever cleared, so once a
  receipt fully paid off it was permanently dead to Add Payment — a stricter, undocumented
  dead end sitting on top of the already-built VERIFIED/APPROVED reopen mechanism (rev 29/
  33/34/49). AGENT.md's closing rule #1 amended first: a settled receipt now reopens the
  same way — `ReceiveDocumentService.addLine()` un-settles it, appends the line (existing
  lines still locked), and — only if it was VERIFIED/APPROVED when it settled — also drops
  back to SUBMITTED for re-review, same as the unsettled case. A settled-but-still-SUBMITTED/
  QUERIED/FM_QUERIED document just un-settles without a second status change. New `SETTLED`
  audit event carries `unsettled: true`; `DocumentHistoryService` renders it as "Reopened
  after being paid in full (new payment added)". No migration — reuses the existing
  `EventType.SETTLED` value with a detail flag. Frontend unchanged: `canRecordPayment`
  already excludes settled docs server-side, so the Add Payment button reappears once
  un-settled; `AddPaymentModal`/`NewReceiptPage` already called `addLine` regardless of
  status. Accountant's narrower add-while-reviewing window (SUBMITTED/FM_QUERIED only,
  rev 49) is untouched — this only affects the Cashier's own Add Payment.
  Since `addLine()` is shared between the Cashier and Accountant (rev 49) paths, an
  Accountant hitting the same "is settled" error while a document was still SUBMITTED/
  FM_QUERIED at ₹0 pending is fixed by the same change — no separate code needed there.
  The Accountant's narrower window itself (SUBMITTED/FM_QUERIED only, blocked once
  VERIFIED/APPROVED) is unchanged, on purpose.
  New tests: `addPayment_toASettledDocument_unsettlesIt_andReopensToSubmitted_sinceItWasApproved`,
  `addPayment_toASettledDocument_thatWasStillSubmitted_unsettlesWithoutReopening`,
  `addPayment_asAccountant_onASettledFmQueriedDocument_unsettlesIt` (replacing the old
  `addPayment_toASettledDocument_isRejected`).
  Verified: `mvn test` 241 green (0 failures/errors, 4 pre-existing Docker-only skips).

- **rev 50 (2026-09-23)** — **Premium polish pass + switchable platform font.** Frontend
  craft only — no colour hex, layout, field, route or workflow changes: layered shadow tokens,
  expo/spring easing tokens, exit animations for `Modal` / mobile nav / menus / custom modals
  (shared `useExitTransition` hook in `shell/ui.tsx`), bottom-sheet modals on phones, backdrop
  blur, staggered route/list entrances, count-up figures on StatBox + Owner dashboard, refined
  buttons/inputs/badges/skeletons, login ambient gradient; all reduced-motion safe. New
  platform setting: UI font chosen by Super Admin from a code-defined list (IBM Plex Sans
  default, Inter). `V29__platform_setting.sql` (key/value, platform-level, no `org_id`),
  `GET /api/v1/public/appearance` (unauthenticated — login screen needs it),
  `PUT /api/v1/admin/appearance` (SUPER_ADMIN, allowlisted keys). AGENT.md updated first
  (Super Admin "Appearance" paragraph + API map).

- **rev 49 (2026-09-21)** — Two FM-queue changes, same batch. (1) **A second, distinct
  query state.** Today, both the Accountant's query on a SUBMITTED entry and the FM's query
  on a VERIFIED entry collapse into the same `QUERIED` status, so both land back with the
  Cashier — even when the FM's question was really about the Accountant's verification, not
  the Cashier's raw entry. New `FM_QUERIED` status (`WorkflowStatus`, `ExpenseWorkflowStatus`,
  `CashWorkflowStatus`; `V28__fm_queried_status.sql` widens the three `*_workflow_chk`
  constraints). The FM's query now sets `FM_QUERIED` instead of `QUERIED`; the Accountant's own
  query (on SUBMITTED) is unchanged. `FM_QUERIED` entries surface in the Accountant's normal
  Receipts/Expenses/Cash queue tabs (not a separate tab), tagged "Queried by Finance", using the
  same override tools already available on a fresh SUBMITTED entry (the override-gate checks in
  `ReviewService` now accept `SUBMITTED || FM_QUERIED`). New `ReviewService.resubmitReceiptToFm`
  / `resubmitExpenseToFm` / `resubmitCashToFm` (Accountant-only, `FM_QUERIED → VERIFIED`, reuses
  `EventType.VERIFIED`) and matching `POST /{receipts|expenses|cash-documents}/{id}/resubmit-to-fm`
  endpoints — the Cashier is never involved in this loop. FM's own open-claims visibility list
  and the Owner dashboard's pipeline counts (`countPendingReview[ByBranch]` in all three document
  repositories) both gained `FM_QUERIED` alongside `SUBMITTED`/`VERIFIED`/`QUERIED` so a
  FM-queried claim or pipeline entry doesn't silently disappear while it sits with the
  Accountant. Deliberately **not** built: an escalate-to-Cashier path from an `FM_QUERIED` entry
  — out of scope per this revision's plan.
  (2) **Close Claim is itself the FM's approval for a claim receipt — no separate Approve
  step.** Previously the FM had to Approve a claim's receipt (VERIFIED → APPROVED), then
  separately Close Claim (which required every live receive document already APPROVED).
  `ClaimCloseService.closeClaim()`'s precondition loosens from "every live document APPROVED"
  to "every live document at least VERIFIED"; a document still VERIFIED is approved inline via
  `ReviewService.approveReceipt()` (new constructor dependency — same maker-checker check and
  audit trail a standalone Approve click would use) before the `ClaimClose` row is written. FM's
  UI (`FmQueuePage.tsx`) shows only **Query** and **Close claim** for a claim receipt at
  VERIFIED — no Approve button, no "not closable yet — approve it below" banner (rewritten to
  say "must be verified by the Accountant"). Ordinary (non-claim) receipts, and expenses/cash,
  keep the separate Approve button exactly as before — this only changes claim-type receipts.
  AGENT.md updated: role-hierarchy FINANCE_MANAGER/ACCOUNTANT bullets, closing-rule #3, and item
  #8 (now describes two distinct fix-and-resubmit loops instead of one). Help docs updated:
  `finance-manager/approving-entries.md`, `finance-manager/closing-a-claim.md`,
  `accountant/reviewing-the-queue.md`, `cashier/fixing-a-queried-entry.md` (corrected — it
  previously said an FM's query lands there too, which is no longer true).
- **rev 48 (2026-09-20)** — Medium-severity UI sweep + the two flagged lows
  (`UpiQrModal` undefined vars, `animate-in` class) — frontend-only, same design
  throughout (no entities, migrations, or endpoints; no visual redesign). Overlays:
  `Modal` + `HelpDrawer` lock body scroll, use `onClick` (not `onMouseDown`) so
  scrollbar/text-selection drags don't dismiss, `maxHeight` uses `dvh`, sticky table
  headers + `minWidth:560` + keyboard (`role=button`, Enter/Space) for
  `MoneyBreakdownModal` and `ReviewQueuePage` drill-down, `ErrorBanner` scrolls
  `nearest` not `center` and carries `role=alert`. Responsive: quick-action cards
  `auto-fit minmax(150px)` instead of rigid 2-col, `Stat` values wrap with
  `clamp` sizing, `HelpDrawer` nav fills drawer on phones (was 200px leaving dead
  space), `QueuePane` sticky bulk bar no longer double-scrolls, date cells
  `minWidth:110` with horizontal scroll, `OverrideAudit` filters widened to
  `minWidth:140`, iOS auto-zoom suppressed via `globals.css` phone-only
  `font-size:16px` for inputs/selects/textareas, touch targets bumped to
  `minHeight:34-36` (Sort controls, Override, bulk actions). Consistency: table
  headers `#FAFBFC` → `var(--bg)`, `fmtGroupDate` helpers now use `fmtDateShort`,
  `ReviewQueuePage` bucket dates use `fmtDate`, `ExportModal` hover `var(--text)`
  → `var(--ink)`. Forms: `AddPaymentModal`/`NewReceipt`/`NewExpense` dates get
  `max=istToday()`, amounts get `min=0 step=0.01 inputMode=decimal`, QR rule
  unified to `upi && amount>0`, `AddPaymentModal` balance banner only when
  `balanceDue>0`, `AppShell` Ctrl/Cmd+K skips when focus is in an input, and
  `SettingsPage` loading uses skeletons. Verified: `tsc --noEmit` clean, `eslint`
  0 errors (4 pre-existing `react-hooks/exhaustive-deps` warnings from rev 44),
  `vitest` 2/2, `vite build` green.
- **rev 47 (2026-09-20)** — High-severity UI bug-hunt fixes, frontend-only, same design
  throughout (no entities, migrations, endpoints, or visual redesign). Popup stack:
  shared `Modal` now portals to `document.body` with an optional `zIndex` (nested
  View-Receipts in the search drawer uses 60), so nested popups escape the parent
  card's entrance transform that clipped their shadow/window; UPI QR and Print
  modals also portal (z 70), scroll on short screens (`dvh`-capped), lost their
  `overflow-hidden` shadow clip and undefined `var(--surface-muted)`/`var(--text)`
  headers, and stop Escape propagation so the parent keeps typed input; QR loading
  uses `SkeletonRows`; lightbox Escape no longer closes the parent underneath.
  Print-blank fixed: the printable receipt now renders as a print-only portal copy
  directly under body (outside the `.no-print{display:none}` chrome). Reviewer:
  detail-load failure shows an in-pane error + Retry instead of an endless shimmer.
  Layout: header row 1 swipes inside itself on 360px phones instead of pushing the
  page sideways; payment timelines wrap (`minWidth:0` + `overflowWrap`) with
  non-shrinking dates/amounts. Data: dashboard cash alerts use branch-local
  `istToday()` (was UTC, flipped a day for IST) with calendar-day parsing; masters
  sub-category limits use `inr()` grouping. Also installed the missing
  `qrcode.react` dep (rev 33 import, never installed) — `tsc`, `eslint` (0 errors),
  `vitest`, and production `vite build` all green; printable receipt verified in
  the built bundle.
- **rev 46 (2026-09-20)** — Accountant direct-approve for eligible cash receipts — a
  deliberate, opt-in exception to "FM gives final approval on every entry" (AGENT.md,
  updated alongside this). New org toggle `accountant_direct_approve_cash`
  (`V27__accountant_direct_approve_toggle.sql`, default OFF, same shape as
  `multi_branch_cashier_access`), Owner-editable in Settings → Organization.
  Eligibility (server-enforced on every call, never trusted from a list the client already
  has): the job card carries no `claim_type_id`, its business status isn't "Credit" (looked
  up by name, not hardcoded id), and every settlement line's mode has `is_cash = true` (the
  same flag the Cash-page drawer already uses — respects however modes are actually named).
  One click, one atomic `SUBMITTED → APPROVED` transition — no intermediate VERIFIED row —
  audited as a single `EventType.APPROVED` event tagged `directByAccountant: true`.
  New `ReviewService.directApproveEligibleReceipts()` / `directApproveReceipt(id)` /
  `bulkDirectApproveReceipts(ids)`; new `POST /receipts/{id}/direct-approve`,
  `POST /receipts/direct-approve` (bulk, reuses `BulkVerifyRequest`), and
  `GET /review/receipts/direct-approve-eligible`. New `BulkApproveResponse` DTO (accurate
  field names — `approvedCount`/`approvedIds`, not a relabelled `BulkVerifyResponse`).
  Export: `ExportService` gains `exportReceiptsCsvByIds` (new repository query keyed by
  explicit receipt ids instead of a branch/date window), sharing every column/CSV/BOM
  helper with the existing ledger export — same "Excel-compatible" format, just scoped to
  a selection. New `GET /export/receipts/by-id?ids=`.
  Frontend: Accountant's `ReviewQueuePage` gets a "Direct Approve" toggle on the Receipts
  tab that swaps the list source to the eligible-only endpoint and repoints the existing
  bulk-select bar at bulk-direct-approve instead of bulk-verify (same select-all/select-one
  UI, no new component) — plus an Export button that downloads exactly what's
  selected. Single-item approval is just "select one, click the same button" — no separate
  per-row action needed. Finance Manager's queue is untouched; nothing eligible ever reaches
  it once this is on.
  Verified: `mvn test` 215 green (0 failures/errors, 4 pre-existing Docker-only skips),
  including 8 new `ReviewServiceTest` cases and 4 new `ReviewControllerSecurityTest` cases;
  `tsc --noEmit`, `eslint`, and `vitest` all clean (2 pre-existing warnings from rev 44,
  unrelated). Production `vite build` still blocked by a pre-existing, unrelated gap —
  `qrcode.react` (rev 33) was never `npm install`ed in this environment; confirmed via
  `git status` showing no package.json changes and `node_modules/qrcode.react` absent.
  **Found but not fixed (flagged, not in scope):** `ReviewQueuePage`'s existing bulk-verify
  call posts `{documentIds: ids}` to an endpoint whose DTO field is `ids` — the existing
  Bulk Verify button likely 400s in production today. Did not touch it this pass; new
  bulk-direct-approve code posts the correct `{ids}` shape.

- **rev 45 (2026-09-20)** — Accountant can override a job card's invoice amount. Same gap
  as rev 44's status fix: `JobCardService.patch` already let CASHIER/ACCOUNTANT/
  FINANCE_MANAGER write `invoiceAmount` freely, but no screen ever exposed it to
  Accounts — the review queue showed it as a plain read-only line — and the field carried
  **no audit trail at all**, unlike category/status/claim-type changes.
  New `ReviewService.overrideInvoiceAmount(receiptId, amount, reason)` — Accountant-only,
  gated exactly like `overrideReceiptLine` (the receipt under review must be SUBMITTED,
  never by whoever created/last-modified it). New endpoint
  `POST /receipts/{id}/override-invoice-amount`, reusing `LineOverrideRequest` — no new
  DTO. Recorded as an `EventType.OVERRIDE` audit row on the **JobCard**, not the receipt
  (invoice amount outlives any one receipt).
  `OverrideAuditService` gains a 4th feed, `kind = "invoice"`, alongside receipt/expense
  line overrides and FM claim-close overrides. Tightened `lineOverrides()` to explicitly
  require `entityType` in `{ReceiveDocument, ExpenseDocument}` — before this change an
  OVERRIDE event on any other entity would have silently fallen into the "expense" branch
  and looked up the wrong document; a regression test pins this
  (`list_includesInvoiceAmountOverride_asItsOwnKind_notMisfiledAsAnExpense`).
  Frontend: the "Invoice amount" row in `RecordCard` gets the same inline Override
  affordance settlement lines already have (amount + required reason, amber box),
  gated by the same `canOverride` the line overrides use. Accountant's `ReviewQueuePage`
  wires it up; Finance's `FmQueuePage` deliberately does not (Accountant-only, per
  decision). Cashier's own edit path (`NewReceiptPage` → `PATCH /job-cards/{id}`) is
  untouched — additive, nothing taken away from the cashier.
  Verified: `mvn test` 204 green (0 failures/errors, 4 pre-existing Docker-only skips),
  including 6 new `ReviewServiceTest` cases and 1 new `ReviewControllerSecurityTest`
  case; `tsc --noEmit` / `eslint` clean (2 pre-existing warnings from rev 44, unrelated).

- **rev 44 (2026-09-18)** — Job-card business status becomes role-mapped, and Accounts /
  Finance can finally change it. Two problems: the status list was one flat set anyone
  could pick from, and in practice **only** the Cashier ever set it — no Accountant or
  Finance screen exposed the field at all, so it was frozen at whatever was chosen when
  the receipt was created. The dealership's real process splits the list by role.
  New status set, cumulative by role — **Cashier**: Received / Waiting for Claim /
  Credit; **Accountant**: those three + Transfer to Claim; **Finance**: all of those +
  Closed / Claim Received / Claim Pending. Nothing auto-sets on Close Claim (asked and
  confirmed) — Finance picks the settlement status by hand. The earlier statuses
  (Hold / AMC / CG / WIP / Warranty / Close) are **not** removed: they stay selectable by
  every role but carry a new `deprecated` flag that sorts them below the live list and
  marks them in the dropdown, so existing job cards keep working. `Credit` is the one
  name carried over — the original row is reused, so job cards pointing at it are
  untouched.
  `V26__receive_status_role_access.sql`: `receive_business_status` += `deprecated`; new
  `receive_business_status_role` (status_id, role) where **absence of a row is the
  denial**. Every pre-existing status — including any an org added itself — is mapped to
  all three roles first, so nothing silently becomes unpickable.
  The mapping is org data, editable by the Owner in **Masters → Receipt statuses**
  (role checkboxes + a deprecated toggle, "Can be set by" column), never a hard-coded
  list. `GET /masters/{type}/mine` returns just the rows the caller's own role may pick,
  driven by the JWT — the dropdowns call this, so the UI and the API can't disagree.
  `JobCardService` enforces it on both create and PATCH.
  **One deliberate change to a prior rule:** PATCH used to freeze `business_status_id`
  along with category and claim type once a `ClaimClose` row existed. Finance is now
  exempt for the status specifically, because Closed / Claim Received / Claim Pending
  describe how the claim money actually settled — only knowable *after* closing. Category
  and claim type stay frozen for everyone, Accountant and Cashier stay frozen out of the
  status at close.
  Verified: `mvn test` 197 green (0 failures/errors, 4 pre-existing Docker-only skips),
  including 7 new `ReceiveStatusAccessServiceTest` cases, 3 new job-card PATCH cases
  (role rejection, accountant frozen after close, FM allowed), and a purge-order case
  proving role grants are deleted before the statuses they point at; `tsc --noEmit`
  clean.

- **rev 43 (2026-09-14)** — Found the **actual** reason the Neon compute never slept, after
  rev 42's HikariCP fix (deployed, confirmed live via GitHub Actions) still didn't let it
  suspend — verified with a clean ~25 minute Neon API check where nothing, including this
  session, touched the database, and the compute was still `active` with `last_active`
  moving every few minutes. Root cause: `compose.prod.yml`'s Docker `healthcheck:` on the
  backend container hits plain `/actuator/health` every **10 seconds**, forever, for as long
  as the container runs — and Spring Boot Actuator auto-registers a DataSource health
  indicator that pings Postgres on every call to that endpoint. 10s intervals mean the DB
  gets touched ~6 times/minute, 24/7, which resets any idle clock long before Neon's ~5–10
  min default autosuspend window could ever be reached — independent of the connection-pool
  fix in rev 42, which only helps once the health check itself stops hitting the database.
  (Confirmed en route that a Neon `suspend_timeout_seconds: 0` does **not** mean "never
  suspend" as rev 42 assumed — a manually-created child branch with the same value had
  genuinely suspended after ~9 minutes idle. Also confirmed, by attempting to create a brand
  new project with an explicit override, that the "not permitted on this account" API error
  is account-wide, not project-specific — recreating the project would not have helped.)
  Fix: enabled Spring Boot's liveness/readiness probe groups
  (`management.endpoint.health.probes.enabled: true`) and pointed the **recurring** Docker
  healthcheck in both `compose.prod.yml` and the local `docker-compose.yml` at
  `/actuator/health/liveness` — reports only "is the JVM alive," no DataSource round-trip.
  `SecurityConfig`'s public-route matcher widened from the exact path `/actuator/health` to
  `/actuator/health/**` so the new sub-path stays reachable without a JWT (Docker's `wget`
  carries none). The **one-shot** deploy-time health check in `ci.yml` — which only runs a
  handful of times a day, at deploy — is deliberately left pointed at the plain
  `/actuator/health`, since that is exactly the place a real Postgres-reachability check
  belongs: verifying a deploy before declaring it healthy.
  Verified: `mvn test` 186 green (0 failures/errors, 4 pre-existing Docker-only skips).
  **Not verified**: an actual running container's Docker-reported health status against
  `/actuator/health/liveness` — this sandbox has no Docker/Postgres to boot the full app
  against. `management.endpoint.health.probes.enabled` and the liveness group excluding `db`
  by default are both stable, documented Spring Boot Actuator behavior with no custom code
  involved, but the concrete next check once deployed is `docker inspect --format='{{json
  .State.Health}}' dams-backend-1` on the VPS to confirm the container reports healthy under
  the new check, and a repeat of the clean ~25-minute Neon idle check from rev 42/43 to
  confirm the compute now actually suspends.

- **rev 42 (2026-09-14)** — Stopped pinning the Neon compute permanently active, which was
  burning the free-tier compute-hour allowance: `active_time_seconds` on the `dams` project
  was ~321 hours over ~16 days since creation — essentially 100% uptime, confirmed via the
  Neon MCP (`describe_project` / `list_branch_computes`). Root cause was two settings
  compounding: (1) the Neon endpoint's own `suspend_timeout_seconds: 0` ("never autosuspend"),
  and (2) `application.yml`'s HikariCP pool — `minimum-idle: 8` equal to `maximum-pool-size: 8`
  — which meant the backend itself held 8 connections open to Postgres 24/7 regardless of
  actual traffic. (2) matters independent of (1): even with a real Neon suspend timeout,
  autosuspend only fires when the connection count reaches zero, and the old pool config never
  let it.
  **Attempted to fix (1) via `mcp__Neon__update_postgres_endpoint`; the API refused —
  "modifying the suspend interval is not permitted on this account."** This looks like a
  free-tier (`free_v3`) restriction on customizing autosuspend via API. Unresolved: whether the
  Neon console UI allows it directly, or whether this plan is locked to always-on regardless —
  needs checking on neon.tech, or contacting Neon support/upgrading, if compute hours keep
  draining after (2) below.
  Fixed (2): `minimum-idle: 0` (was 8) so the pool can drain to zero connections during genuine
  inactivity — real traffic still scales it back up to `maximum-pool-size: 8` within one
  request. Added `idle-timeout: 300000` (5 min, below `max-lifetime`) so idle connections
  above the new zero floor actually retire instead of sitting warm forever.
  Trade-off accepted: the first request after a real idle stretch (e.g. overnight) now pays a
  one-time reconnect cost (~0.5–2.4s, the same number the old fixed-pool comment cited) instead
  of being instant — preferable to the whole app going down mid-month when free-tier compute
  hours run out (`consumption_period_end`: 2026-10-01).
  Verified: `mvn test` 186 green (0 failures/errors, 4 pre-existing Docker-only skips); config
  change only, no code path touched.

- **rev 41 (2026-09-13)** — **Real** root cause of "the hamburger still shows on desktop",
  reported three times and wrongly diagnosed twice (rev 32 moved the breakpoint `lg`→`sm`;
  rev 37 blamed browser caching). Neither could ever have worked: the button carried
  `className="flex sm:hidden"` *and* `display: 'flex'` in its inline `style` prop, and an
  inline style outranks every stylesheet rule — so `sm:hidden` was a dead no-op at every
  breakpoint and the hamburger was hard-wired visible on all screen sizes. Fix: drop `display`
  from the inline style and let the classes own it. Verified in the **built bundle**, not just
  the source — `@media (min-width: 640px){.sm\:hidden{display:none}}` is emitted, and the
  button's compiled style object no longer contains `display:"flex"`. Audited every other
  responsive display class in the app for the same defect: `HelpDrawer`'s mobile "← Back"
  button had it too (inline `display: mobileView === 'reader' ? 'flex' : 'none'` beating
  `sm:hidden`, leaking it onto desktop) — now rendered conditionally instead. The `<nav>`,
  the drawer backdrop, and the `lg:hidden` back-buttons in the FM/Accountant queues set no
  inline `display` and were already correct.
  Lesson recorded: when a UI fix "doesn't take", check the built artifact before blaming
  caching or deployment.
  Verified: `tsc`/`eslint`/`vitest` clean; production build succeeds.

- **rev 40 (2026-09-13)** — Claims are open claims from submission, not only once approved
  (dealership report: an AMC ₹65,000 job and a Warranty job both sat in the FM's "Awaiting
  final approval" list looking exactly like ordinary receipts, with "Open warranty / AMC / CG
  claims" showing 0). **Spec changed first** — AGENT.md closing-rule #3 now separates
  *visibility* from *closing*, and this file's FM-queue definition follows it. `ReviewService
  .fmReceiptQueue()` built open claims from `WorkflowStatus.APPROVED` only; it now reads
  SUBMITTED / QUERIED / VERIFIED / APPROVED (never DRAFT or REJECTED), keeping the one-row-per-
  job-card dedupe on the oldest submission so the aging badge still measures the claim rather
  than its newest document, and keeping the `claim_close` exclusion. **Closing is unchanged**:
  `ClaimCloseService` still refuses unless every live doc is APPROVED, so the Close Claim
  button stays gated — the queue row now says "Needs approval · VERIFIED" vs "Ready to close",
  the overview card splits the count both ways, and opening an unapproved claim explains why it
  cannot be closed yet instead of "No action needed from you right now". The Owner dashboard's
  `outstanding` list deliberately keeps its APPROVED-only rule so money figures there do not
  double-count claims still in review.
  Also fixed the ₹0 claim line **at the second entry point**: rev 35 relaxed the rule on
  `NewReceiptPage` only, while `AddPaymentModal` still hard-refused with "Enter an amount above
  0" and had no idea whether the job card was a claim — it now takes `isClaim` (passed from
  `CashierHomePage`) and allows ₹0 there too, which is why a Warranty demo had to be entered at
  ₹1. (The Accountant's line-*override* path stays > 0 — `LineOverrideRequest` is `@Positive`
  server-side, so frontend and backend agree.)
  Tests: `fmReceiptQueue_listsAVerifiedClaimAsAnOpenClaim_notOnlyApprovedOnes`,
  `fmReceiptQueue_excludesAClaimWhoseJobCardIsAlreadyClosed`.
  Verified: `mvn test` 186 green (0 failures/errors, 4 pre-existing Docker-only skips);
  `tsc`/`eslint`/`vitest` clean; production build succeeds.

- **rev 39 (2026-09-12)** — Fixed the shared `Modal` component (`shell/ui.tsx`) opening
  clipped-at-the-top / anchored toward the bottom of the screen for tall content (e.g. the
  Accountant "pending vs verified" drill-down with a long table) on shorter viewports —
  reported as "that box is not opening correctly in middle, it opens in bottom." Root cause:
  the backdrop centered the modal with `align-items: center` while also being the scrollable
  element (`overflowY: auto`). When the modal's height exceeds the backdrop's free space —
  common once the browser chrome/toolbar/devtools eat into `100vh` — flexbox centers the box
  symmetrically and lets it overflow equally above *and* below, but a scrollable centered
  flex item can't be scrolled up past that overflow: the box renders as if already scrolled
  down, its top and shadow cut off. This is a known CSS flexbox behavior, not a caching or
  data issue — unrelated to the rev 37 `index.html` cache-header fix. Fix: replaced
  `align-items: center` on the backdrop with `margin: auto 0` on the modal box itself — still
  centers when it fits, but collapses to top-aligned (fully scrollable) when it overflows.
  Affects every modal in the app (`AddPaymentModal`, `ClaimCloseModal`, `ExportModal`, the
  Accountant drill-down, etc.) since they all share this one `Modal`. Verified:
  `tsc`/`eslint`/`vitest` clean; production build succeeds.

- **rev 38 (2026-09-12)** — Expenses linked to a customer, on the customer history card. The
  card only ever showed job cards and the receipt-side payment timeline — an expense tagged
  to one of the customer's job cards (a workshop expense billed against their vehicle/case)
  was invisible there even though the data already existed. New `GET
  /api/v1/customers/{id}/expenses` (`CustomerService.expenses`, `CustomerExpenseEntry`),
  same branch scoping as the existing history call, newest-first. Deliberately a *separate*
  endpoint from `CustomerHistoryResponse` rather than a field bundled into it, and fetched
  only when the cashier opens the new "Expenses linked to this customer" section on
  `CashierHomePage` — most look-ups never need it, so the customer card's normal load stays
  as light as before. Each row opens the real expense (`/app/new-expense?editDoc=`), same
  pattern as everywhere else a document opens for editing. Tests:
  `expenses_showsOnlyOwnBranchJobCards_withTheLineSumAsAmount`,
  `expenses_returnsEmpty_whenTheCustomerHasNoJobCardsInScope`.
  Verified: `mvn test` 184 green (0 failures/errors, 4 pre-existing Docker-only skips);
  `tsc`/`eslint`/`vitest` clean; production build succeeds.

- **rev 37 (2026-09-12)** — Fixed the actual cause of "my fixes don't show up" / random broken-
  looking screens: `frontend/nginx.conf` cached `/assets/*` forever (correct — Vite hashes
  those filenames) but set **no cache header on `index.html`**, so browsers cached it too.
  Every deploy ships a brand-new container, so the previous build's hashed JS/CSS files are
  simply gone afterward — a browser holding a stale cached `index.html` was pointing at
  bundle files that no longer existed, which explains both a fixed bug appearing to persist
  (e.g. the AppShell hamburger fix from rev 32, confirmed live and successful in every deploy
  since via GitHub Actions) and unrelated screens rendering as unstyled/broken ("weird
  square" boxes) when a stale reference half-loaded. `location /` in nginx.conf now sends
  `Cache-Control: no-cache, no-store, must-revalidate`, so the HTML shell is always
  revalidated while the hashed assets it references stay cached for a year. One-time fix for
  anyone already stuck on a stale copy: hard refresh (Ctrl/Cmd+Shift+R).
  No application code touched — infra-only change, not covered by `tsc`/`eslint`/`vitest`/
  `mvn test`.

- **rev 36 (2026-09-12)** — Accountant "Verified" overview + shared sort control (user
  report: "after an accountant reviews something it goes missing here"). A verified item
  moves to VERIFIED status and simply vanishes from the SUBMITTED-only queue, so the
  accountant had no way to see what they'd already cleared. New Accountant-only endpoints
  `GET /api/v1/review/{receipts|expenses|cash}/verified` (`ReviewService.verifiedReceiptQueue
  /verifiedExpenseQueue/verifiedCashQueue`, branch-scoped like the existing queue, statuses
  VERIFIED/APPROVED — plus CLOSED for expenses). `ReviewQueueItem` gained a `workflowStatus`
  field so a mixed pending/verified list can still show each row's real state. Two new
  stat boxes ("Verified" / "Total value verified") on the Accountant overview — labelled
  "Verified" rather than "Approved" since Approve is the Finance Manager's distinct action
  in this app; reusing that word here would blur a distinction the rest of the UI is
  careful about. All four stat boxes are now clickable and open a drill-down modal listing
  pending and verified rows together, filterable by branch and by submitted-date range,
  each row opening straight into the existing record panel.
  Also added a shared "All / By branch / By date" sort control
  (`review/SortModeControl.tsx`, `groupItems()`) grouping the queue list under branch or
  date subheaders; wired into both the Accountant's own SUBMITTED queue and the Finance
  Manager's "Awaiting final approval" list, per user instruction to mirror it there too.
  Removed the (acknowledged-broken) "Export Tally / CSV" button from the Accountant
  screen only — the Owner Dashboard's export is unaffected; re-add once Export Tally
  itself is fixed. The Finance Manager screen never had this button.
  Verified: `mvn test` 182 green (0 failures/errors, 4 pre-existing Docker-only skips);
  `tsc`/`eslint`/`vitest` clean; production build succeeds.

- **rev 35 (2026-09-12)** — Fixed the real bug behind "Warranty claims never reach the
  FM's Open Claims queue" (dealership report — a Warranty job the cashier created
  couldn't be closed because it never showed up as a claim at all).
  Root cause: `ReceiveDocumentService.createJobCardInline()` built the new job card's
  create request from every `CreateReceiptRequest` field EXCEPT `claimTypeId` — and
  `CreateReceiptRequest` didn't even declare that field, so a Claim Type picked while
  creating a brand-new receipt was silently dropped by Jackson before it ever reached
  `JobCardService` (whose own create/patch logic was already correct — this was purely
  a missing wire-up from the Claim Type redesign, rev 29). The bug only hit a *brand-new*
  job card created with a claim type from the start; editing an *existing* job card to
  add a Claim Type already worked (that path goes through `JobCardService.patch`, which
  was correct all along). Added `claimTypeId` to `CreateReceiptRequest`, wired it through
  `createJobCardInline`, and added a regression test
  (`create_withNoExistingJobCard_carriesTheClaimTypeOntoTheNewJobCard`) — this exact
  scenario had zero test coverage before. A job already broken by this (created after
  rev 29, before this fix) has no reliable signal to auto-heal from; the fix going
  forward is to open that receipt and re-pick its Claim Type once, which saves via the
  already-correct patch path.
  Also: a Warranty/AMC/CGW line may now be entered at ₹0 — the OEM can cover the whole
  amount, with the real figure only known at Close Claim time, and the old blanket
  "amount must be > 0" rule made that impossible to record at all. `SettlementLineInput
  .amount` relaxed from `@Positive` to `@PositiveOrZero` (still blocks negative); a new
  service-side check in `ReceiveDocumentService.applyLineInput` enforces the real rule —
  a claim line may be 0, a plain line still must be > 0 — since that distinction needs
  the job card's claim status, not just the DTO in isolation. `NewReceiptPage.tsx`
  mirrors the same rule (`lineHasAmount()`) so a claim receipt can actually be submitted
  with an all-₹0 line. New tests: `addPayment_onANonClaimJobCard_rejectsAZeroAmount`,
  `addPayment_onAWarrantyClaimJobCard_allowsAZeroAmount`.
  Verified: `mvn test` 181 green (0 failures/errors, 4 pre-existing Docker-only skips);
  `tsc`/`eslint`/`vitest` clean.

- **rev 34 (2026-09-12)** — Cashier Home "View" button + enforced line lock on reopened
  documents. `CashierHomePage`'s per-job-card row dropped "View Receipts" (a separate
  read-only modal) and "Print" in favour of one "View" button, styled like Add Payment,
  that opens the real receipt (`?editDoc=`, same page My Entries opens into) — printing
  is one click further in, from inside the opened receipt, so no separate shortcut is
  needed on the row.
  The backend already refused `updateLine`/`deleteLine` once a receipt/expense left
  DRAFT/QUERIED (`requireEditableLines`, unchanged) — but `NewReceiptPage`/
  `NewExpensePage` still rendered every existing line as a live, fully-editable input
  with no visual sign it was locked, so a cashier opening an already-VERIFIED/APPROVED
  (or reopened-to-SUBMITTED) document could type into an old, already-checked line and
  hit Save with no feedback that the edit was silently discarded server-side. Existing
  lines (`lineNo != null`) are now disabled and hidden behind a 🔒 in the UI whenever
  `workflowStatus` isn't DRAFT/QUERIED, with a banner explaining the lock; a brand-new
  row stays fully editable and addable regardless of status, matching the reopen design
  from rev 29. The bottom action bar no longer offers a "Submit" that the backend would
  reject outright on an already-submitted document — outside DRAFT/QUERIED it now shows
  a single "Save" (header edit / new line only).
  Backend unchanged — this closes a UI gap, not a real authorization hole.
  Verified: `tsc --noEmit`, `eslint --max-warnings=0`, `vitest run` all clean; production
  build succeeds.

- **rev 33 (2026-09-12)** — Real UPI IDs, multiple, shown as QR cards. The UPI QR
  modal always pointed at a hardcoded fake account (`jjmotors@icici` / "JJ Motors")
  baked into `UpiQrModal.tsx` — there was nowhere in the app for an org to enter its
  own UPI ID, so every generated QR code was useless for actually collecting money.
  New tenth Owner-editable master, **UPI IDs** (`upi-vpas`, `V25__upi_vpa.sql`,
  `UpiVpa extends OrgMaster` + a `vpa` column) — `name` doubles as the payee name a
  customer's UPI app shows when paying (e.g. "JJ Motors - HDFC"), `vpa` is the actual
  UPI ID; validated non-blank and must contain `@` on create. Starts empty for every
  org (no seed) — nothing fake to fall back to. `UpiQrModal` now fetches the org's
  active UPI IDs itself and renders one QR card per row (a responsive grid when there
  is more than one), each with its own `upi://pay` URI and copy-link button; zero
  configured shows a message pointing at Masters → UPI IDs instead of a QR code.
  Neither call site (New Receipt, Add Payment) needed changes — both already only
  passed `amount`/`customerName`/`docRef`/`onClose`.
  Verified: `mvn test` 178 green (0 failures/errors, 4 pre-existing Docker-only skips);
  `tsc`/`eslint`/`vitest` clean.

- **rev 32 (2026-09-12)** — UI-noise cleanup batch (dealership testing feedback).
  `AppShell` header split into two rows: row 1 (logo + right-side actions) stays a
  single line at every width; row 2 is the role's nav, its own line whenever the
  screen is wider than a phone. The hamburger drawer used to hide the desktop nav
  below `lg` (1024px) — a real desktop window that's unmaximized, has devtools open,
  or is running above ~125% OS display scaling easily reports an effective CSS width
  under that, so the hamburger was showing on genuine desktops. Threshold dropped to
  `sm` (640px) and nav no longer shares a row with the button cluster, so it can't be
  squeezed out; nav row scrolls horizontally as a safety net if it's ever still tight.
  Removed the per-screen "?" `HelpButton` from 7 screens (Cashier Home, My Entries,
  Dashboard, Team & Branches, Masters, FM Approvals & Claims, Accountant Review Queue)
  — every one of those is a core, frequently-used screen already covered by the
  topbar-wide "? Help" button (unchanged). Kept it only on the two genuinely
  non-obvious accounting workflows: the Cash page (day-close, drawer reconciliation)
  and Override Audit.
  Verified: `tsc --noEmit`, `eslint --max-warnings=0`, `vitest run` all clean;
  production build confirmed the `sm:hidden`/`sm:flex` rules are actually generated.

- **rev 31 (2026-09-11)** — Cashier feedback batch (dealership testing on Ooriba Motors),
  merged in from a previously-unmerged PR that had drifted onto a stale base (the
  designated branch had been restarted from `main` before this PR landed, so it sat
  open and unmerged even though the work was done — folded in now rather than lost):
  removed `useDraftRecovery` entirely (`NewReceiptPage.tsx` / `NewExpensePage.tsx`) — it
  auto-saved form state under one fixed, unscoped `localStorage` key
  (`dams_receipt_draft` / `dams_expense_draft`), so on a shared terminal any cashier's
  half-filled form resurfaced as an unexplained "restore a draft?" prompt for the next
  person, regardless of who they were; never part of the original design. Reverted
  `AttachmentsPanel.tsx`'s upload control from the drag-and-drop dropzone back to the
  original simple "📎 Add documents" button; kept the in-app preview popup
  (`AttachmentLightbox`) on View, since that one was judged a genuine improvement.
  Added an optional per-attachment comment (`V24__attachment_comment.sql`, renumbered
  from this PR's original V23 to avoid colliding with rev 29's V23 claim-type migration;
  `attachment.comment`): settable while staging a file for upload, and editable any time
  after via `PATCH /api/v1/attachments/{id}` — including once the owning document is
  frozen, since a comment is a note, not a financial change. `AttachmentResponse` now
  carries `comment`; both receipt and expense attach endpoints accept an optional
  `comment` form field. Verified (original PR): `mvn test` 171 green, `tsc`/`eslint`/
  `vitest` clean; re-verified after the merge — see below.

- **rev 30 (2026-09-10)** — Cash-box reconciliation breakdown ("where is the money
  coming from / going to"), on user request that Collections/Expenses/Cash-in-hand
  were hard to reconcile by eye. New `MoneyMovementItem` DTO plus
  `SettlementLineRepository`/`ExpenseLineRepository` `findApprovedForBreakdown` and
  `findCashModeForBranchDate` queries, each an exact mirror of the existing sum
  query's filter (APPROVED-only for collections, APPROVED-or-CLOSED for expenses,
  non-DRAFT/non-REJECTED cash-mode-only for drawer subtotals) so a breakdown always
  totals to the figure it explains. Two new read endpoints,
  `GET /api/v1/dashboard/collections-breakdown` and `.../expenses-breakdown`
  (`branchId`, `period=today|mtd`). `DrawerService.lineBreakdown()` adds
  `cashReceiptLines`/`cashExpenseLines` to `CashDrawerResponse`. `GET /api/v1/cash/drawer`
  widened to `OWNER`/`FINANCE_MANAGER` reads (POST endpoints unchanged — still
  CASHIER/ACCOUNTANT-only, enforced by the existing service guards, which is what
  makes the read-side widening safe).
  Frontend: shared `MoneyBreakdownModal` (+ `moneyMovementsToRows`/`cashMovementsToRows`)
  makes the Owner Dashboard's Collections/Expenses/Cash-in-hand KPI cards and all four
  Cash-page drawer lines (cash receipts, cash In, cash expenses, cash Out) clickable,
  Today and MTD. Per user instruction, a row opens the real editable document via the
  same `?editDoc=` navigation `MyEntriesPage` already uses — not a separate read-only
  viewer. `new-receipt`/`new-expense`/`cash` routes widened to Owner/FM so those roles
  can open what they click; write actions on those pages still refuse for those roles
  server-side.
  Verified: `mvn test` 178 green (0 failures/errors, 4 pre-existing Docker-only skips);
  `tsc`/`eslint`/`vitest` clean.

- **rev 29 (2026-09-10)** — Claim Type redesign + two workflow bug fixes.
  Split the receipt's "Tran. Category" (which conflated ordinary transaction types with
  Warranty/AMC/CGW claim-ness) into two independent fields: Category is now a plain
  "Transaction Type" with no claim options, and a new job-card-level `claim_type_id`
  (a new Owner-editable `claim_type` master, mirroring `receive_category`) carries the
  claim fact. Picking a Claim Type on a receipt IS "Transfer to Claim" for receipts —
  no separate button, unlike expenses which keep their own manual button since not
  every expense on a claim job is billable to the claim. Renamed the B2B/B2C toggle to
  "Customer Type". V23 migration: creates `claim_type`, seeds it per-org from every
  existing `is_claim=true` receive_category row, adds `job_card.claim_type_id`,
  backfills every existing claim job card (sets claim_type_id, reassigns category_id to
  "Workshop" — there is no record of the actual shop work under the old claim
  categories), and deactivates the old Warranty/AMC/CGW receive_category rows (never
  deleted). Every backend call site that read `receive_category.is_claim` (FM open-claims
  queue, ClaimClose guard, receipt/job-card/customer-history `isClaim`, AI claim
  insights, dashboard outstanding items, expense claim-eligibility, new-org
  provisioning) now reads `job_card.claim_type_id != null` instead. Claim Type shares
  the same edit-lock as Category (frozen once a ClaimClose exists; a change writes a new
  `CLAIM_TYPE_CHANGED` audit event).
  Bug fix: `syncLines()` (NewReceiptPage/NewExpensePage) no longer attempts
  `updateLine`/`deleteLine` on a document that isn't DRAFT/QUERIED — those calls were
  guaranteed to fail once VERIFIED/APPROVED, and doing so let a spurious "settlement
  lines can only be edited…" error mask a header patch (e.g. a Category change) that had
  already succeeded. Adding a brand-new line ("Add Payment"/"Add Expense") stays allowed
  regardless of status.
  Bug fix: `ReceiveDocumentService.addLine()` now reopens a VERIFIED/APPROVED document
  back to SUBMITTED when a new payment is added, with a `SUBMITTED`/`reopenedFrom` audit
  event — a payment nobody has reviewed should never sit under an already-approved
  status. DRAFT/QUERIED/REJECTED/settled/closed-claim documents are unaffected.
  Verified: `mvn test` 174 green (0 failures/errors, 4 pre-existing Docker-only skips),
  `tsc`/`eslint`/`vitest` clean.

- **rev 28 (2026-09-07)** — Full rulebook audit batch (AGENT.md/plan.md compliance).
  Backend: submit/resubmit re-checks the cash-day lock per line before numbering
  (V21 narrows the one-open index past REJECTED; V22 adds a monotonic `line_no_seq`
  so voided line ids are never reused); attachments freeze at Approved/settled and
  honour branch access on upload/list/signed-url/delete, with row freeze on approve;
  job-card reads/patches check branch scope; org delete refuses transactional orgs
  (rev7); web-layer `@PreAuthorize` mirrors service guards on review/receipt/expense/
  cash/job-card/customer/export endpoints; org-scoped user-name lookup; search hits
  and customer history honour the branch filter (picker stays org-wide for dedup).
  Frontend: approved-state attachment freeze, maker-checker action hiding with notes,
  FM load errors replace the fabricated record, FM-only user filter, receivers master
  tab, per-screen help buttons, search branch badges, rev23 copy fix.
  Left as designed: session-filter scoping, LB request-id passthrough, VERIFIED
  attachments. Left for owner decision: FEAT-04 export vs AGENT.md decision #5.
  Verified: `mvn verify` 171 green, `tsc`/`eslint`/`vitest` clean.

- **rev 27 (2026-09-06)** — AI bug-fix pass (findings H1–H5, M1–M9, L2, L6): brief now
  counts real 90+ claim buckets via `AiOpsService` (the old `sub().contains("90+")`
  could never match); doc-lookup honours the branch filter and a miss cites nothing;
  brief activity uses the branch filter; risk is case-insensitive on queue type;
  risk "no bill" counts line-level attachments (one line fetch feeds totals/overrides/
  line-ids); branch scope resolves once per call (was per document); claim insights
  cite one primary number; cash-healthy fallback shows the branch code; masters
  janitor skips fully-inactive pairs; ask() skips aggregates on doc questions.
  Frontend: thread ids survive reloads, one thread per scope, smart-loading reset,
  empty-smart state, receipt/expense risk toggle (with empty state), org-wide label
  on benchmark. Tests added: unknown-doc, branch-filter, critical-count.
  `tsc`/`npm test` green (only the 2 pre-existing FEAT-04 errors); `mvn test` still
  needs CI (no JDK on this box — backend verified by full re-read).

- **rev 26 (2026-09-06)** — AI trust + clarity batch (batch 1): global `Ctrl/⌘+K` +
  topbar "Ask DAMS" entry for Owner/FM (`AppShell`, endpoint roles unchanged);
  shared `useCopy` hook with claim-draft copy buttons in the hub claim watch and
  the FM banner; risk reason tooltips (`RiskDot` title + hub rows); hub header
  with scope / as-of time / "suggestions only" microcopy (+ masters strip note);
  smart search auto-escalates on zero exact hits with an intent label
  ("Smart results · unpaid") and retry fallback (`GlobalSearch`). No backend or
  API changes. `tsc`/`npm test` status unchanged (only the 2 pre-existing FEAT-04
  WIP import errors); `mvn test` still needs CI.

- **rev 25 (2026-09-06)** — Ask DAMS chat upgrade (FEAT-09): multi-turn thread with
  session-only history, starter suggestions, follow-up chips, clickable cited docs,
  per-answer copy + ref id, scope badge, `aria-live` answers (`AskDamsPanel.tsx`,
  additive `autoFocus` on shared `TextInput`); backend doc-lookup intent in
  `AiAssistantService.ask` (names like `OOR-JUL26-R-021` resolve to that document's
  status/lines/total, out-of-scope reads as not found) + new test
  `ask_resolvesNamedDocument_toRealDocumentFacts`. `tsc`/`npm test` status unchanged
  (only the 2 pre-existing FEAT-04 WIP import errors); `mvn test` still needs CI.

- **rev 24 (2026-09-06)** — Owner/Admin AI assistant stage (FEAT-09 → FEAT-21,
  `docs/VALUE_ADDITIONS.md` §3): new read-only `com.dams.ai` module behind
  `GET|POST /api/v1/ai/*` (13 endpoints, see AGENT.md API map) plus `V20__ai_query_log.sql`
  (ask trace rows only — the module's sole write). Deterministic rules over existing
  aggregates/services (`DashboardService`, `OverrideAuditService`, `SearchService`,
  masters/receivers, claim-close discovery mirroring the FM queue) with the LLM kept
  behind the swappable `InsightService` interface, so every endpoint works offline and
  in tests. Guards preserved: JWT `org_id` + `BranchScope` on every method, Owner
  stays read-only, maker-checker untouched, answers cite only real doc numbers.
  Frontend: `api/ai.ts`, `AskDamsPanel`, `AiInsightsSection` hub on the Owner
  dashboard, `AiMastersStrip` on Masters, `AiClaimBanner` + `AiRiskBadge` pills on the
  FM/Accountant queues, smart-search fallback in `GlobalSearch`. Tests:
  `AiAssistantServiceTest`, `AiWatchdogServiceTest`, `AiOpsServiceTest`.
  Verified here: `npm test` green, `tsc --noEmit` clean for all AI files (the 2
  remaining tsc errors are other uncommitted FEAT-04 WIP imports, not this stage);
  `mvn test` needs JDK 21 (this box has only a JRE) — must go green in CI before merge.

- **rev 23 (2026-09-06)** — Removed the **Reject** action from the Accountant and Finance
  Manager review screens **as per instruction from the user**: Query already returns a
  record to the cashier for a fix-and-resubmit, and Reject (a terminal, unrecoverable state)
  was judged unnecessary alongside it. Removed from the UI only, deliberately reversible if
  asked for again later: `ReviewQueuePage.tsx` / `FmQueuePage.tsx` no longer render the
  Reject button and their `box` state is narrowed to `'query' | null`. Left untouched — so
  the action can be restored by re-adding the button alone: the `REJECTED` workflow-status
  value (DB enum, all three document types), `POST /{receipts,expenses,cash-documents}/{id}/reject`
  endpoints, `reviewApi.reject`, and `QueryRejectBox`'s `'reject'` kind. Existing REJECTED
  documents (if any) keep displaying correctly everywhere (badges, My Entries, dashboards) —
  this only stops a reviewer from creating new ones.

- **rev 22 (2026-09-06)** — Fixed a data-loss bug reported by a cashier: reopening an
  already-saved receipt/expense from My Entries, adding a new settlement/expense row, then
  Save Draft / Submit / Resubmit reported success but silently dropped the new row (never
  posted to the server), which also understated the cashier's cash-box position for any
  dropped cash-mode line.
  - **`BUG-05`**: `syncLines` in `NewReceiptPage.tsx` and `NewExpensePage.tsx` matched
    on-screen rows to saved lines by array index, so it only ever called `updateLine` for
    rows that existed when the page loaded — a row added on this visit sat past the end of
    that loop and was never sent via `addLine`; a removed row was never sent via
    `deleteLine` either. Rewrote both to track each row's real `lineNo` (`null` for a new,
    unsaved row) and reconcile by that id: `addLine` for `lineNo == null` rows with a valid
    amount/mode, `updateLine` for changed existing rows, `deleteLine` for existing lineNos no
    longer present. No backend or API changes — `addLine`/`deleteLine` already existed and
    were already correct (only "Add Payment" used them before). Audited `CashPage.tsx` /
    `CashDocumentService.java` / `DrawerService.java` for the same class of bug: not present —
    each cash movement is a single-field document edited via one `PATCH`, no per-line array
    to desync.

- **rev 21 (2026-09-05)** — Deep codebase bug audit and surgical fixes under AGENT CORE RULES
  (100% full-file audit, 366 files, 3 passes).
  - **`BUG-01`**: Fixed reverse-proxy upstream port mismatch in `deploy/nginx-dams.conf`
    (`8081` → `8083` frontend, `8080` → `8082` backend) and aligned `docs/deployment-guide.md`
    architecture diagram to match `compose.prod.yml`, `DEPLOYMENT.md`, and `AGENT.md`.
  - **`BUG-02`**: Fixed dashboard outstanding classification in `DashboardService.java`:
    excluded open claims (`cat.isClaim()`) from the standard job-card attention items loop so
    they are correctly surfaced only as `CLAIM` attention items; deduplicated open claims across
    multiple approved receipts using a visited job card tracking set.
  - **`BUG-03`**: Fixed receipt creation reusing rejected documents in `ReceiveDocumentService.java`
    and `ReceiveDocumentRepository.java`: added
    `findByOrgIdAndJobCardIdAndSettledFalseAndWorkflowStatusNot(..., WorkflowStatus.REJECTED)`
    so that when a previous receipt document for a job card is `REJECTED`, creating a receipt
    opens a clean new draft instead of appending lines or resurrecting the terminal rejected document.
  - **`BUG-04`**: Fixed FM "recently closed claims" queue in `ReviewService.recentlyClosedClaims`:
    resolve the real receive-document id and `documentNo` for each closed claim (batch
    `findByOrgIdAndJobCardIdInOrderByCreatedAtDesc`, latest doc per job card) instead of emitting
    a synthetic `code-JC-<id>` ref and the job-card id as the item id.
  - Frontend surgical fixes carried in with the responsive pass: draft submit vs save-draft split
    on New Receipt / New Expense (`submitDraft` validates and posts, never double-creates a
    document); loaded-line sync guard so editing a queried draft no longer clobbers unedited lines;
    `frozen` prop respected on rejected docs in Cashier Home and on New Receipt; `GlobalSearch`
    nested-modal Escape clash fixed and a clear button added.
  - **Responsive overhaul** — every cashier / owner / accountant / FM / auth / shell screen made
    mobile-usable: `AppShell` mobile nav drawer, fluid container padding, custom breakpoints and
    purple tokens in `tailwind.config.ts`, touch-target sizing, horizontal table scroll wrappers,
    master–detail responsive toggles on the review and FM queues, `HelpDrawer` mobile drill-down.
    Styling only — no logic or API changes. See `docs/RESPONSIVE_OVERHAUL_PLAN.md`.
  - `frontend/.dockerignore` no longer excludes `src/help/**/*.md`, so in-app help articles ship
    in the frontend image.
  - Full test suite green (129 backend tests, frontend lint & build 0 errors).

- **rev 20 (2026-09-03)** — Query-fan-out fixes after the owner reported 20–40s per entry
  from a local (India) dev machine. **Root cause proven by trace, not guessed**: not Neon
  latency per se — the app fires many small sequential queries per request, and each
  India→Singapore round-trip is ~80–100ms (vs ~2–5ms on the same-region Singapore VPS).
  Fixed:
  - **`BranchService.list`** N+1: was `count(app_user)` + `count(user_branch_access)` **per
    branch** (2×N queries); now two `GROUP BY branch_id` queries for the whole list.
    `GET /branches` 2.26s → **0.33s** locally. New repo methods
    `AppUserRepository.countByHomeBranchGrouped`, `UserBranchAccessRepository.countByBranchIdGrouped`.
  - **`ReceiveDocumentService` read model**: `toLineDtos` per-line attachment count → one
    grouped `AttachmentRepository.countByParentIdIn`; `assemble` reuses the already-loaded
    `claimClose` for the pending calc (`PendingAmountCalculator.forJobCard(jc, hasClaimClose)`);
    `createdByName` via a `select u.name` projection (`AppUserRepository.findNameById`) instead
    of loading the whole `AppUser` + its org join.
  - **HikariCP**: fixed-size pool (`minimum-idle = maximum-pool-size = 8`), `keepalive-time`
    60s, `max-lifetime` 25 min — stop discarding warm connections and re-paying the ~0.5–2.4s
    Neon connect on the next click. (Stale-pool request cost was 2.26s vs 0.65s on a fresh
    pool.)
  - **Still ~3s per `POST /receipts` locally** — the create path is ~30 sequential
    round-trips (single-row `findByIdAndOrgId` lookups + `IDENTITY`-id inserts that can't
    batch). On the Singapore VPS that's ~30 × ~3ms ≈ 90ms. Cutting it further needs
    `SEQUENCE` ids (Flyway migration) + grouped projection reads in `assemble` — deferred as
    an explicit opt-in.
  - 128 backend tests green; response bodies verified unchanged.


- **rev 19 (2026-09-02)** — Demo seed as a repeatable script, not a Flyway migration (V20
  stays dropped). `scripts/seed-demo.mjs` — Node, zero-dep, drives the real API as
  owner → cashier → accountant → finance manager so every derived value (document numbers,
  pending amounts, drawer, audit, dashboard) is computed by the app. **Option A**: additive
  to the existing org (`OORIBA MOTORS DEMO`, id 1), all rows name-prefixed `DEMO-`, guarded
  against a double run.
  - Seeded: 24 customers (8/branch × OOJ/OOB/OOR), 30 vehicles, 36 job cards, 33 receipts
    (17 approved · 3 verified · 3 submitted · 3 queried · 1 rejected · 3 draft · 6 claim
    receipts closed), 15 expenses (over-limit, transfer-to-claim, closed), 12 cash docs,
    3 day-closes. Created 2 branch cashiers (`cashier.ooj@` / `cashier.oob@jjmotors.demo`,
    pw `Demo@12345`) and widened the accountant to all 3 branches.
  - `cash/opening` needs the accountant role (cashier gets 403) — set for OOJ/OOB after.
  - **`SEED_TOPUP=1`** mode: the main batch dates transactions 2–10 days back, which on a
    machine clock early in a month all land in the previous month → dashboard MTD reads ₹0.
    Top-up adds ~12 receipts / 3 expenses / 3 cash on existing `DEMO-` customers dated the
    last 2 days, all walked to APPROVED, so MTD populates (₹1.43L collections after).
  - Env overrides for every login; defaults are the V5 demo passwords. Neon MCP was down
    this session so the DB was inspected via the running backend's API instead.


- **rev 19 (2026-08-31)** — `scripts/seed-demo.mjs` — the V20 demo seed, done as a
  **one-shot API-driven Node script** instead of a Flyway migration (owner's call: a single
  careful script, not field-by-field SQL). Additive to the existing org (Option A), every
  name prefixed `DEMO-`, aborts if `DEMO-` data already present (`SEED_FORCE=1` to add
  another batch). Drives the real endpoints as owner → per-branch cashier → accountant → FM,
  so document numbers, pending amounts, drawer positions, the audit trail and dashboard
  aggregates are all app-computed. Creates ~8 customers/branch (+ vehicles, job cards),
  ~30 receipts across every workflow state, 2 closed claims (one short-settled → Override
  Audit row), ~15 expenses (over-limit + transfer-to-claim), ~15 cash docs + a day-close per
  branch, dated across the last ~12 days so the current-month dashboard populates. Auto-
  creates a cashier for each non-Rayagada branch (`cashier.<code>@jjmotors.demo` / `Demo@12345`)
  since V5 only seeds the OOR cashier. Zero deps, Node 18+. Run with the backend up:
  `node scripts/seed-demo.mjs`. **V20 stays struck-through** — this is a repeatable script,
  not a migration.

- **rev 18 (2026-08-31)** — Global search for reviewers + owner, and killed the number-input
  wheel-scroll. Frontend only — `/api/v1/search` and `/api/v1/customers/{id}/history` are
  already open to all roles and search is already branch-scoped per role.
  - `frontend/src/shared/GlobalSearch.tsx`: a **fixed-width (340px) box on the page-title
    row, right-aligned** (owner asked for it beside the title, not a full-width line and not
    in the navy topbar). Same debounced `searchApi.query` the cashier uses; results dropdown
    anchored to the box's right edge; picking a hit opens a **read-only** customer drawer
    (shared `Modal`, new optional `maxWidth` prop → 720) with totals / job cards / payment
    timeline + a per-job-card "View documents" button (`ViewReceiptsModal`). No create / pay
    actions. Wired into `ReviewQueuePage`, `FmQueuePage`, and the owner `DashboardPage`
    (title rows restructured to `space-between` flex). Cashier home untouched.
  - `main.tsx`: a global `wheel` listener blurs any focused `<input type=number>` on scroll,
    so trackpad/mouse-wheel no longer nudges amounts. `globals.css`: number inputs also lose
    their spinner arrows.

- **rev 17 (2026-08-31)** — CI/CD deploy pipeline (no app code change). Owner chose:
  auto-deploy on push to `main`, health-check with automatic rollback to the previous GHCR
  image, nginx + certbot on the VPS, single domain with `/api` proxied, private GHCR images.
  - `ci.yml`: `images` job now passes `VITE_API_URL` (a repo **variable**) as the frontend
    build-arg; the `deploy` placeholder is now a real job — scp `compose.prod.yml`, ssh in,
    `docker compose pull && up -d` at `sha-<commit>`, poll `/actuator/health` + frontend `/`
    for ~90s, and on failure re-launch the previously-running `sha-` tag and fail the run.
    `concurrency: deploy-production` serialises overlapping merges.
  - New `compose.prod.yml` (GHCR `image:` refs with `${DAMS_TAG:-latest}`, `env_file: .env`,
    localhost-only ports, healthchecks), `deploy/dams.env.example` (VPS `/opt/dams/.env`
    template incl. `IMAGE_PREFIX` + R2), `deploy/nginx-dams.conf`, `deploy/bootstrap-vps.sh`
    (one-time: docker + `deploy` user + nginx/certbot + server block), `docs/deployment-guide.md`
    (both paths — automated GitHub Actions **and** manual SFTP: 2A images-from-GHCR, 2B
    jar + static under systemd, 2C registry-free tarball — plus secret table, rollback, ops).
  - GitHub **secrets**: `DEPLOY_SSH_KEY` (dedicated ed25519), `DEPLOY_HOST`, `DEPLOY_USER`,
    `DEPLOY_KNOWN_HOSTS`. GitHub **variables**: `VITE_API_URL`, `DEPLOY_PATH`, `DEPLOY_PORT`.
    Neon/JWT/R2 stay only in the VPS `.env`. `compose.prod.yml config` renders clean.

- **rev 16 (2026-08-31)** — UI polish pass + Help Center rewrite (frontend only, no
  backend, no migration). Owner asked for a friendlier, more polished feel and flagged the
  Help drawer opening wrong / reading thin.
  - **Motion foundation** in `styles/globals.css`: motion tokens (`--dur*`, `--ease`),
    keyframes (fade / slide-up / slide-in-right / scale-in / notice / route / toast /
    spin / shimmer + the `-out` pair), and interaction polish **scoped under `.dams-app`**
    (added to the `AppShell` root) — button hover-brightness + active-press, real
    `:focus-visible` outlines, a soft focus ring on text fields, topbar-nav hover on
    inactive links, quiet table-row hover. `prefers-reduced-motion` guard neutralises all
    of it.
  - **Component entrances**: `ui.tsx` `Modal` (backdrop fade + panel slide-up, now on
    `--shadow-lift`); `AccountMenu` dropdown scale-in; `AppShell` wraps `<Routes>` in a
    `key={location.pathname}` `.dams-route-fade` div so each screen fades in on arrival
    (keyed on path only — an in-place `?editDoc=` replace doesn't re-fire).
  - **Skeletons / spinners**: new `Skeleton` / `SkeletonRows` / `Spinner` exports in
    `ui.tsx` (`.dams-skeleton` shimmer, `.dams-spinner` ring). Every bare `Loading…` swapped
    for a shaped skeleton — Dashboard, both review queues (list + detail), My Entries,
    Cash, Override Audit, Organizations, Cashier home + history, ViewReceiptsModal. Submit /
    Resubmit / Upload buttons show `<Spinner/> …ing…` while busy. `ErrorBanner` + the
    `notice` / `flash` banners animate in (`.dams-anim-notice` / `.dams-anim-toast`).
  - **Help drawer layout fix** (`HelpDrawer.tsx` + `.dams-help-body`): panel
    `overflow:hidden`, both panes `min-width/min-height:0` with their own scroll, responsive
    width (`min(760px,100%)`, nav `clamp(180px,32%,240px)`), slide-in / slide-out with a
    brief post-close mount, and `pre` / a `table` wrapper get `overflow-x:auto` so wide
    content scrolls instead of shoving the article off-screen (the "cut off" bug).
  - **Help content rewrite**: all 19 task articles rewritten in a fuller, plain-language
    voice (what/when → steps with the *why* → what happens next / common mistakes); stale
    lines fixed (e.g. cashier *finding-a-customer* "next release"). New **"Your role in
    DAMS"** orientation article per role (money lifecycle receipt → review → approval →
    claim close), added as the first manifest entry for every role.
  - **Follow-up fixes (same rev):**
    - **Settings page** rebuilt: a read-only account summary card at the top, then each
      setting as a click-to-expand "menu item" (`Collapsible`) — Change password collapsed
      by default, Organization open for the owner. Was two always-expanded cards on a
      narrow column.
    - **Documents panel** on New Receipt / New Expense: `DAMS-Receive-ID` /
      `DAMS-Expenses-ID` stays as the last row of the right header column. The **Documents**
      control (plain — no box) now renders **inside that right column, directly below the ID
      field**, filling the whitespace the shorter right column used to leave. (Iterations:
      full-width row → reverted; boxed full-width block → reverted; final = compact, in-column
      under the ID, per owner's screenshot markup.)
  - Frontend `lint` / `build` / `vitest` green.

- **rev 15 (2026-08-30)** — Stages 8.5 / 9 / 10 / 11 built; V20 demo seed dropped;
  API-performance pass.
  - **Stage 8.5 (Cash review)** and **Stage 9 (Owner dashboard)** built and running against
    Neon (all 125 backend tests green). No migration.
  - **Stage 10 (Super Admin panel)** — `OrganizationsPage` reworked onto the shared
    `shell/ui` primitives: `ErrorBanner`, created-date + cashier-access columns, `Badge`
    status, a type-name-to-confirm **delete modal** (was `window.prompt`), "Copied ✓"
    feedback, per-row busy guards. No new backend — Stage 1 admin endpoints already cover it.
  - **Stage 11 (Help Center)** — framework only (no backend, no migration):
    `help/manifest.ts` (role → ordered articles + `import.meta.glob` bundling every
    `help/<role>/*.md` as raw text), `help/HelpDrawer.tsx` (right-side slide-over: search +
    role TOC + `react-markdown`/`remark-gfm` renderer), `.dams-help-body` typography in
    `globals.css`, a **? Help** button wired into the shell header. All 19 stubs from
    Stages 2–10 are wired; the missing `super-admin/onboarding-an-organization.md` was
    written. **Decision (owner, rev 15): Help stays text-only — no screenshots.** Also not
    done: per-screen contextual `?` deep-links (deferred).
  - **V20 demo seed — dropped.** Owner asked to skip it. Testers add their own data; the
    dashboard windows to the current month so it reads near-zero until they do.
  - **Default masters on org creation.** `MasterProvisioningService` seeds a new org, in
    `AdminOrgService.createOrganization`'s transaction, with the same master catalogue the
    demo dealership ships with (11 receive categories, 7 receive statuses, 7 settlement
    modes, 4 expense categories + 13 sub-categories, 3 expense modes, 6 expense statuses, 6
    banks) — flags included (`is_cash`, `is_claim`, `triggers_claim`). A freshly-onboarded
    Owner now has working dropdowns on day one instead of empty ones. Verified end-to-end
    on Neon (create → 57 master rows → delete).
  - **Bug fix — org purge FK order.** `MastersService.purgeOrg` deleted `expense_category`
    before its `expense_sub_category` children → `DELETE /admin/organizations/{id}` failed
    with a 409 FK violation for any org that had sub-categories (latent: only the
    never-deleted demo org had them before). Now deletes sub-categories first.
    `MastersServicePurgeTest` guards the order.
  - **Auto-docs confirmed live** — springdoc-openapi, `GET /api-docs` (74 paths),
    `/swagger-ui.html`. Added `OpenApiConfig` (the `bearerAuth` scheme every controller
    references was never defined, so Swagger's Authorize button had no field) + real API
    title; `springdoc.swagger-ui.persist-authorization: true`; `local` profile issues a
    30-day JWT so Swagger / the app don't log you out mid-session.
  - **Attachments UI (New Receipt + New Expense).** `AttachmentsPanel` — a "Documents"
    section under DAMS-Receive-ID, always visible. Multi-file pick; each file tagged to the
    whole document ("top level") or one settlement/expense line ("sub-transaction") via a
    per-file dropdown; 10 MB/file, PDF or image (mirrors the backend). On a not-yet-saved
    form the first upload calls `ensureDraft()` (saves the draft in place, no navigation)
    so there's an id to attach to. List shows each doc with its tag, a **View** (signed
    URL, new tab) and **Remove**. Frozen (settled/closed/rejected) → read-only. Backend
    (`ReceiveDocumentController` / `ExpenseDocumentController` upload endpoints,
    `AttachmentService`, `receiptsApi`/`expensesApi` client methods) already existed —
    this is the missing UI. Verified end-to-end via the API (upload doc + line, list,
    signed-URL fetch 200, delete).
  - **Bug fix — signed attachment URL port.** `LocalFilesystemStorageService` built the
    `/attachments/raw` link from `dams.app.base-url` with a hardcoded `:5173`→`:8080`
    rewrite; the `APP_BASE_URL` → `:2314` change broke it (link pointed at the frontend).
    Now uses a dedicated `dams.storage.local.public-base-url` (default `http://localhost:8080`).
  - **`dams.bat`** at repo root — kills ports 8080/2314, loads `.env`, launches backend
    (`:8080`) and frontend (`:2314`, `--strictPort`) each in its own window. `.env`
    `CORS_ALLOWED_ORIGINS` now lists both `:5173` and `:2314`; `APP_BASE_URL` → `:2314`.
    R2 storage keys (`DAMS_STORAGE_PROVIDER` + `R2_*`) added to `.env` / `.env.example`,
    empty — flip `DAMS_STORAGE_PROVIDER=r2` and fill them to switch attachment storage.
  - **API-performance pass (no schema change, Neon stays).** The Owner dashboard was firing
    ~95 DB round-trips (drawer position recomputed per branch ~6×; one pending-review count
    per branch per doc type); now ~25. Measured against Neon `ap-southeast-1`:
    `/dashboard/summary` 8.0 s → 2.0 s, `/dashboard/outstanding` 3.5 s → 0.7 s,
    `/my-entries` 2.9 s → ~1.0 s, `/review/fm/receipts` 2.2 s → 1.4 s.
    - `DrawerService.computedPositions(orgId, branchIds, date)` — one batched roll-up for
      all branches (2 mode lookups + 4 group-by-branch sums + openings) instead of ~8
      queries each.
    - `DashboardService.summary` / `outstanding` — batch-load branches, job cards,
      customers, vehicles, categories, and grouped pending-review / last-close maps once;
      new `countPendingReviewByBranch`, `sumAmountByJobCard`, `sumCashModeByBranchForDate`,
      `sumByBranchForDateAndDirection` repo queries; `PendingAmountCalculator.forJobCards`
      (batch, 2 queries).
    - `MyEntriesService` + `ReviewService` queues — per-id lookup loops replaced with
      `…IdIn` batch queries and full reference maps.
    - `application.yml` — HikariCP pool sizing + keepalive, Hibernate
      `default_batch_fetch_size` / `jdbc.batch_size` / autocommit-off.
  - **Frontend robustness.** `ErrorBanner` now `scrollIntoView`s when a message appears, so
    a failed Submit at the bottom of a long form no longer looks like a dead button. Nav
    audit re-run — all in-app `navigate()` targets are `/app`-prefixed (the earlier bounce
    to `/login` is gone).

- **rev 14 (2026-08-30)** — Stage 8 (FM approval, claim closing, Override Audit) built +
  verified on Neon.
  - **V19** — `audit_event.branch_id` (nullable, FK), backfilled from each row's document
    (receive / expense / cash / job card), + a `(org_id, event_type, created_at DESC)`
    index. `AuditService` gains a branch-aware overload; **review and claim-close events
    set it**, older maker-side events (CREATED / SUBMITTED / LINE_ADDED / SETTLED) stay
    NULL until a later stage wires them — the backfill covers history.
  - **FM approval** lives in `com.dams.review`: `ReviewGuard.requireFinanceManager`;
    `ReviewService.approve{Receipt,Expense}` (VERIFIED → APPROVED); the existing
    `query`/`reject` now **dispatch on role** — Accountant acts from SUBMITTED, FM from
    VERIFIED, both land on QUERIED / REJECTED (one endpoint each, `POST
    /{receipts,expenses}/{id}/query` · `/reject` · `/approve`). FM queue:
    `GET /api/v1/review/fm/{receipts,expenses}` → `{ awaitingApproval, openClaims,
    recentlyClosed }` (last two receipts-only).
  - **Claim close** — `ClaimCloseService` + `POST /api/v1/job-cards/{id}/close-claim`
    `{finalAmount, reason?}`. FM-only; category must be a claim category; no existing
    ClaimClose; **every non-REJECTED receive document on the job card must be APPROVED**
    (409 otherwise). One transaction writes the immutable `claim_close` row **and** flips
    `settled = true` on every open receive document (freezing their receipts), audits
    SETTLED per doc + CLOSED on the job card. `overridden = finalAmount ≠ Σ lines`; reason
    required when overridden. Post-close locks (already wired Stage 4, now covered by
    tests): `PATCH /job-cards` category/status → 409, `POST /receipts` → 409,
    `pending_amount` = 0.
  - **Decisions (confirmed):** FM query/reject → **QUERIED** (back to the cashier), not the
    mockup's SUBMITTED. close-claim needs all receive docs **APPROVED**. FM maker-checker
    is against `created_by` / `last_modified_by` only (role separation already guarantees
    three people).
  - **Override Audit** — `GET /api/v1/override-audit?userId=&branchId=&from=&to=` (OWNER +
    FM). One feed merging the Accountant's line overrides (`OVERRIDE` audit rows) **and**
    the FM's claim-close overrides (`claim_close.overridden` — `kind: "claim"`,
    `amountBefore` = Σ received, `amountAfter` = final amount). Dates default to the last 90
    days, resolved in the org timezone.
  - `JobCardResponse` + `ReceiveDocumentResponse` gain `claimOverridden` /
    `claimOverrideReason` (+ `claimClosedByName` / `claimClosedAt` on the job card) for the
    "Overridden · Final" summary.
  - Frontend: `review/reviewShared.tsx` (extracted `RecordCard` / `QueryRejectBox` so the
    Accountant and FM pages share the record view); `finance/FmQueuePage.tsx` (FM home —
    three-section queue, Approve / Query / Reject, Close-claim modal with live override
    detection, closed-claim summary); `overrideaudit/OverrideAuditPage.tsx`
    (`/override-audit`, nav for OWNER + FM — filter by date / branch / user, merged table).
    `api/review.ts` (+`approve`, `fmQueue`), `api/overrideAudit.ts`, `api/jobCards.ts`
    (+`closeClaim`). *Known gap:* the user filter's dropdown is Owner-only (`GET /users` is
    OWNER-gated); FM filters by date + branch.
  - Help stubs: `finance-manager/approving-entries.md`, `closing-a-claim.md`,
    `override-audit.md`.
  - Tests: backend **118 pass / 2 skipped** (`ReviewGuardTest` +2, `ReviewServiceTest`
    reworked to 19 incl. FM cases, `ClaimCloseServiceTest` ×7, `OverrideAuditServiceTest`
    ×2). Frontend tsc · lint · vitest · build green.

- **rev 13 (2026-08-30)** — Stage 7 (Accountant review queue) built + verified on Neon.
  **No migration** — the line override columns (V11/V14), the workflow-status and
  `audit_event.event_type` CHECKs, and the `(org_id, branch_id, workflow_status)` queue
  indexes were all provisioned in earlier stages.
  - New `com.dams.review` package — `ReviewGuard` (ACCOUNTANT only, branch in scope,
    maker-checker: actor ≠ `created_by` and ≠ `last_modified_by`), `ReviewService`
    (verify / query / reject / line-override on SUBMITTED receipts and expenses; explicit
    expense `close`), `ReviewController`.
  - **Review actions never touch `last_modified_by`** — it tracks the maker's last edit, so
    one accountant may override a line and still verify the same document (matches
    `review-close.html`). The override trail is the line's own `original_amount` /
    `overridden_by` / `overridden_at` columns plus an `OVERRIDE` audit row (detail carries
    `amountBefore/After`, and for expenses `overLimitBefore/After` + a human summary).
  - **`closeExpense`**: allowed from VERIFIED or APPROVED — **but an over-limit expense
    requires APPROVED** (FM sign-off), so it cannot be closed until Stage 8 ships the FM
    approve step. Intended. Ordinary expenses still close from VERIFIED.
  - **`overrideExpenseLine` recomputes `over_limit`** via the same
    `ExpenseDocumentService.recomputeOverLimit` the cashier-side edits use (made public);
    `overrideReceiptLine` re-runs auto-settle via a new `ReceiveDocumentService.refreshSettlement`.
  - **Detail GET is now branch-scoped for every role** (`ReceiveDocumentService.get` /
    `ExpenseDocumentService.get` → `BranchScope.canSeeBranch`): a cashier sees only their
    home branch (org-wide with the multi-branch toggle), an accountant their assigned
    branches, FM / Owner everything. Previously any signed-in org user could GET any
    document by id.
  - **`history` on both document responses** — an oldest-first list of humanised audit
    events (`DocumentHistoryService`), driving the review pane's History card and the
    cashier's "Query from the accountant" banner on a queried entry.
  - Mockup deviations (flagged, built per AGENT.md): expense-close exists though
    `review-close.html` has no UI for it; query sets status to **QUERIED** (not the
    mockup's `SUBMITTED`) to match the Stage-4/6 resubmit loop; no Accountant/FM role
    toggle; the mockup's "Date of Inception" header field stays dropped (rev 10).
  - Frontend: `accountant/ReviewQueuePage.tsx` (`/`, Accountant home + "Review Queue" nav)
    — two-pane queue + overview + record detail with inline override / query / reject
    boxes; `api/review.ts`. Query-note banner added to New Receipt / New Expense.
  - Help stubs: `accountant/reviewing-the-queue.md`, `overriding-an-amount.md`,
    `closing-an-expense.md`.
  - Tests: backend 102 pass / 2 skipped (`ReviewGuardTest` ×6, `ReviewServiceTest` ×14).
    Frontend tsc · lint · vitest · build green.

- **rev 12 (2026-08-30)** — Frontend date-display consistency (no backend / migration
  change). All dates render identically for every viewer regardless of their machine's
  timezone or locale:
  - Four helpers in `frontend/src/shell/ui.tsx` — `fmtDate` (`7 August 2026`),
    `fmtDateShort` (`7 Aug 2026`), `fmtDateTime` (`7 August 2026, 3:12 pm IST` — instants
    converted to Asia/Kolkata), `istToday` (`yyyy-mm-dd` for India, for form defaults and
    `max=` guards).
  - Calendar dates are formatted from the ISO string's parts, never via `new Date(str)`
    (which parses as UTC midnight and slips a day for viewers west of UTC).
  - Storage and the wire format stay ISO; `<input type="date">` stays native.
  - Call sites moved off `new Date().toISOString().slice(0,10)` (was UTC "today", wrong
    for a cashier working the 00:00–05:30 IST window or overseas): New Receipt / New
    Expense line defaults, Add Payment, Cash page `todayStr`. Prose dates now via helper:
    Cash close-day modal, cashier-home payment timeline.

- **rev 11 (2026-08-30)** — Stage 6 (Cash document + day close) built + verified on Neon:
  - **`CashWorkflowStatus` is the full six** — DRAFT / SUBMITTED / VERIFIED / APPROVED /
    QUERIED / REJECTED, matching Receipt and Expense (plan.md's earlier 4-value note is
    superseded — there was no reason cash lacked a correction path). Cashier `resubmit`
    (QUERIED → SUBMITTED) and header edit while DRAFT / QUERIED are wired.
  - **`is_cash` flag on `settlement_mode` + `expense_mode`** (V16, back-filled): the drawer
    math asks the mode, never matches its name. Seeded true for **Cash** + **Adv-Cash**
    (settlement) and **Cash** (expense).
  - **`cash_document`** — one IN-from-bank / OUT-to-bank movement, single amount, no
    sub-lines, no customer/vehicle/job-card. `{branch}-{MONKEY}-C-{seq}` on submit
    (`DocType.C`, gap-free). No branch field — posts under the cashier's home branch
    (`CashPostingGuard`).
  - **Drawer position** (`DrawerService`, the one implementation): `opening + cash-mode
    receipts + cash IN − cash-mode expenses − cash OUT` for a branch/date (Asia/Kolkata).
    Counts every non-DRAFT, non-REJECTED contributor — the cash is physically in the drawer
    regardless of review state; REJECTED is the one exclusion (returned / never received),
    stated as a code comment. Opening chain: latest `cash_day_close.counted_amount` before
    the date → else the Accountant's one-time `branch_cash_opening` → else 0 with
    `openingSet = false`.
  - **`cash_day_close`** — counted amount, auto `variance = counted − computed`,
    `variance_remark` mandatory when non-zero, future dates and re-closing refused. Its
    existence locks the `(branch, date)`.
  - **Lock widened (this was a real gap).** A close doesn't only block new `cash_document`
    rows — a new `CashDateLock` (depends only on `CashDayCloseRepository`, no service cycle:
    `DrawerService` reads receive/expense *repos*, and those services read `CashDateLock`)
    is consulted by `ReceiveDocumentService` and `ExpenseDocumentService`: any **cash-mode**
    settlement or expense line dated on/before the branch's latest close — added, edited, or
    deleted — is refused (409). Non-cash lines on a closed date are still fine.
  - **`branch_cash_opening`** — ACCOUNTANT only, one per branch ever, for a branch within
    their access.
  - **My Entries** now merges receipts + expenses + **cash** (`kind = "CASH"`, "Cash IN /
    OUT from bank"); a queried cash movement opens at `/cash?editDoc=` for fix-and-resubmit.
  - `audit_event` CHECK unchanged (CLOSED covers the day-close; CREATED / SUBMITTED cover
    movements). `OrganizationPurgeService` extended (cash documents / closes / openings).
  - Frontend: `CashPage` (`/cash`, `Cash` in the cashier nav + a home quick-card) — drawer
    breakdown card, movements table, Cash In / Cash Out modal, Close Day modal (live
    variance, conditional remark), `?editDoc=` fix-and-resubmit. Built from AGENT.md — no
    HTML mockup for this screen.
- **rev 10 (2026-08-30)** — Stage 5 (Expense document) built + verified on Neon:
  - **Three master-flag gaps in plan.md, folded in as V13** (flag columns, not name matching —
    AGENT.md "nothing hard-coded"): `expense_mode` gains `requires_bank` / `requires_ref`
    (the same flags `settlement_mode` already had — the expense form asks the mode, never
    matches its name); `expense_business_status` gains `triggers_claim`, marking the one
    status ("Transfer to Claim") the service keys on. Demo rows back-filled.
  - **`date_of_inception` dropped** — same call as Stage 4's "Date of Entry": each line has
    its own `transaction_date`, `created_at` covers "when entered". Not in the schema.
  - **`POST /api/v1/expenses`** — receiver by `receiverId` OR inline `receiverName` (deduped
    on name, like Customer); optional `jobCardId`; `lines[]`; optional `submit`. **No branch
    field** — posts under the cashier's home branch. `ExpensePostingGuard` mirrors the
    receive-side cross-branch block (409 naming both branches); when a `jobCardId` is given it
    must be in the cashier's home branch.
  - **New Expense always creates a fresh document** — no one-open-doc invariant (that exists
    on the receive side only to keep Pending Amount unambiguous; expenses aggregate toward
    nothing).
  - **`over_limit`** — stored on the document, recomputed on every line change: true when any
    line's amount exceeds its sub-category `limit_amount`. Flags, never blocks. Per-line
    `overLimit` is also in the response for the row warning.
  - **Lines stay addable until CLOSED** — Add Expense (`POST /expenses/{id}/lines`) is refused
    only once the document is CLOSED (Accountant, Stage 7) or REJECTED. `ExpenseWorkflowStatus`
    carries the extra `CLOSED` value.
  - **Transfer to Claim** (`POST /expenses/{id}/transfer-to-claim`, and the plain create/patch
    path) — allowed only when the expense sits on a job card whose category is a claim category
    (`receive_category.is_claim`); else 400. Sets the business status to the `triggers_claim`
    row; audited as a new `TRANSFERRED_TO_CLAIM` event (audit CHECK extended in V14).
  - **Doc numbers** — `{branchCode}-{MONKEY}-E-{seq:03d}` (`OOR-AUG26-E-001`), same gap-free
    machinery and on-submit-only timing as the receive side; line ids `{docNo}-L{n}`.
  - **My Entries now merges receipts + expenses** — `MyEntryResponse.kind` is `RECEIPT` |
    `EXPENSE`, sorted newest-first across both; `overLimit` flag for expenses. Seed has an
    over-limit expense (E-002), an unnumbered draft, a CLOSED one, and one at "Transfer to
    Claim" (E-001, on the Kalaivani AMC job card).
  - **Universal search now matches `document_no`** (receive + expense), branch-scoped,
    resolved to the job card's customer — the plan.md cross-cutting search spec listed it but
    Stage 4 hadn't wired it. A standalone overhead expense (no job card) has no customer, so
    its number surfaces via the Accountant queue (Stage 7), not here.
  - `AttachmentService` handles `EXPENSE_DOCUMENT` / `EXPENSE_LINE` parents (freeze on
    close/approve, Stage 7). `OrganizationPurgeService` extended (expense lines / docs).
  - Frontend: `NewExpensePage` (`/new-expense`, incl. `?customerId=` / `?jobCardId=` prefill
    and `?editDoc=` resubmit mode), category→sub-category cascade, per-line limit warnings,
    Transfer to Claim button; `MyEntriesPage` shows both kinds; Cashier home "New Expense"
    (quick-action + history card) wired.
- **rev 9 (2026-08-30)** — Stage 4 (Receive document) built + verified on Neon:
  - **B2B / GST restored.** The Receive Entry mockup's B2C/B2B toggle + mandatory GST# was
    dropped in the Stage 4 plan as "mockup embellishment" — that was wrong, it's a real
    client requirement. `job_card` gains `is_b2b` / `gst_no` (V10, a new migration — V8 is
    untouched); `gst_no` is required when `is_b2b` (enforced in `JobCardService`, both create
    and PATCH, so the message names the field).
  - **`POST /api/v1/receipts` is one combined endpoint** — `jobCardId` OR inline job-card
    fields, + `lines[]`, + optional `submit`. It has **no branch field**; the document always
    posts under the job card's branch (a cashier's is forced to their home branch).
  - **Cross-branch write block.** Every receive-document write requires `role == CASHIER` and
    `jobCard.branchId == cashier.homeBranchId` — otherwise 409 naming both branches. Holds
    even with `multi_branch_cashier_access` ON (that only widens search/visibility — the
    routing question stays TBD in AGENT.md). `ReceivePaymentGuard` owns this + the
    `canRecordPayment` UI hint on `JobCardResponse` / history / (search shows real
    `totalOutstanding`).
  - **Doc numbering** — `{branchCode}-{MONKEY}-R-{seq:03d}` (e.g. `OOR-AUG26-R-001`), assigned
    **on submit only** (drafts stay unnumbered — the mockup's on-save numbering was a
    prototype shortcut). Gap-free via `INSERT … ON CONFLICT … DO UPDATE … RETURNING` inside
    the submit txn. Line ids `{docNo}-L{n}` stamped at submit / on Add Payment to a numbered
    doc; never reused (deleted lines are not renumbered).
  - **"Date of Entry" header field dropped** — superseded by per-line `transaction_date`;
    `created_at` covers "when entered".
  - Receive category seed already matched the mockup's 11 values (V5) — no migration needed.
  - **Pending / settle.** `PendingAmountCalculator` is the one implementation: `invoice − Σ
    lines across the job card's non-REJECTED receive docs`, 0 when no invoice, 0 when a
    `ClaimClose` exists (incl. shortfall). At pending 0 (invoice present, no claim) the open
    doc auto-settles with a SYSTEM `SETTLED` audit event and its attachments freeze. The
    claim-close-forces-settled path stays Stage 8; `JobCardService.hasClaimClose` is now real.
  - **Attachments.** `StorageService` interface + two backends, chosen by
    `dams.storage.provider`: `local` (default) — `LocalFilesystemStorageService`, real disk
    store, HMAC-signed 10-min URL served from `/api/v1/attachments/raw` (permit-all — the
    signature is the auth); `r2` — `R2StorageService` over the AWS S3 v2 SDK
    (url-connection-client, Netty/Apache excluded), presigned GET URLs, config via
    `R2_ENDPOINT` / `R2_ACCESS_KEY_ID` / `R2_SECRET_ACCESS_KEY` / `R2_BUCKET`. R2/S3 types
    stay inside that one class.
  - **My Entries** — `GET /api/v1/my-entries`, the caller's own receive docs newest-first with
    `today` / `queried` flags. Seed includes a QUERIED doc (Suresh, R-013) so fix-and-resubmit
    is demoable without Stage 7.
  - Frontend: New Receipt page (`/new-receipt`), Add Payment modal, View Receipts modal
    (button, not thumbnails), My Entries page (`/my-entries`); Cashier home wired
    (quick-actions row + real Add Payment / View Receipts / history figures).
  - `pom.xml` now pins `project.build.sourceEncoding` / `maven.compiler.encoding` to UTF-8 —
    the bundled Maven here otherwise mangled non-ASCII in message strings.
- **rev 8 (2026-08-29)** — small decisions made while building Stage 3:
  - Job-card screen reference is `{branchCode}-JC-{id}` (e.g. `OOR-JC-5`), derived at read
    time — no stored job-card number (user-confirmed). `dbm_id` stays a separate nullable
    manual field.
  - `audit_event.detail` is `TEXT` holding a JSON string, not `jsonb` — keeps Flyway +
    Hibernate `ddl-auto: validate` friction-free on Neon. Nothing queries into it yet;
    a later migration can switch to `jsonb`.
  - Universal search: name / phone / vehicle matches are org-wide (customers and vehicles
    aren't branch-scoped); only the job-card / invoice / dbm dimension and each customer's
    job-card roll-up are limited by `BranchScope`. The mockup's "outstanding" figure shows
    `totalInvoiced` until Stage 4 adds settlement lines.
  - `hasClaimClose(jobCardId)` in `JobCardService` is a stub returning `false` (the
    `claim_close` table lands in Stage 8) — the PATCH 409 guard for `category_id` /
    `business_status_id` is wired but currently unreachable.
- **rev 7 (2026-08-29)** — Super Admin scope + self-service password (owner request,
  during Stage 2):
  - Super Admin seed is now `dams@jjsoftware.com` / `Welcome12345@` (V1), meant to be
    changed on first login.
  - `POST /api/v1/auth/change-password` — any signed-in user changes their own password
    (current + new). Frontend: a Settings screen.
  - `DELETE /api/v1/admin/organizations/{id}` — Super Admin permanently deletes a
    dealership and all its data (branches, users, masters, receivers), FK-safe order,
    in `com.dams.admin` (`OrganizationPurgeService`). Stage 4+ will refuse it once the
    org has transactional documents. General rule stays deactivate-never-delete; this is
    the one exception, for mis-onboarded orgs.
- **rev 6 (2026-08-29)** — dependency refresh (Stage 1 built, then bumped to
  latest **within the locked majors** — React 18, Vite 5, Tailwind 3, TS 5,
  Spring Boot 3.x all held; no AGENT.md/plan.md stack change):
  - Backend: Spring Boot `3.5.16`, jjwt `0.13.0`, lombok `1.18.46`,
    springdoc-openapi `2.9.0`. Java 21. `mvn test` green.
  - Frontend: react-router-dom `7`, recharts `3`, react-markdown `10`,
    remark-gfm `4`, tailwind-merge `3`, cva `0.7.1`, vitest `3`, jsdom `26`,
    `@testing-library/*` latest (jest-dom pinned `6.9.1`), axios `1.20`,
    lucide-react `1`. tsc + eslint + vitest + build green.
  - `@MockBean` in backend tests is deprecated on Boot 3.5 (removed in 4.0) —
    migrate to `@MockitoBean` when convenient.
  - **Flyway renumber:** seed data was numbered as one final migration (V11),
    but it references tables built in later stages. Fixed to schema-then-seed,
    sequential, per stage (V2–V5 = Stage 2, …, V15 = Stage 6). See the Flyway
    Migration Plan table.
- **rev 5 (2026-08-29)** — ClaimClose now drives Pending Amount and
  `settled`:
  1. **`pending_amount` reports 0 once a `ClaimClose` exists** — the claim
     is settled at `final_amount`; the raw `invoice − Σlines` shortfall
     must never surface as a phantom balance (prototype bug — do not
     reintroduce). API adds `settled_via_claim_close` + `claim_final_amount`.
  2. **close-claim is one transaction that also flips `settled = true`** on
     every still-open ReceiveDocument of that job card — a shortfall-
     accepted claim never reaches `pending = 0` exactly, so the doc would
     otherwise stay "open" forever.
- **rev 4 (2026-08-29)** — locked the rev-2 open items and added two
  claim-close guards:
  1. rev-2 open items #1–5 are **locked**: cash model rework (yes),
     attachments as a `0..n` table (yes), `last_modified_by` (yes),
     job-card `category_id`/`business_status_id` stay mutable via PATCH
     (yes), Vitest + RTL (yes). "Open items" section removed.
  2. **Claim-close freezes the case.** Once a `ClaimClose` row exists for
     a job card, `PATCH /job-cards/{id}` rejects any change to
     `category_id` / `business_status_id` (409). While still mutable
     (no `ClaimClose` yet), every `category_id` change writes an
     `AuditEvent` with before/after values (`is_claim` derives from
     category).
  3. **No new document on a closed claim.** `POST /api/v1/receipts`
     checks the target job card for a `ClaimClose` first; if one exists
     it refuses (409). A closed claim cannot get a new ReceiveDocument
     opened against it later.
- **rev 3 (2026-08-29)** — test-phase decisions + help system:
  1. **DB: Neon only.** No containerised Postgres during the test phase.
     One shared Neon instance for dev + integration + client review.
     AGENT.md "Local development & testing" updated to match.
  2. **Sessions: access token only, no refresh.** Short-lived access JWT
     (~8h) in `sessionStorage`, no `/auth/refresh`, no "remember me", no
     persistence across browser restart. Persistent login is its own
     hardening stage **after** client sign-off. AGENT.md auth section
     updated.
  3. **Seeded test data.** Flyway seeds Super Admin + one full dummy
     dealership (org, branches, one login per role) so testers can switch
     roles freely. The invite flow still exists and is the only path for
     real orgs; a production seed profile omits the dummy data.
  4. **In-app Help Center.** Role-scoped, step-by-step help articles
     bundled with the frontend (Markdown, no backend). New Stage 11; per-
     role stubs written during each role's stage. AGENT.md UI-reference
     section updated.
- **rev 2 (2026-08-29)** — applied owner corrections before Stage 1:
  1. BIGINT confirmed (added the "no raw ID is ever shown to a user" reason).
  2. Email: `EmailService` interface now, log/echo-the-link impl for Stage 1.
  3. **Structural:** `category_id`, `business_status_id`, `invoice_no`,
     `invoice_amount` moved from `ReceiveDocument` → `JobCard`. Pending
     Amount is now job-card-wide. `ClaimClose` keyed by `job_card_id`.
  4. **Structural:** `User.home_branch_id` added (Cashier posts here, always).
     `UserBranchAccess` join table was initially ACCOUNTANT-only; V44 also uses it for
     FINANCE_MANAGER primary-role branch assignments. The
     `multi_branch_cashier_access` toggle changes search/visibility scope
     only, never the posting branch.
  Plus plan-review findings folded in (cash model, attachments,
  `last_modified_by`, …) — all locked in rev 4, see **Resolved** near the end.

---

## Locked Decisions

| Decision | Value |
|---|---|
| Surrogate key type | `BIGINT` auto-increment everywhere, no UUIDs. Safe because **no screen ever exposes a raw internal ID** — every document is shown by its `document_no` (`OOR-JUL26-R-021`), never its `id`. Sequential-ID guessing exposes nothing; nothing sensitive is on either representation. |
| Email / invite flow | `EmailService` interface defined in Stage 1. Stage 1 impl (`LoggingEmailService`) writes the invite link to the log and returns it in the API response so Super Admin can copy-send it manually. `invite_token` / `invite_expires_at` and the full accept-invite flow are built now. A real provider = one new impl class, no other change. |
| Case-level fields live on JobCard | `category_id`, `business_status_id`, `invoice_no`, `invoice_amount` are on **JobCard**, not `ReceiveDocument`. One invoice per job; a job card can own several `ReceiveDocument`s over its life (a claim closes, months later new money arrives → new document, same job card). `invoice_no` sits next to `dbm_id` — same kind of external reference. |
| Pending Amount | `JobCard.invoice_amount − Σ(settlement-line amount) across ALL ReceiveDocuments under that job card`. Returns **0** when `invoice_amount` is null (advance taken, no invoice raised yet). **Returns 0 when a `ClaimClose` row exists** — the claim is settled at `ClaimClose.final_amount`, regardless of any invoice/settlement gap; the raw `invoice − Σlines` shortfall must never surface as a phantom balance (this bug was hit and fixed once in the HTML prototype). API also exposes `settled_via_claim_close` + `claim_final_amount` so the UI can show "Settled via claim close, final ₹X". Never computed per-document. |
| Claim closing | `ClaimClose` is keyed by `job_card_id` — you close the **case**, not one document in its history. Exactly one `ClaimClose` per job card, immutable once written. |
| Claim-close freezes the case | Once a `ClaimClose` row exists for a job card: (a) `PATCH /job-cards/{id}` rejects any change to `category_id` / `business_status_id` with 409; (b) `POST /api/v1/receipts` against that job card is refused with 409 — no new ReceiveDocument can be opened on a closed claim; (c) `pending_amount` reports 0 (see Pending Amount); (d) the close-claim transaction sets `settled = true` on every ReceiveDocument of that job card that is still `settled = false`, because a shortfall-accepted claim never reaches `pending = 0` exactly and the doc would otherwise stay "open" forever. |
| Job-card category changes are audited | While a job card is still mutable (no `ClaimClose` yet), every `category_id` change writes an `AuditEvent` (`event_type = CATEGORY_CHANGED`, before/after in `detail`) — because `is_claim` is derived from `category_id` and this is a money-classification change. |
| Receipt open vs settled | `ReceiveDocument.settled` — a computed boolean, flips `true` in two ways: (1) automatically when the owning job card's Pending Amount reaches 0; (2) forced `true` by the close-claim transaction on every still-open ReceiveDocument of that job card (a shortfall-accepted claim never hits `pending = 0` exactly). It is **independent of** `workflow_status` and of `JobCard.business_status`; the "two status columns are never derived from each other" rule is untouched — this is a third, explicitly-computed flag (named `settled`, not `closed`, to avoid clashing with the "Close" business-status value). |
| One open receive document per job card | Partial unique index `(org_id, job_card_id) WHERE settled = false`. "Add Payment" appends a settlement line to that one open document; it can never create a second document for the same job card. |
| Cashier posting branch | `User.home_branch_id` — exactly one, mandatory for every CASHIER, fixed. **Every** document a cashier creates posts under this branch, with no exception and regardless of any toggle. |
| `UserBranchAccess` join table | FINANCE_MANAGER and ACCOUNTANT use assigned branch rows. OWNER is org-wide. Cashier uses `home_branch_id`, not this table. |
| `multi_branch_cashier_access` toggle | Org-level, default OFF. Changes **only** what a cashier can search / see (own branch vs org-wide customers & job cards). Never changes which branch their own documents post under. |
| Maker-checker identity | Every document carries `created_by` **and** `last_modified_by`. A user may not verify or approve a document on which they are either — **except a user whose own role is Owner (rev 59).** |
| Attachments | Separate `attachment` table, polymorphic `(parent_type, parent_id)`, **0..n** per settlement line / expense line / parent document. `frozen = true` once the parent is Approved or Closed — no replace, no delete. Served only via short-lived signed URLs. |
| Business status vs workflow status | Two separate columns, never derived from each other. (`business_status` now lives on `JobCard` for the receive side, on `ExpenseDocument` for the expense side.) |
| Transfer to Claim | Status change on the expense document only, no new document. |
| Invoice numbers | External reference, nullable, manual entry, never DAMS-generated. Lives on `JobCard`. |
| Receiver entity | Full master entity (`id`, `org_id`, `name`, `phone`) — not a text field. |
| Job card creation | One continuous inline flow from the receipt form. |
| Tally export | Not in v1. |
| Post-approval reversal | Deferred beyond v1. |
| Universal search | All roles, scoped by branch access (and the cashier toggle above). |
| Cashier My Entries | Required v1 — queried-item highlight + fix-and-resubmit. |
| "Today" boundary | All date-sensitive logic (drawer position, day-close, My Entries "today") uses a fixed org timezone: **Asia/Kolkata**. |
| Database | **Neon (hosted Postgres) only** during the test phase — one shared instance for local dev, integration testing, and client review. No containerised Postgres. `docker-compose.yml` runs backend + frontend only. Revisit after client sign-off. |
| Sessions (v1) | **Access token only, no refresh.** Short-lived access JWT (~8h) in `sessionStorage`; on expiry, log in again. No `POST /auth/refresh`, no refresh-token rotation, no "remember me", no persistence across browser restart. All deferred to the post-review hardening stage. Shell shows an account menu (name, role, branch, Logout). |
| Seeded test data | Flyway seeds Super Admin **plus one full dummy dealership** — org, 3 branches, one user per role (Owner, FM, Accountant, Cashier) with known passwords — so anyone can log in and exercise every role. The invite flow is still built and is the only path for real orgs; a `prod` seed profile creates masters only, no orgs/users. |
| Help Center | Role-scoped, step-by-step help articles (Cashier, Accountant, FM, Owner, Super Admin) authored as **bundled Markdown in the frontend**, versioned with releases — no `help_article` table, no API. Help button in every shell; contextual "?" on individual screens deep-links to the relevant article. |

---

## Tech Stack

| Layer | Technology |
|---|---|
| Backend language | Java 21 |
| Backend framework | Spring Boot 3.x, Maven |
| Backend modules | Spring Web, Spring Data JPA, Spring Security (JWT stateless), Bean Validation, Flyway |
| Database | PostgreSQL 17 — Neon serverless (Singapore). Single shared instance for every environment during the test phase; no local Postgres container |
| Frontend | React 18 + Vite + TypeScript |
| CSS | Tailwind CSS |
| UI components | shadcn/ui (+ `class-variance-authority`, `clsx`, `tailwind-merge`, Radix primitives) |
| Icons | lucide-react |
| Charts | recharts |
| Routing | react-router |
| HTTP client | axios |
| Frontend tests | Vitest + React Testing Library |
| In-app help | Bundled Markdown rendered with `react-markdown` + `remark-gfm` (upgrade to MDX only if help needs interactive elements) |
| File storage | Cloudflare R2 via S3-compatible SDK, behind `StorageService` interface (local: no-op impl) |
| API docs | springdoc-openapi (auto-generated) |
| API base path | `/api/v1` |
| Containerisation | Docker (multi-stage builds) + docker-compose (backend + frontend only — DB is Neon) |
| CI/CD | GitHub Actions → GitHub Container Registry |

---

## Neon Database

| Field | Value |
|---|---|
| Project name | dams |
| Project ID | `red-smoke-06867853` |
| Region | `aws-ap-southeast-1` (Singapore) |
| Database | `dams` |
| Branch | `main` (`br-gentle-bar-azwnpopw`) |
| PG version | 17 |
| Connection string | Set as `SPRING_DATASOURCE_URL` env var — never commit to source control. Get from Neon console. Used by **every** profile during the test phase. Optionally use a separate Neon branch for `local` vs `prod` to isolate throwaway test data. |

---

## Entity List

### Platform-level (no `org_id`)

**Organization**
`id` BIGINT PK, `name`, `multi_branch_cashier_access` BOOL DEFAULT false, `accountant_direct_approve_cash` BOOL DEFAULT false *(rev 46)*, `active` BOOL, `created_at`

**User** (`app_user` in DB — `user` is reserved in Postgres)
`id` BIGINT PK, `org_id` BIGINT nullable (null = SUPER_ADMIN), `home_branch_id` BIGINT nullable (**NOT NULL in practice for CASHIER**, null for every other role — the branch every document this cashier creates posts under), `name`, `email` UNIQUE, `password_hash` nullable (null until invite accepted), `role` ENUM(SUPER_ADMIN / OWNER / FINANCE_MANAGER / ACCOUNTANT / CASHIER), `active` BOOL, `invite_token` nullable, `invite_expires_at` nullable, `created_at`

**UserBranchAccess** *(join table — FINANCE_MANAGER and ACCOUNTANT)*
`user_id` BIGINT, `branch_id` BIGINT — PK `(user_id, branch_id)`

**UserRoleGrant** *(rev 55 — extra roles a user may switch into)*
`id` BIGINT PK, `org_id`, `user_id` → `app_user`, `role` ∈ {FINANCE_MANAGER, ACCOUNTANT, CASHIER}, `branch_id` NOT NULL → `branch` — UNIQUE `(user_id, role, branch_id)`. Never for OWNER/SUPER_ADMIN or the user's primary role.

**PlatformSetting** *(rev 50 — platform-wide key/value, Super Admin-owned)*
`key` VARCHAR PK, `value` VARCHAR NOT NULL, `updated_at`, `updated_by` BIGINT nullable → `app_user`. Only key today: `ui.font` ∈ {`plex`, `inter`} (default `plex`).

---

### Org-level master tables (all carry `org_id`)

**Branch**
`id`, `org_id`, `name`, `code` (2–5 chars, unique per org), `active`, `created_at`

**Customer**
`id`, `org_id`, `name`, `phone` nullable, `created_at`

**Vehicle**
`id`, `org_id`, `customer_id`, `vehicle_no` (normalized: uppercase, no spaces), `created_at`
Unique: `(org_id, vehicle_no)`

**JobCard** *(the case — anchors a vehicle/customer to all their documents over time)*
`id`, `org_id`, `branch_id`, `customer_id`, `vehicle_id` nullable, `dbm_id` nullable *(Eicher external ref)*, `invoice_no` nullable *(external ref)*, `invoice_amount` NUMERIC(14,2) nullable, `category_id` → `receive_category`, `business_status_id` → `receive_business_status`, `created_at`
- `is_claim` is **not stored** — read via join to `receive_category.is_claim`, to avoid a denormalized flag drifting.
- `category_id` / `business_status_id` are editable after creation (e.g. Warranty → Credit) via `PATCH /job-cards/{id}` **until a `ClaimClose` row exists for this job card**; after that PATCH rejects those two fields with 409.
- Every `category_id` change (while still mutable) writes an `AuditEvent` with `event_type = CATEGORY_CHANGED` and before/after ids in `detail`.

**Receiver** *(vendor/payee master)*
`id`, `org_id`, `name`, `phone` nullable, `active`, `created_at`

---

### Configurable masters (Owner-editable, nothing hard-coded)

**ReceiveCategory** — `id`, `org_id`, `name`, `is_claim` BOOL, `active`, `sort_order`

**ReceiveBusinessStatus** — `id`, `org_id`, `name`, `active`, `sort_order`, `deprecated` BOOL *(rev 44)*
*(seed values: Received / Waiting for Claim / Credit / Transfer to Claim / Closed / Claim Received / Claim Pending. "Closed" here is a user-set business status, distinct from the computed `ReceiveDocument.settled` flag. The pre-rev-44 values — Hold / AMC / CG / WIP / Warranty / Close — are kept, flagged `deprecated`, and sorted last rather than removed.)*

**ReceiveBusinessStatusRole** *(rev 44)* — `id`, `org_id`, `status_id` → `receive_business_status`, `role`
*(which roles may **set** a status; absence of a row is the denial. Owner-editable in Masters. `deprecated` ≠ `active`: an inactive status leaves the dropdown, a deprecated one still works and still shows, just last and marked.)*

**SettlementMode** — `id`, `org_id`, `name`, `requires_bank` BOOL, `requires_ref` BOOL, `active`, `sort_order`

**ExpenseCategory** — `id`, `org_id`, `name`, `active`, `sort_order`

**ExpenseSubCategory** — `id`, `org_id`, `expense_category_id`, `name`, `limit_amount` nullable, `active`, `sort_order`

**ExpenseMode** — `id`, `org_id`, `name`, `active`, `sort_order`

**ExpenseBusinessStatus** — `id`, `org_id`, `name`, `active`, `sort_order`
*(Open / In Progress / Awaiting Receipt / Received Receipt / Closed / Transfer to Claim)*

**Bank** — `id`, `org_id`, `name`, `active`, `sort_order`

---

### Transactional documents

**ReceiveDocument** *(the review / money-flow wrapper — not the case)*
`id`, `org_id`, `branch_id`, `job_card_id`, `document_no` (e.g. `OOR-JUL26-R-021`), `workflow_status` ENUM(DRAFT/SUBMITTED/VERIFIED/APPROVED/QUERIED/REJECTED), `settled` BOOL DEFAULT false *(computed — flips true when job-card Pending Amount hits 0)*, `created_by`, `last_modified_by`, `created_at`, `submitted_at`
Unique: `(org_id, document_no)`
Partial unique: `(org_id, job_card_id) WHERE settled = false` — at most one open receive document per job card.

**SettlementLine**
`id`, `org_id`, `receive_document_id`, `line_no`, `line_id` (stored, e.g. `OOR-JUL26-R-021-L1`), `transaction_date`, `settlement_mode_id`, `amount` NUMERIC(14,2), `original_amount` nullable, `bank_id` nullable, `transaction_ref` nullable, `remark` nullable, `overridden_by` nullable, `override_reason` nullable, `overridden_at` nullable, `created_by`, `created_at`

**ExpenseDocument**
`id`, `org_id`, `branch_id`, `job_card_id` nullable, `document_no`, `receiver_id`, `expense_category_id`, `date_of_inception`, `business_status_id`, `workflow_status` ENUM(DRAFT/SUBMITTED/VERIFIED/APPROVED/QUERIED/REJECTED/CLOSED), `over_limit` BOOL, `created_by`, `last_modified_by`, `created_at`, `submitted_at`
Unique: `(org_id, document_no)`

**ExpenseLine**
`id`, `org_id`, `expense_document_id`, `line_no`, `line_id`, `transaction_date`, `sub_category_id`, `amount` NUMERIC(14,2), `original_amount` nullable, `expense_mode_id`, `bank_id` nullable, `transaction_ref` nullable, `remark` nullable, `overridden_by` nullable, `override_reason` nullable, `overridden_at` nullable, `created_by`, `created_at`

**ClaimClose** *(immutable once written — FM's final override record, one per job card)*
`id`, `org_id`, `job_card_id`, `final_amount`, `overridden` BOOL, `override_reason` nullable, `closed_by`, `closed_at`
Unique: `(org_id, job_card_id)`
Its existence is a gate: `PATCH /job-cards/{id}` rejects `category_id` / `business_status_id` changes (409); `POST /api/v1/receipts` rejects opening a new document on this job card (409); `pending_amount` for the job card reports 0 (settled at `final_amount`). Writing the row is a single transaction that also flips `settled = true` on every still-open ReceiveDocument of the job card.

**Attachment**
`id`, `org_id`, `parent_type` ENUM(RECEIVE_DOCUMENT / SETTLEMENT_LINE / EXPENSE_DOCUMENT / EXPENSE_LINE), `parent_id` BIGINT, `r2_object_key`, `filename`, `content_type`, `size_bytes`, `frozen` BOOL DEFAULT false, `uploaded_by`, `uploaded_at`
Index: `(org_id, parent_type, parent_id)`

---

### Cash documents

> **Locked (rev 4).** rev-1's `CashDocument ← CashLine` (many lines per doc)
> contradicted AGENT.md decision #1 ("single-amount documents, no sub-lines",
> each In/Out its own C-numbered document). The model below matches AGENT.md.

**CashDocument** *(one single In/Out movement)*
`id`, `org_id`, `branch_id`, `document_no` (e.g. `OOR-JUL26-C-005`), `direction` ENUM(IN/OUT), `transaction_date`, `amount` NUMERIC(14,2), `bank_id` nullable, `transaction_ref` nullable, `remark` nullable, `workflow_status` ENUM(DRAFT/SUBMITTED/VERIFIED/APPROVED), `created_by`, `last_modified_by`, `created_at`, `submitted_at`
Unique: `(org_id, document_no)`

**CashDayClose** *(end-of-day close — locks a (branch, date) against new cash entries)*
`id`, `org_id`, `branch_id`, `close_date`, `opening_amount`, `computed_closing` *(opening + cash-mode receipts + cash IN − cash-mode expenses − cash OUT)*, `counted_amount`, `variance` *(counted − computed)*, `variance_remark` nullable *(required when variance ≠ 0)*, `closed_by`, `closed_at`
Unique: `(org_id, branch_id, close_date)`

**BranchCashOpening** *(first-ever opening for a branch — set by the Accountant)*
`id`, `org_id`, `branch_id`, `opening_date`, `amount`, `set_by`, `created_at`
Unique: `(org_id, branch_id)`
Every subsequent day's opening = previous day's `CashDayClose.counted_amount`.

Cash In/Out documents are excluded from Collections and Expenses KPIs everywhere — they only affect drawer math.

---

### Infrastructure tables

**DocumentSequence** *(gap-free counter)*
`id`, `org_id`, `branch_id`, `month_key` (e.g. `JUL26`), `doc_type` ENUM(R/E/C), `last_seq` INT
Unique: `(org_id, branch_id, month_key, doc_type)`
Gap-free under concurrent submits via `SELECT … FOR UPDATE` on the counter row inside the submit transaction (or `INSERT … ON CONFLICT … DO UPDATE … RETURNING`). This is the one place where locking is deliberate — documented in code.

**AuditEvent** *(append-only)*
`id`, `org_id`, `entity_type`, `entity_id`, `event_type` ENUM(CREATED/SUBMITTED/VERIFIED/APPROVED/QUERIED/REJECTED/CLOSED/OVERRIDE/LINE_ADDED/SETTLED/CATEGORY_CHANGED), `actor_type` ENUM(USER/SYSTEM), `actor_id` nullable *(null when `actor_type = SYSTEM`, e.g. auto-settle at pending 0)*, `detail` JSONB, `created_at`

---

## Flyway Migration Plan

**Numbering rule (rev 6):** schema migrations then a seed migration, sequential, per
stage — a stage's seed is always numbered after that stage's tables, never before.
No single "final seed". The `prod` profile skips every `*seed*` migration via a
Flyway callback / profile guard and instead runs a masters-only seed.

| Migration | Creates | Stage |
|---|---|---|
| V1 | `organization`, `app_user` (incl. `home_branch_id`, FK deferred to V2), `user_branch_access`; seeds Super Admin | 1 ✅ |
| V2 | `branch`, `document_sequence`; add FK `app_user.home_branch_id → branch`; add FK `user_branch_access.branch_id → branch` | 2 |
| V3 | configurable masters: `receive_category`, `receive_business_status`, `settlement_mode`, `expense_category`, `expense_sub_category`, `expense_mode`, `expense_business_status`, `bank` | 2 |
| V4 | `receiver` | 2 |
| V5 | **seed** — dummy dealership org, 3 branches (OOJ/OOB/OOR), default master rows matching the mockup, one login per role (Owner / FM / Accountant w/ branch rows / Cashier w/ `home_branch_id`), known bcrypt passwords | 2 |
| V6 | `customer`, `vehicle` (unique `org_id + vehicle_no`) | 3 ✅ |
| V7 | `audit_event` (before job-card PATCH can log `CATEGORY_CHANGED`) — `event_type`/`actor_type` CHECK-constrained; `detail` is `TEXT` holding JSON (not `jsonb`) to stay safe under Hibernate `ddl-auto: validate` — upgradeable later | 3 ✅ |
| V8 | `job_card` — incl. `category_id`, `business_status_id`, `invoice_no`, `invoice_amount` (FKs to V3 masters) | 3 ✅ |
| V9 | **seed** — sample customers / vehicles / job cards matching the mockups | 3 ✅ |
| V10 | `job_card` add `is_b2b` / `gst_no` (Receive Entry's B2C/B2B toggle + mandatory GST — a spec gap in plan.md, folded in before Stage 4) | 4 ✅ |
| V11 | `receive_document` (incl. `settled`, `last_modified_by`, partial unique index), `settlement_line`, `claim_close` (keyed by `job_card_id`), `attachment` | 4 ✅ |
| V12 | **seed** — one receive document + lines per mockup job card (R-011…R-022), one `claim_close` (Kalaivani, shortfall-accepted), JUL26 `document_sequence` rows | 4 ✅ |
| V13 | `expense_mode` add `requires_bank` / `requires_ref`; `expense_business_status` add `triggers_claim`; back-fill demo rows (form asks the mode/status, never matches its name) | 5 ✅ |
| V14 | `expense_document` (incl. `over_limit`, `last_modified_by`), `expense_line`; `audit_event` CHECK += `TRANSFERRED_TO_CLAIM`; `lower(document_no)` indexes on `receive_document` + `expense_document` | 5 ✅ |
| V15 | **seed** — 5 expense documents (over-limit, unnumbered draft, CLOSED, Transfer-to-Claim, within-limits multi-line), JUL26 `E` `document_sequence` rows | 5 ✅ |
| V16 | `settlement_mode` + `expense_mode` add `is_cash`; back-fill Cash / Adv-Cash (drawer math asks the mode, never matches its name) | 6 ✅ |
| V17 | `cash_document` (single-movement), `branch_cash_opening`, `cash_day_close` | 6 ✅ |
| V18 | **seed** — OOR opening ₹10,000, cash docs C-001…C-004 (one QUERIED), one historical `cash_day_close` | 6 ✅ |
| V19 | `audit_event` add `branch_id` (nullable, FK), backfilled from each row's document; index `(org_id, event_type, created_at DESC)` for Override Audit | 8 ✅ |
| ~~V20~~ | **dropped (rev 15)** — full demo seed. Owner asked to skip; testers add their own data. | — |
| V29 | `platform_setting` (key/value, no `org_id`); seeds `ui.font = plex` *(rev 50)* | polish ✅ |
| V31 | `expense_document` pre-approval columns (`pre_approval_status` CHECK, `pre_approved_amount/_by/_at`, `approval_requested_at`) + pending partial index; `audit_event` CHECK += `APPROVAL_REQUESTED`, `PRE_APPROVED` *(rev 53)* | expense pre-approval ✅ |
| V32 | `expense_business_status.requires_fm_approval` + a "Requires Finance Approval" status per org *(rev 54)* | expense pre-approval ✅ |
| V33 | `user_role_grant`; `audit_event.actor_role`; `audit_event` CHECK += `ROLE_SWITCHED` *(rev 55)* | role switching |
| V34 | `job_card.customer_id` nullable + `vehicle_no_text`; `expense_document.customer_id/vehicle_id`; `customer.created_branch_id`; `audit_event` CHECK += `JOB_CARD_CUSTOMER_ATTACHED` *(rev 56)* | expense/customer/vehicle linking |
| V38 | `expense_document` += `claim_final_amount/_computed_total/_overridden/_override_reason/_closed_by/_closed_at` + CHECKs + partial index *(rev 61)* | FM closes Transfer-to-Claim expenses |
| V39 | `job_card.contact_phone` (32) + `chassis_no` (40), nullable *(rev 68)* | Contact and Chassis # on a receipt |
| V40 | un-freezes attachments on receipts that were never approved *(rev 72)* | queried receipts can take a bill |
| V41 | `receiver_category` (vendor ↔ expense category, many-to-many, backfilled from past expenses); `expense_document.approval_reason` / `approval_comment` *(rev 76)* | vendor mapping; reason and FM comment |
| V42 | `customer.address` (500), nullable *(rev 77)* | Owner-kept customer address |
| V43 | `audit_event` CHECK += `VEHICLE_MOVED` *(rev 77)* | Owner moves a vehicle to another customer |
| V44 | migrates primary Finance Managers and legacy extra Finance Manager grants to explicit branch assignments; `user_role_grant.branch_id` becomes NOT NULL | branch-scoped Finance Manager access *(rev 81)* |
| V45 | `customer.gst_no` VARCHAR(15), nullable *(rev 84)* | Owner-kept customer GST No |
| V46 | `organization.master_template`; one-time copy of the template org's active masters + Owner switches into organizations with no records *(rev 88)* | standard lists for every organization |
| V37 | `audit_event` CHECK += `CASH_REOPENED` *(rev 60; V35 repair and V36 `STATUS_CHANGED` precede it)* | Owner reopen of a closed cash day |

---

## API Endpoint List

### Auth
```
POST /api/v1/auth/login            # unauthenticated — returns one access JWT (~8h), no refresh token
POST /api/v1/auth/accept-invite    # unauthenticated
POST /api/v1/auth/change-password  # authenticated — { currentPassword, newPassword }; any role
```
No `/auth/refresh` in v1 — on token expiry the client returns to the login
screen. Revoke = deactivate the user. Refresh tokens / rotation / "remember
me" arrive in the post-review hardening stage.

### Super Admin (cross-org — own controller/service package)
```
GET    /api/v1/admin/organizations
POST   /api/v1/admin/organizations          # creates org + first Owner + invite; response includes the invite link
GET    /api/v1/admin/organizations/{id}
PATCH  /api/v1/admin/organizations/{id}      # active toggle etc.
DELETE /api/v1/admin/organizations/{id}      # permanently removes the org + all its data (branches/users/masters)
```

### Appearance (rev 50)
```
GET /api/v1/public/appearance     # unauthenticated — { font }; the login screen needs it
PUT /api/v1/admin/appearance      # SUPER_ADMIN — { font } ∈ allowlist (plex | inter); 400 otherwise
```

### Org Masters
```
GET/POST/PATCH  /api/v1/branches/{id?}
GET/POST/PATCH  /api/v1/users/{id?}          # POST a CASHIER requires home_branch_id; POST an ACCOUNTANT takes branch_ids[]
GET/POST/PATCH  /api/v1/receivers/{id?}      # PATCH takes categoryIds[] — the expense categories the vendor supplies (rev 76)
GET             /api/v1/receivers/search     # ?q= name or phone &categoryId= — mapped vendors first (rev 76)
GET/POST/PATCH  /api/v1/masters/receive-categories/{id?}
GET/POST/PATCH  /api/v1/masters/receive-statuses/{id?}
GET/POST/PATCH  /api/v1/masters/settlement-modes/{id?}
GET/POST/PATCH  /api/v1/masters/expense-categories/{id?}
GET/POST/PATCH  /api/v1/masters/expense-sub-categories/{id?}
GET/POST/PATCH  /api/v1/masters/expense-modes/{id?}
GET/POST/PATCH  /api/v1/masters/expense-statuses/{id?}
GET/POST/PATCH  /api/v1/masters/banks/{id?}
```
PATCH never deletes — `active = false` only.

### Customer / Vehicle / Job Card
```
GET    /api/v1/customers                     # ?q= search (branch-scoped, rev 56)
GET    /api/v1/customers/{id}/vehicles       # ?q= (rev 56)
GET    /api/v1/job-cards                     # ?q=&customerId=&vehicleId= branch-scoped search (rev 56)
POST   /api/v1/job-cards/{id}/attach-customer # set once (rev 56)
POST   /api/v1/customers
GET    /api/v1/customers/{id}
GET    /api/v1/customers/{id}/history
GET    /api/v1/vehicles?vehicle_no=
POST   /api/v1/vehicles
GET    /api/v1/customers/master               # OWNER — whole organisation, with vehicles + address (rev 77)
PATCH  /api/v1/customers/{id}                 # name / phone; address omitted = unchanged, "" = clear (OWNER also, rev 77)
PATCH  /api/v1/vehicles/{id}                  # OWNER — correct the number, unique per org (rev 77)
PATCH  /api/v1/vehicles/{id}/customer         # OWNER — move to another customer; past records stay put; audited VEHICLE_MOVED (rev 77)
POST   /api/v1/job-cards                     # inline customer/vehicle create; sets category, business_status, invoice_no/amount, dbm_id
GET    /api/v1/job-cards/{id}                # derived: pending_amount (0 if ClaimClose exists), is_claim,
                                            #   settled_via_claim_close, claim_final_amount
PATCH  /api/v1/job-cards/{id}                # update invoice_no / invoice_amount / dbm_id anytime;
                                            #   category_id / business_status_id only while no ClaimClose exists (else 409);
                                            #   a category_id change writes an AuditEvent (CATEGORY_CHANGED, before/after)
POST   /api/v1/job-cards/{id}/close-claim    # FINANCE_MANAGER — one transaction: write the immutable ClaimClose (optional
                                            #   final override) + flip settled=true on every still-open ReceiveDocument
```

### Receive Documents
```
POST   /api/v1/receipts                      # against a job card; 409 if that job card has a ClaimClose (no new doc on a closed claim);
                                            #   otherwise reuses the open (settled=false) doc if one exists
GET    /api/v1/receipts/{id}                 # joins job-card fields: category, business_status, invoice_no, invoice_amount,
                                            #   pending_amount (0 if ClaimClose), settled_via_claim_close, claim_final_amount
POST   /api/v1/receipts/{id}/submit
POST   /api/v1/receipts/{id}/verify
POST   /api/v1/receipts/{id}/approve
POST   /api/v1/receipts/{id}/query
POST   /api/v1/receipts/{id}/reject
POST   /api/v1/receipts/{id}/resubmit
POST   /api/v1/receipts/{id}/lines           # "Add Payment" also lands here
PATCH  /api/v1/receipts/{id}/lines/{lineNo}/override
POST   /api/v1/receipts/{id}/attachments
POST   /api/v1/receipts/{id}/lines/{lineNo}/attachments
GET    /api/v1/attachments/{id}              # returns a short-lived signed URL
DELETE /api/v1/attachments/{id}              # 409 if frozen
```
`close-claim` moved to `/job-cards/{id}/close-claim` — you close the case, not one document. The FM reaches it from a document detail view in the review queue.

### Expense Documents
```
POST   /api/v1/expenses
GET    /api/v1/expenses/{id}
POST   /api/v1/expenses/{id}/submit
POST   /api/v1/expenses/{id}/verify
POST   /api/v1/expenses/{id}/approve
POST   /api/v1/expenses/{id}/query
POST   /api/v1/expenses/{id}/reject
POST   /api/v1/expenses/{id}/resubmit
POST   /api/v1/expenses/{id}/close           # ACCOUNTANT
POST   /api/v1/expenses/{id}/transfer-to-claim
POST   /api/v1/expenses/{id}/request-approval  # CASHIER — body {reason} is mandatory (rev 76)
POST   /api/v1/expenses/{id}/pre-approve       # FINANCE_MANAGER — optional body {comment} (rev 76)
POST   /api/v1/expenses/{id}/approve           # FINANCE_MANAGER — optional body {comment} (rev 76); closes it (rev 74)
POST   /api/v1/expenses/{id}/close-claim      # FINANCE_MANAGER — final amount recovered + reason if it differs (rev 61)
POST   /api/v1/expenses/{id}/lines
PATCH  /api/v1/expenses/{id}/lines/{lineNo}/override
POST   /api/v1/expenses/{id}/attachments
POST   /api/v1/expenses/{id}/lines/{lineNo}/attachments
```

### Cash Documents
```
POST   /api/v1/cash-documents                # one IN or OUT movement
GET    /api/v1/cash-documents/{id}
POST   /api/v1/cash-documents/{id}/submit
POST   /api/v1/cash-documents/{id}/verify
POST   /api/v1/cash-documents/{id}/approve
GET    /api/v1/cash-documents?branch_id=&date=
GET    /api/v1/cash/drawer?branch_id=&date=  # live computed drawer position
POST   /api/v1/cash/opening                  # ACCOUNTANT — first-ever opening for a branch
POST   /api/v1/cash/close-day                # CASHIER — counted amount + variance remark; locks the date
POST   /api/v1/cash/reopen-day               # OWNER — reopen a branch's latest close; reason required (rev 60)
GET    /api/v1/review/owner/expenses         # OWNER — every non-draft expense, all branches (rev 60)
GET    /api/v1/dashboard/claims?branchId=&period=   # OWNER + FM — claimed / received / rejected / pending (rev 62)
GET    /api/v1/cash/close-day?branch_id=&date=
```

### Cross-cutting
```
GET    /api/v1/search?q=                     # matches customer name/phone, vehicle_no, job-card id, job_card.invoice_no, document_no
GET    /api/v1/my-entries                    # today + recent, workflow badges, queried highlighted
GET    /api/v1/audit/overrides               # Owner org-wide; FM by assigned branch, filter by user/date
GET    /api/v1/dashboard/kpis
GET    /api/v1/dashboard/trend
GET    /api/v1/dashboard/collections-by-mode
GET    /api/v1/dashboard/expenses-by-dept
GET    /api/v1/dashboard/outstanding
GET    /api/v1/dashboard/activity-feed
GET    /api/v1/dashboard/branch-comparison
```

Each stage adds its own indexes for the query paths it introduces (search, my-entries, review queue, dashboard aggregates) — not deferred to a later "perf" pass.

---

## Stage-by-Stage Build Order

### Stage 1 — Repo skeleton + auth + org onboarding
**Demo:** Super Admin logs in → creates org → gets the invite link on screen → opens it → Owner sets password → sees empty dashboard shell.

- Repo structure: `backend/`, `frontend/`, `docker-compose.yml`, `README.md`
- V1 migration (Organization, User incl. `home_branch_id`, UserBranchAccess) — seeds Super Admin
- JWT auth: login (one ~8h access token, no refresh), accept-invite
- `EmailService` interface + `LoggingEmailService` impl (logs link, API returns it) — no SMTP
- Super Admin endpoints: create org (+ first Owner + invite), list, get, patch
- Neon wired via `SPRING_DATASOURCE_URL` for every profile; optional separate Neon branch for `local`
- Hibernate `@Filter` tenant scoping wired from the JWT principal (set once per request); cross-org test stub in place even though nothing tenant-scoped exists yet
- React app: login screen, set-password screen, role-based shell layout, account menu (name / role / branch / Logout), token in `sessionStorage`, auto-redirect to login on 401/expiry
- Frontend: add `recharts`, shadcn/ui base (button/input/dialog/table/select), `class-variance-authority`/`clsx`/`tailwind-merge`, `react-markdown` + `remark-gfm`; Vitest + RTL with one smoke test
- GitHub Actions: build + backend tests + frontend tests on PR (merge blocked on failure); image push to GHCR on merge to main; provider-agnostic deploy step
- `docker-compose.yml` (backend + frontend only, both → Neon), multi-stage `backend/Dockerfile` + `frontend/Dockerfile` (nginx), `README.md` (run, test, re-seed Neon dev branch)

### Stage 2 — Branch, user, and masters setup ✅ (verified on Neon)
**Demo:** Owner adds branches, users (Cashier → pick home branch; Accountant → pick branches), assigns access, edits all lookup masters. Matches `owner-dashboard.html` Team & Branches tab.

- V2 (Branch, DocumentSequence, deferred FKs) · V3 (8 master tables) · V4 (Receiver) · V5 seed (demo org, OOJ/OOB/OOR, default masters matching the mockups, one login per role — README)
- Branch CRUD, Receiver CRUD, Masters CRUD (one `/api/v1/masters/{type}` controller for all 8; reads open to any org user, writes OWNER-only, deactivate-never-delete)
- User CRUD (`/api/v1/users`, OWNER-only) — role-driven branch binding (OWNER org-wide; FINANCE_MANAGER/ACCOUNTANT `branchIds[]` → `user_branch_access`; CASHIER one `home_branch_id`), creating a user issues an invite, last-active-Owner guard, self-lockout guard. V44 migrates existing Finance Managers to all branches they previously accessed; Owners may narrow those assignments.
- Org settings (`GET/PATCH /api/v1/organization`) — name + `multi_branch_cashier_access` toggle
- `@Filter(orgFilter)` on every tenant entity — `TenantFilterActivator` now enables it before every repository call; `CrossOrgIsolationTest` (Testcontainers Postgres, skips without Docker, runs in CI)
- Frontend: Owner **Team & Branches** (branches + users tables + add/edit modals), **Masters** (left rail + per-type table/modal), **Settings** (change password; Owner also gets org settings); Super Admin **Delete organization** (type-name-to-confirm)
- Help stubs: `owner/team-and-branches.md`, `owner/masters.md`

### Stage 3 — Customer, Vehicle, Job Card, universal search ✅ (verified on Neon)
**Demo:** Cashier searches by name / vehicle / job card / invoice. Clicking a result shows the customer history card. Matches `cashier-home.html` home + history.

- V6 (Customer, Vehicle — `vehicle_no` normalised + unique per org) · V7 (AuditEvent — `event_type` / `actor_type` CHECK-constrained, `detail` stored as TEXT JSON for now) · V8 (JobCard — invoice/dbm refs + `category_id`/`business_status_id` FKs) · V9 seed (8 customers / vehicles / job cards from `cashier-home.html`, on the demo org across OOJ/OOB/OOR)
- Customer CRUD + `/customers/{id}/history` (card totals + job-card list + timeline — `received`/`outstanding`/`timeline`/`workflowStatus` are Stage-4 placeholders); Vehicle lookup + create with dedup (existing normalised number wins, no duplicate row)
- Job card: `POST /job-cards` (inline customer/vehicle create; CASHIER's branch is forced to their home branch, others must pass a `branchId` in their scope), `GET /job-cards/{id}` (derived `reference` `{branchCode}-JC-{id}`, `is_claim` via category join, `pendingAmount` = invoice amount for now), `PATCH /job-cards/{id}` (invoice/dbm free; `categoryId`/`businessStatusId` guarded by `hasClaimClose()` — a stub returning false until Stage 8, so the 409 path is wired but unreachable; a `categoryId` change writes a `CATEGORY_CHANGED` AuditEvent with `{before, after}`)
- `AuditService` — the single append-only writer (`recordUserEvent` / `recordSystemEvent`); first users are JobCard `CREATED` and `CATEGORY_CHANGED`
- `BranchScope` helper — resolves the caller's visible branches from role + `user_branch_access` + the org toggle, read fresh from the DB; reused by later stages
- `GET /search?q=` — ≥2 chars; matches customer name/phone (org-wide), vehicle number (org-wide), and job-card id / `invoice_no` / `dbm_id` (branch-scoped via `BranchScope`); one hit per customer with the matched-field label. The mockup's "outstanding" column shows `totalInvoiced` until Stage 4 brings settlement lines.
- `OrganizationPurgeService` extended — job cards / audit events / vehicles / customers added to the Super Admin org-purge, FK-safe order
- Frontend: Cashier home (`src/cashier/CashierHomePage.tsx`) — debounced search box, results list, customer history card, "recently looked up" strip in `sessionStorage`; New Receipt / New Expense / Add Payment render disabled ("Stage 4"). Wired as the CASHIER index route.
- Help stub: `help/cashier/finding-a-customer.md`
- Tests: `JobCardServiceTest` (cashier home-branch forcing, CREATED + CATEGORY_CHANGED audit, no-op category patch), `VehicleServiceTest` (normalisation, dedup) — backend 34 pass / 1 skipped (Testcontainers)

### Stage 4 — Receive document ✅ (verified on Neon)
**Demo:** Cashier creates a receipt (with inline customer/vehicle/job-card create), adds lines, attaches a PDF, submits. Add Payment appends to the existing open doc. My Entries highlights queried items.

- V10 (`job_card` + `is_b2b` / `gst_no`) · V11 (ReceiveDocument, SettlementLine, ClaimClose, Attachment) · V12 seed (one receive doc + lines per mockup job card, one `claim_close`, JUL26 sequence rows). See rev 9 for the decisions.
- **B2B / GST** on the job card — B2C/B2B toggle + GST# required when B2B (`JobCardService`, create + PATCH). Frontend toggle + conditional GST# field restored per `cashier-home.html`.
- Document numbers — gap-free, sequential, never reused; assigned **on submit** (`INSERT … ON CONFLICT … RETURNING` in the submit txn) — `DocumentNumberService`. Line ids `{doc}-L{n}`, stamped at submit / on Add Payment, never reused (deleted lines aren't renumbered). Tests: `DocumentNumberServiceTest` (Testcontainers, CI).
- Pending Amount — `PendingAmountCalculator`: `invoice − Σ lines across the job card's non-REJECTED receive docs`; 0 when no invoice; 0 when a `ClaimClose` exists (incl. shortfall: invoiced ₹23,101, claim final ₹22,875 → 0, not ₹226). `PendingAmountCalculatorTest`.
- `settled` auto-flip at pending 0 (invoice present, no claim) with a `SYSTEM` `SETTLED` AuditEvent + attachment freeze. Claim-close-forces-settled stays Stage 8. `JobCardService.hasClaimClose` is now real.
- One-open-document-per-job-card invariant (partial unique index → 409) + `POST /receipts` reuses the open doc; Add Payment (`POST /receipts/{id}/lines`) appends to it, never a second doc. `ReceiveDocumentServiceTest`.
- `POST /receipts` refuses (409) when the target job card has a `ClaimClose`.
- **Cross-branch write block** — a cashier can only create/modify receive documents for job cards in their own home branch (409, names both branches); unaffected by `multi_branch_cashier_access`. `ReceivePaymentGuard` (+ `canRecordPayment` UI hint). `ReceivePaymentGuardTest`.
- Branch is always the job card's branch — `CreateReceiptRequest` has no branch field.
- `StorageService` — `LocalFilesystemStorageService` (default; HMAC-signed URL via `/api/v1/attachments/raw`) and `R2StorageService` (`dams.storage.provider=r2`; AWS S3 v2 SDK, presigned URLs). `attachment` rows, signed-URL retrieval, freeze-on-settle. `AttachmentServiceTest`.
- `created_by` + `last_modified_by` on every mutation (feeds maker-checker in Stage 7).
- `GET /api/v1/my-entries` — caller's own docs newest-first, `today` / `queried` flags. Seed has a QUERIED doc (Suresh, R-013) for the fix-and-resubmit demo.
- `OrganizationPurgeService` extended (attachments / settlement lines / claim closes / receive docs, FK-safe). `GlobalExceptionHandler`: `DataIntegrityViolation` → 409, upload-too-large → 400.
- Frontend: `NewReceiptPage` (`/new-receipt`, incl. `?editDoc=` resubmit mode), `AddPaymentModal`, `ViewReceiptsModal` (button, not thumbnails), `MyEntriesPage` (`/my-entries`); Cashier home wired (quick-action row + real Add Payment / View Receipts / history figures / search outstanding).
- Help stubs: `cashier/creating-a-receipt.md`, `cashier/adding-a-payment.md`, `cashier/fixing-a-queried-entry.md`
- Tests: backend 56 pass / 2 skipped (Testcontainers — run in CI). Frontend tsc · lint · vitest · build all green.

### Stage 5 — Expense document ✅ (verified on Neon)
**Demo:** Cashier creates an expense (inline receiver, optional job-card tag), picks category/sub-category, sees the limit warning, submits. Add Expense appends lines until the Accountant closes it. Transfer-to-Claim works on warranty/AMC/goodwill job cards. My Entries lists receipts + expenses together.

- V13 (`expense_mode` + `requires_bank` / `requires_ref`; `expense_business_status` + `triggers_claim`; demo rows back-filled) · V14 (`expense_document` incl. `over_limit` / `last_modified_by`, `expense_line`; `audit_event` CHECK gains `TRANSFERRED_TO_CLAIM`; `lower(document_no)` search indexes on both document tables) · V15 seed (5 expense docs — over-limit, unnumbered draft, CLOSED, Transfer-to-Claim, plus a within-limits multi-line; JUL26 `E` sequence rows). See rev 10.
- `POST /api/v1/expenses` — one flow: `receiverId` OR inline `receiverName` (deduped), optional `jobCardId`, `lines[]`, optional `submit`. No branch field — posts under the cashier's home branch. `PATCH /expenses/{id}` edits the header while DRAFT/QUERIED; `submit` / `resubmit` / `lines` (Add Expense) / line edit+delete; `transfer-to-claim`; document + line attachments.
- New Expense always creates a fresh document — no one-open-doc invariant (nothing aggregates toward a figure the way Pending Amount does).
- `over_limit` — stored, recomputed on every line change (`amount > expense_sub_category.limit_amount`); flags for FM approval, never blocks. Per-line `overLimit` in the response.
- Lines addable until CLOSED (Stage 7) or REJECTED. `ExpenseWorkflowStatus` adds `CLOSED`.
- Transfer to Claim — **any** expense may be transferred (no job card / claim-type requirement — promotional-activity claims have no job card; AGENT.md updated). Blocked only when the document is REJECTED / CLOSED or awaiting FM approval. Endpoint and the plain status path behave the same. Sets the `triggers_claim` status; `TRANSFERRED_TO_CLAIM` audit event. (Earlier revs required a claim-type job card — `requireClaimEligible` and the `claimEligible` response flag were removed.)
- Doc numbers — `{branchCode}-{MONKEY}-E-{seq:03d}` (`OOR-AUG26-E-001`), on submit, gap-free (`DocumentNumberService`, `DocType.E`); line ids `{doc}-L{n}`.
- Cross-branch write block — `ExpensePostingGuard` (mirrors `ReceivePaymentGuard`): `role == CASHIER`, home-branch only; a `jobCardId` must be in that branch. 409 names both branches.
- `GET /api/v1/my-entries` now merges receipts + expenses (`kind`), newest-first, `overLimit` flag. `SearchService` matches receive + expense `document_no` (branch-scoped → customer).
- `AttachmentService` handles expense parents (freeze on close/approve — Stage 7). `OrganizationPurgeService` extended (expense lines / docs).
- Masters: `expense-modes` expose `requiresBank` / `requiresRef`; `expense-statuses` expose `triggersClaim` (all editable via `/masters/{type}`).
- Frontend: `NewExpensePage` (`/new-expense`, incl. `?customerId=` / `?jobCardId=` prefill, `?editDoc=` resubmit), category→sub-category cascade, per-line limit warnings, Transfer to Claim button; `MyEntriesPage` shows both kinds; Cashier home "New Expense" (quick-action + history card) wired.
- Help stub: `cashier/recording-an-expense.md`
- Tests: backend 68 pass / 2 skipped (Testcontainers — CI). `ExpenseDocumentServiceTest`, `ExpensePostingGuardTest`, `AttachmentServiceTest` (+ expense cases). Frontend tsc · lint · vitest · build all green.

### Stage 6 — Cash document + day close ✅ (verified on Neon)
**Demo:** Cashier opens the Cash page, sees the live drawer position + breakdown, adds Cash In / Out movements (each its own C-numbered doc), closes the day with a variance remark. Closing locks the date against new cash movements *and* backdated cash-mode receipt/expense lines. My Entries lists receipts + expenses + cash together.

- V16 (`settlement_mode` + `expense_mode` `is_cash` flag, back-filled Cash / Adv-Cash) · V17 (`cash_document` single-movement + `branch_cash_opening` + `cash_day_close`) · V18 seed (OOR opening ₹10,000, four cash docs C-001…C-004 incl. a QUERIED one, one historical `cash_day_close`). See rev 11.
- `CashWorkflowStatus` = DRAFT / SUBMITTED / VERIFIED / APPROVED / QUERIED / REJECTED (full six, like every other document).
- `POST /api/v1/cash-documents` — one IN or OUT movement, single amount, no sub-lines, no branch field (posts under the cashier's home branch). `PATCH` (draft/queried) · `submit` · `resubmit` · delete-a-draft. Verify + approve land with the Stage 7 queue.
- `GET /api/v1/cash/drawer?branchId=&date=` — `DrawerService`: `opening + cash-mode receipts + cash IN − cash-mode expenses − cash OUT`, counting non-DRAFT/non-REJECTED contributors (a comment states the REJECTED-means-returned assumption). Response bundles the breakdown, the close state, and the day's movements.
- `POST /api/v1/cash/opening` — ACCOUNTANT, once per branch, for a branch in their access.
- `POST /api/v1/cash/close-day` — CASHIER: counted amount → auto `variance`; remark mandatory when variance ≠ 0; future date and re-closing refused. `cash_day_close` locks the `(branch, date)`.
- **`CashDateLock`** — a close refuses any *cash-mode* settlement / expense line dated on/before the branch's latest close (add / edit / delete), not just new cash documents. Small component, `CashDayCloseRepository` only — no service cycle.
- `is_cash` exposed on `settlement-modes` / `expense-modes` masters (Owner-editable).
- `GET /api/v1/my-entries` merges cash (`kind = "CASH"`); a queried cash movement opens at `/cash?editDoc=`.
- `OrganizationPurgeService` extended (cash documents / closes / openings).
- Frontend: `CashPage` (`/cash`, cashier nav + home quick-card) — drawer breakdown card, movements table, Cash In / Cash Out modal, Close Day modal (live variance, conditional remark), `?editDoc=` fix-and-resubmit. No HTML mockup — built from AGENT.md.
- Help stubs: `cashier/cash-in-and-out.md`, `cashier/closing-the-day.md`
- Tests: backend 82 pass / 2 skipped (Testcontainers — CI). `DrawerServiceTest`, `CashCloseServiceTest`, `CashDocumentServiceTest`. Frontend tsc · lint · vitest · build all green.

### Stage 7 — Accountant review queue ✅ (verified on Neon)
**Demo:** Accountant sees the queue, verifies / overrides / queries / rejects. Cashier sees queried items in My Entries and fixes + resubmits. Matches `review-close.html` Accountant view.

- No migration — override columns, workflow / event-type CHECKs, and queue indexes all pre-existed (V11/V14). See rev 13.
- `com.dams.review`: `ReviewGuard` (ACCOUNTANT + branch scope + maker-checker), `ReviewService`, `ReviewController`.
- Endpoints: `GET /api/v1/review/{receipts,expenses}`; `POST /api/v1/{receipts,expenses}/{id}/verify` · `/query` · `/reject` · `/lines/{lineNo}/override`; `POST /api/v1/expenses/{id}/close`. (`/resubmit` for CASHIER already shipped Stage 4/6.)
- Review actions do not set `last_modified_by`. `closeExpense` needs APPROVED when over-limit. Line override recomputes `over_limit` (expense) / re-runs auto-settle (receipt).
- Detail GET (`/{receipts,expenses}/{id}`) is now branch-scoped for every role via `BranchScope`.
- `history` (humanised audit events) added to both document responses.
- Frontend: `accountant/ReviewQueuePage.tsx` (Accountant home) — two-pane queue + overview + detail with inline override/query/reject; `api/review.ts`; query-note banner on New Receipt / New Expense.
- Help stubs: `accountant/reviewing-the-queue.md`, `accountant/overriding-an-amount.md`, `accountant/closing-an-expense.md`
- Tests: backend 102 pass / 2 skipped (`ReviewGuardTest`, `ReviewServiceTest`). Frontend tsc · lint · vitest · build green.

### Stage 8 — FM approval, claim closing, Override Audit ✅ (verified on Neon)
**Demo:** FM approves / queries / rejects. FM closes Warranty/AMC/CG claims via `POST /job-cards/{id}/close-claim` with an optional final override ("Overridden · Final" everywhere after). Owner sees the org-wide Override Audit; Finance Managers see assigned branches. Matches `review-close.html` FM view.

- **V19** — `audit_event.branch_id` (nullable), backfilled; index for the override-audit query. See rev 14.
- **FM queue = every VERIFIED receipt and expense** ("Awaiting Final Approval"), plus (receipts) open claims + recently closed. `GET /api/v1/review/fm/{receipts,expenses}`.
  **Open claims (rev 40) = a claim-type job card with a live receive document in
  SUBMITTED / QUERIED / VERIFIED / APPROVED (never DRAFT or REJECTED) and no `claim_close`** —
  visible from the moment the receipt enters the workflow, not only once approved, so a claim
  is never indistinguishable from an ordinary receipt in the awaiting list. One row per job
  card, aged from the oldest submission. Each row carries its workflow status; **closing still
  requires every live doc APPROVED** (AGENT.md closing-rule #3 — unchanged). The Owner
  dashboard's `outstanding` list keeps its own APPROVED-only rule, so money figures there do
  not double-count claims still in review.
- Endpoints: `POST /api/v1/{receipts,expenses}/{id}/approve`; `query` / `reject` now dispatch on role (Accountant SUBMITTED→QUERIED/REJECTED, FM VERIFIED→QUERIED/REJECTED); `POST /api/v1/job-cards/{id}/close-claim {finalAmount, reason?}` (FM only, claim category, all receive docs APPROVED, one txn: immutable `claim_close` + `settled=true` on every open doc + freeze + SETTLED/CLOSED audit; reason required when `finalAmount ≠ Σ lines`).
- Post-close locks (now test-covered): `PATCH /job-cards` category/status → 409, `POST /receipts` → 409, `pending_amount` = 0.
- **Override Audit** — `GET /api/v1/override-audit?userId=&branchId=&from=&to=` (OWNER + FM). Merges Accountant line overrides (`OVERRIDE` audit rows) **and** FM claim-close overrides (`claim_close.overridden`, `kind: "claim"`) in one newest-first feed; 90-day default.
- `JobCardResponse` / `ReceiveDocumentResponse` gain `claimOverridden` / `claimOverrideReason` (+ `claimClosedByName` / `claimClosedAt`).
- Decisions: FM query/reject → **QUERIED** (to the cashier). close-claim needs all receive docs **APPROVED**. FM maker-checker is against `created_by` / `last_modified_by` only.
- Frontend: `review/reviewShared.tsx` (`RecordCard` / `QueryRejectBox` shared by both queues); `finance/FmQueuePage.tsx` (FM home — 3-section queue, Approve/Query/Reject, claim-close modal, closed-claim summary); `overrideaudit/OverrideAuditPage.tsx` (`/override-audit`, OWNER + FM nav).
- Help stubs: `finance-manager/approving-entries.md`, `closing-a-claim.md`, `override-audit.md`
- Tests: backend 118 pass / 2 skipped (`ClaimCloseServiceTest` ×7, `OverrideAuditServiceTest` ×2, `ReviewServiceTest` FM cases, `ReviewGuardTest` FM). Frontend tsc · lint · vitest · build green.

### Stage 8.5 — Cash review ✅ (built; backend green on Neon)
**Why:** AGENT.md decision #1 says cash documents use "the same maker-checker workflow (Submitted → Verified → Approved) as every other document", and the plan's endpoint list has `POST /api/v1/cash-documents/{id}/verify` · `/approve`. Stage 6 built `CashWorkflowStatus` with all six values *and said "verify + approve land with the Stage 7 queue"* — then Stages 7–8 only wired receipts and expenses. A new cash document currently can't move past SUBMITTED. This closes that.

- **No migration** — `CashWorkflowStatus` and the `audit_event` CHECK already cover all six.
- `CashDocumentService` gains `verify` (ACCOUNTANT, SUBMITTED→VERIFIED), `approve` (FM, VERIFIED→APPROVED), and role-dispatched `query` / `reject` (Accountant from SUBMITTED, FM from VERIFIED → QUERIED / REJECTED) — reusing `ReviewGuard` (role + branch scope + maker-checker). Cash has no lines, so no override. Audit each transition with `branch_id`.
- Endpoints: `POST /api/v1/cash-documents/{id}/verify` · `/approve` · `/query` · `/reject`.
- Queue: a **Cash** tab in `ReviewQueuePage` (Accountant) and `FmQueuePage` (FM) alongside Receipts / Expenses — `GET /api/v1/review/cash` (SUBMITTED, in the accountant's branches) and the cash arm of `GET /api/v1/review/fm/cash` (VERIFIED, in the Finance Manager's assigned branches). A lightweight cash detail panel (direction / date / amount / bank / ref / remark + History + action bar) — `RecordCard` is line-oriented, cash gets its own compact view.
- Cashier side already works: the Cash page movements table shows the status badge and "Fix & Resubmit" on QUERIED; add the query-note banner to the movement modal (parity with New Receipt / New Expense).
- Tests: `CashDocumentServiceTest` gains verify / approve / query / reject cases (maker-checker, wrong-state, role).

### Stage 9 — Owner dashboard ✅ (built; backend green on Neon; perf-tuned rev 15)
**Demo:** Owner sees KPI cards, trend chart, donut, branch comparison, expenses-by-category, outstanding, activity feed — filterable by branch and by period (Today / Month-to-date). Matches `owner-dashboard.html` dashboard tab. (Team & Branches is already its own screen since Stage 2.)

- **No migration.** Also wires `branch_id` into the maker-side audit calls (`ReceiveDocumentService` / `ExpenseDocumentService` / `CashDocumentService` / `JobCardService` — CREATED / SUBMITTED / LINE_ADDED / SETTLED / CATEGORY_CHANGED) so the activity feed filters by branch for new data (V19 backfilled history).
- **Money figures count APPROVED documents only** (dashboard = verified, Tally-grade numbers); **Cash In/Out (`cash_document`) is excluded from Collections and Expenses** everywhere (AGENT.md decision #1) — it only affects the cash-in-hand KPI.
- `DashboardService` + endpoints (OWNER + FINANCE_MANAGER):
  - `GET /api/v1/dashboard/summary?branchId=&period=today|mtd` → `{ kpis: {collections, expenses, net, cashInHand, pendingReview}, trend: [{date, collections, expenses}] (14-day), byMode: [{mode, amount}], byCategory: [{category, amount}], branchComparison: [{branchCode, branchName, collections, expenses, net, cashInHand, lastClosed, variance, pendingReview}] }`
  - `GET /api/v1/dashboard/outstanding?branchId=` → job cards with `pending_amount > 0` + open claims (APPROVED claim, no `claim_close`) — B2B credit, part-paid jobs, warranty claims "awaiting Eicher settlement"
  - `GET /api/v1/dashboard/activity?branchId=&limit=` → recent audit events joined to doc + actor
  - `cashInHand` reuses `DrawerService.position(branch, today)`; new grouped `sum…` queries on `SettlementLineRepository` / `ExpenseLineRepository` (by branch, by mode/category, by day) for the rest.
- Frontend: `owner/DashboardPage.tsx` (Owner home) — branch + period segments, KPI row with count-up, Collections-vs-Expenses trend (`recharts` area/line), collections-by-mode donut (`recharts` pie), expenses-by-category horizontal bars, branch-comparison table, outstanding list, activity feed; `api/dashboard.ts`. `recharts` is already a dependency.
- Help stubs: `owner/reading-the-dashboard.md`, `owner/comparing-branches.md`
- Tests: `DashboardServiceTest` — KPI math (only APPROVED, `cash_document` excluded), by-mode / by-category grouping, branch + period filter, outstanding includes open claims.

### V20 — full demo seed (accompanies Stage 8.5 + 9)
One additive Flyway migration (`DO $$`, guarded on the demo org) so **every screen for every role has realistic content** and every workflow state is visible somewhere, across all three branches. Supersedes the earlier "top up the seed" idea.

- +~4 customers / vehicles / job cards spread across OOJ / OOB / OOR (some B2B with GST).
- **Receipts** — a part-paid one (Pending > 0), a fully-settled one, one each SUBMITTED / QUERIED / VERIFIED / REJECTED, and **2 open warranty / AMC claims** (APPROVED, `is_claim`, no `claim_close`: one no-payment, one part-paid) for the FM to close live.
- **Expenses** — 2 VERIFIED (one over-limit) for the FM queue, one "Awaiting Receipt", one "Received Receipt", one REJECTED (keep the existing SUBMITTED / DRAFT / CLOSED).
- **Claims** — fix `OOB-JUL26-R-022`'s settlement line to the full ₹23,101 billed so its existing close reads correctly as an override (`₹23,101 → ₹22,875`); + one non-overridden closed claim so "Recently closed" has two.
- **Cash** — OOB + OOJ get an opening, ~3 movements, a day-close and one QUERIED movement each; plus a VERIFIED and an (review-)APPROVED cash doc so the Stage-8.5 cash lane isn't empty; OOR gets a more recent close so "today's drawer" isn't stale.
- **Override Audit** — one settlement-line override + one expense-line override (each with its `OVERRIDE` audit row + `original_amount`, `branch_id` set).
- **Audit history** — CREATED → SUBMITTED → VERIFIED → APPROVED trails (with `branch_id`) on the seeded docs so review "History" panels read as a timeline.
- `document_sequence` counters bumped so live submits don't collide.
- **Not seeded:** attachments (need a real stored object — testers upload their own).

### Stage 10 — Super Admin panel ✅ (frontend only — built rev 15)
**Demo:** Super Admin sees all orgs, onboards a new one, toggles active. Same visual language.

- Super Admin frontend panel (no new backend)
- Org list table, onboard modal (shows the invite link to copy), active toggle
- Help stubs: `super-admin/onboarding-an-organization.md`

### Stage 11 — Help Center ✅ (framework rev 15; layout fix + full content rewrite rev 16; text-only by owner decision; contextual "?" deferred)
**Demo:** Every role opens Help from the shell and sees a clean, role-scoped table of contents that starts with a "Your role in DAMS" orientation article, then task walkthroughs in plain language. (Original plan had a screenshot per step + a contextual "?" per screen — screenshots dropped in rev 15, "?" deferred.)

- Help framework: `frontend/src/help/<role>/*.md` + a manifest per role (slug, title, order, which screen(s) link to it)
- `HelpDrawer` / `/help` route: role-scoped TOC, article renderer (`react-markdown` + `remark-gfm`), in-help search over titles + body
- Contextual `?` control wired into each screen header → deep-links to its article *(deferred)*
- ~~Quality pass~~ ✅ **rev 16** — all 19 task articles rewritten in a fuller plain-language voice + a "Your role in DAMS" orientation article per role; drawer layout bug fixed. ~~capture screenshots~~ — dropped, text-only (rev 15)
- Articles: Cashier (finding a customer, creating a receipt, adding a payment, recording an expense, cash in/out, closing the day, fixing a queried entry), Accountant (reviewing the queue, overriding an amount, closing an expense), Finance Manager (approving entries, closing a claim, override audit), Owner (team & branches, masters, reading the dashboard, comparing branches), Super Admin (onboarding an organization)
- No backend, no migration

### Post-review hardening (after client sign-off — not v1)
- Persistent login: `POST /auth/refresh`, refresh-token rotation, "remember me", session survives browser restart
- `prod` seed profile (masters only, no dummy org/users); remove/guard V11 test seed
- Revisit DB topology (dedicated prod Neon project or self-hosted Postgres), reinstate a local Postgres option if wanted
- Real `EmailService` implementation (SMTP/provider)

---

## Resolved (locked in rev 4)

1. **Cash model** — `CashDocument` = one single In/Out movement (matches
   AGENT.md decision #1), `CashDayClose` + `BranchCashOpening` alongside.
2. **Attachments** — separate `attachment` table, `0..n` per line / document.
3. **`last_modified_by`** — on receive / expense / cash documents; maker-
   checker guard is actor ≠ `created_by` and ≠ `last_modified_by`.
4. **Job-card `category_id` / `business_status_id`** — mutable via
   `PATCH /job-cards/{id}` **until** a `ClaimClose` exists (then 409);
   `category_id` changes are audited (`CATEGORY_CHANGED`).
5. **Frontend tests** — Vitest + React Testing Library.
6. **Closed-claim guard** — `POST /receipts` refuses (409) when the target
   job card has a `ClaimClose`.
7. **ClaimClose → Pending Amount** — `pending_amount` is 0 once a
   `ClaimClose` exists (settled at `final_amount`), never the raw shortfall.
8. **ClaimClose → settled** — close-claim, in the same transaction, flips
   `settled = true` on every still-open ReceiveDocument of the job card.

## Other things I flagged in the plan (already folded in above)

- `DocumentSequence` needs an explicit row-lock / upsert-returning strategy
  for gap-free numbering under concurrent submits — now stated in the entity.
- `AuditEvent` needed an `actor_type` (USER/SYSTEM) + nullable `actor_id`
  for system-triggered events like auto-settle — added.
- Attachment retrieval is via `GET /attachments/{id}` returning a short-lived
  signed URL, not per-parent GET endpoints — endpoint list simplified.
- "Today" is date-sensitive (drawer, day-close, My Entries) — pinned to
  Asia/Kolkata.
- Refresh tokens: stateless JWT pair, no server store in v1 — stated.
