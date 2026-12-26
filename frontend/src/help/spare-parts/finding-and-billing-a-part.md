# Finding and using a spare

## Find a part

1. Open **Spare Parts → Stock**.
2. Type the **part ID** or a word from its description, for example `fender` or `MF450155`.
3. Read across the row: each column is a branch, and the number is what that branch holds. The small text under a number is the storage bin. If a branch holds more than plain New stock, each type is listed with its own bin, for example `1 Used (Good)`.
4. A blue **on the road** line means a branch has already sent some and it has not arrived yet.

Your own branch columns are shaded, so you can find them quickly. Use **All types** to look at only New, Used, Float or Other.

## Use a spare on a job card

Use this when a part from your godown goes onto a customer's job.

1. On the part's row click **Use**, or open **Use a spare** and search for it.
2. If your branch holds the part as more than one type, choose **Which stock?**. Then enter the **quantity** and the **job card number** — Eicher's own number, as printed on the job card.
3. Add the **vehicle number** if you have it.
4. Click **Use this spare**.

> **Example.** Berhampur (OOB) holds 10 plain washers (MF450155). A job comes in on job card 4010615068 and uses 4. You bill 4. OOB now shows 6, and the History shows `−4 · job card 4010615068`.

## When it says no

- **"… holds 1, so 2 cannot be used"** — your branch has fewer than you typed. Check the count, or ask another branch.
- **Float stock is not offered** — float parts are lent to the showroom, never sold. See *Float parts, types and bins*.
- **"… is a claim job card" — local spare parts are only for jobs the customer pays for. For a claim job, use the normal claim process.
- **"Your role is not allowed to use spares"** — ask your Owner to allow it in **Masters → Spare Parts**.

Billed the wrong part? Do not delete it. Ask your Inventory Manager to **Correct** the quantity with a reason; both numbers stay in the History.

## When a part's ID has changed

Eicher sometimes gives the same part a new ID (for example **EIC2** in 2024 and **EIC3** in 2026), while an older vehicle still comes in with the old part. Search for **either** ID — the part appears with its current ID and a line **earlier: EIC2** under it, with the same stock.

If you are allowed (the Owner switches this on in **Masters → Spare Parts**), click **Change ID** on the part's row, type the new ID and the reason. The stock and history stay with the part, and the old ID keeps working in search, Excel uploads and when adding a part by hand.
