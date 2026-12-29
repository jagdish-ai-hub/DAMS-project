# Reviewing the queue

Your home screen is the **Review Queue**. It shows every entry a cashier has submitted in your branches that's now waiting on you. Working through it is the main part of your day — until you act on an entry, it goes nowhere.

## Work an entry

1. Use the toggle at the top of the list to switch between **Receipts**, **Expenses** and **Cash**.
2. Click an entry. The right pane shows its header, every line, and its full history so far.
3. Decide:
   - **Verify** — the entry is correct. A **cash or bank receipt** (not a claim, not marked Credit, every payment in a mode your owner ticked *No Finance step needed*) is **finished right here — it becomes Approved and never goes to the finance manager**. Anything else — a claim, a Credit receipt, a payment in another mode — moves on to the finance manager for final approval.
   - **Query** — you need the cashier to check or change something. Type your question; the entry goes back to them and shows highlighted in their **My Entries**. When they fix and resubmit, it returns to your queue.
   - **Reject** — the entry shouldn't stand at all (a duplicate, or made in error). Type the reason. A rejected entry is closed for good; the cashier starts a fresh one if they need to.

## When the finance manager sends one back to you

If the finance manager has a question about an entry you already verified, it comes back to **you**, not the cashier — it shows in this same queue tagged **Queried by Finance**, with their note in the History. Fix it with the same **Override** tools you'd use on a fresh entry if the figures need changing, then press **Resend to Finance**. It goes straight back to them — the cashier is never involved in this loop.

## Good to know

- You **can't review an entry you created or last changed** — a different accountant has to do that one.
- For a claim, a Credit receipt, or a payment in a mode that needs Finance, verifying is **not** the finish line — the money doesn't count in the owner's dashboard until the finance manager approves it. A cash or bank receipt is finished when you verify it.
- On the Receipts tab, the **Cash & bank** chip lists the receipts that finish when you verify; you can select several and approve them in one go.
- If a line's amount is simply wrong and you know the right figure, you can **override** it instead of querying — see *Overriding an amount*.

## The overview

With nothing selected, the right pane summarises the queue: how many entries are waiting, their total value, and a branch-by-branch breakdown. Click any row there to open it.

Clicking a count box opens the **Pending & closed** window — a full list you can narrow by type, status, branch and date.

## Exporting a list to Excel

In the Pending & closed window, **Export to Excel** (bottom-right) downloads exactly the rows the window is showing, in the same order. Change the filters first and the file changes with them; if you don't touch them, you get what the box you clicked opened with. The receipts and expenses files use the accounts team's import layout: coded column headers (TXNDT, TXNREF, BRNCD …), a CLMAMT column with the amount claimed, status and workflow status near the end, and — for a closed claim — the final amount (CLMFNLAMT) and the reason it differs (CLMOVDRMRK) as the last two columns. The receipts file also carries the customer's GST No (CUSTGST).

For example: you open *Pending*, pick branch PUN and 1–7 Oct, and see 3 receipts worth ₹45,000. The file has one row per payment line — receipt RCV-0012, paid ₹15,000 cash and ₹5,000 UPI, appears on two rows, with the customer, vehicle, job card and invoice repeated on each. The **Transaction Amount** column is filled only on each receipt's first row, so it adds up to ₹45,000 — the same total as the window — and a **Total** row at the bottom shows it.

## Changed by cashier

Until you press **Verify**, the cashier can still correct an entry. It is then marked **Changed by cashier**, and the card shows their reason with the old and new figures.

If they change it while you have it open, **Verify** is refused. Reload the page, check the new figures and verify again.
