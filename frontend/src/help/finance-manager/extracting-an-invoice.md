# Extract invoice (beta)

This tool reads an Eicher dealer PDF and shows you what is on it, as tables. You can correct anything it read wrongly and **save** the result as a record. Saving does **not** create or change a job card, receipt, expense or claim.

## Use it

1. On **Approvals & Claims**, press **Extract invoice (beta)**.
2. Choose a PDF — a customer **tax invoice**, a **warranty claim** or **AMC claim** invoice, or a **counter-sale spares invoice** (parts sold without a job card) — and press **Read the PDF**.
3. You get:
   - **Document details** — invoice / claim number, job card number, vehicle, chassis, customer, GST.
   - **Spares**, **Lube** and **Labour** tables — code, HSN/SAC, description, quantity, amount, discount, taxable, tax and total. A warranty or AMC claim also shows man-hours × rate, handling and TDS. A counter-sale invoice lists the parts with the vehicle number from “Receiver PO No”.
   - **Replaced under warranty / AMC / FOC** — items listed with no charge.
   - **Totals printed on the document**, and the HSN summary.
4. Press **Download CSV** to open the lines in Excel.

## Edit and Save

- **Edit** makes every figure editable — the details at the top, each line, the totals and the HSN summary. You can remove a line that should not be there, or add one that was missed. The checks re-run as you type, so you can see at once whether your correction makes the document add up.
- **Done editing** returns to the normal view. **Discard edits** goes back to exactly what was read from the PDF.
- **Save** keeps the document as a record. If some checks fail, or the same invoice / claim number is already saved, you are told and asked to confirm — saving is never blocked.
- A record that was changed after reading is marked **Edited**, and the record keeps the figures as first read as well as the saved ones.
- Every saved record appears in **Saved invoices** at the bottom of the page. **Open** shows it read-only. A saved record is never changed; to correct one, read the PDF again and save a new copy.

## Can I trust it?

Look at the line under the title.

- **Green — “All N checks passed”.** Every line was recomputed and every section, the invoice total and the HSN summary match the totals the document prints. A missed or misread row would break one of them.
- **Red — “x of N checks failed”.** Don’t rely on that read. Open **Checks** to see which figure doesn’t add up, and compare it with the PDF.
- **Amber — “Nothing could be checked”.** The file isn’t one of the formats this tool reads.

Now and then a PDF prints an amount with its last digit cut off (for example `660,152.5`). The tool completes it only when the rest of that row proves the missing digit, and the Checks list says so.

Long descriptions that wrap over several lines are read from their position on the page; the checks can’t prove the wording, so glance at those.

## Limits

- It reads PDFs that carry real text (the Eicher dealer invoices do). A scanned photo can’t be read.
- Files up to 5 MB. The PDF itself is never stored — only the figures you save.
