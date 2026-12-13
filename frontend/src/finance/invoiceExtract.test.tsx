import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import InvoiceExtractPage from './InvoiceExtractPage'
import { buildInvoiceCsv } from './invoiceExtractCsv'
import { invoiceExtractApi, type InvoiceExtract } from '../api/invoiceExtract'

vi.mock('../api/invoiceExtract', () => ({ invoiceExtractApi: { extract: vi.fn(), recheck: vi.fn(), save: vi.fn(), listSaved: vi.fn(), getSaved: vi.fn() } }))
vi.mock('../help/HelpButton', () => ({ default: () => null }))

const base: InvoiceExtract = {
  fileName: 'inv.pdf',
  documentType: 'TAX_INVOICE',
  documentLabel: 'Tax invoice (IGST)',
  header: [
    { label: 'Invoice No.', value: '7731162600134' },
    { label: 'Job Card No. (Eicher)', value: '4010734608' },
    { label: 'Vehicle Reg No.', value: 'CG00AA0003' },
  ],
  spares: [
    { page: 1, sno: '1', code: 'ID334315', hsnSac: '84212300', gstRate: 18, description: 'MAIN FILTER KIT', qty: 1, uom: 'NOS', unitAmount: 1555.08, discount: 155.51, taxable: 1399.57, igst: 251.92, total: 1651.49 },
    { page: 1, sno: '2', code: 'IE451148', hsnSac: '85124000', gstRate: 18, description: 'WIPER BLADE (550MM)', qty: 2, uom: 'NOS', unitAmount: 470.34, discount: 0, taxable: 940.68, igst: 169.32, total: 1110 },
  ],
  lube: [{ page: 2, sno: '1', code: 'IM300905L', hsnSac: '27101972', description: 'EICHER Life Max Green 209 LTR, with "quotes"', qty: 10, uom: 'NOS', unitAmount: 381.36, discount: 381.36, taxable: 3432.24, igst: 617.8, total: 4050.04 }],
  labour: [],
  freeItems: [{ sno: 1, itemCode: '0116SC1', description: 'FREE SERVICE -1', quantity: 3 }],
  totals: [{ label: 'Invoice amount', value: 16644.11 }],
  hsnSummary: [{ hsn: '84212300', taxable: 1399.57, total: 1651.49 }],
  checks: [{ name: 'spares #1 taxable = amount - discount', ok: true }, { name: 'spares: sum of line totals = printed sub total', ok: true }],
  problems: [],
  checksPassed: 2,
  checksTotal: 2,
}

function renderPage() {
  return render(<MemoryRouter><InvoiceExtractPage /></MemoryRouter>)
}

describe('Extract invoice (test tool, rev 98)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    window.HTMLElement.prototype.scrollIntoView = vi.fn()      // the error banner scrolls itself into view; jsdom has no such method
    vi.mocked(invoiceExtractApi.extract).mockResolvedValue({ data: base } as never)
    vi.mocked(invoiceExtractApi.listSaved).mockResolvedValue({ data: [] } as never)
    vi.mocked(invoiceExtractApi.recheck).mockImplementation((async (d: InvoiceExtract) => ({ data: d })) as never)
  })

  it('reads nothing until a PDF is chosen', () => {
    renderPage()
    expect(screen.getByRole('button', { name: 'Read the PDF' })).toBeDisabled()
    expect(screen.getByText(/nothing is posted to a job card, receipt or expense/i)).toBeInTheDocument()
  })

  it('uploads the PDF and shows the details, the spares / lube / labour tables and a green verdict', async () => {
    const user = userEvent.setup()
    renderPage()
    const pdf = new File(['%PDF-1.4'], 'inv.pdf', { type: 'application/pdf' })
    await user.upload(screen.getByLabelText('PDF file'), pdf)
    await user.click(screen.getByRole('button', { name: 'Read the PDF' }))

    await waitFor(() => expect(invoiceExtractApi.extract).toHaveBeenCalledWith(pdf))
    expect(await screen.findByRole('status')).toHaveTextContent('All 2 checks passed')
    expect(screen.getByText('Tax invoice (IGST)')).toBeInTheDocument()
    expect(screen.getByText('4010734608')).toBeInTheDocument()          // job card in the details

    const spares = screen.getByRole('region', { name: 'Spares' })
    expect(within(spares).getByText('MAIN FILTER KIT')).toBeInTheDocument()
    expect(within(spares).getByText('1,651.49')).toBeInTheDocument()
    expect(within(spares).getByText('2,761.49')).toBeInTheDocument()     // sum of the totals row: 1,651.49 + 1,110.00
    expect(within(spares).queryByText('Man hrs')).not.toBeInTheDocument() // a tax invoice has no man-hours column
    expect(within(screen.getByRole('region', { name: 'Lube' })).getByText('IM300905L')).toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'Labour' })).toHaveTextContent('none on this document')
    expect(screen.getByRole('region', { name: 'Replaced under warranty' })).toHaveTextContent('FREE SERVICE -1')
  })

  it('says plainly when the figures do not add up, and lists the failed checks first', async () => {
    const bad: InvoiceExtract = {
      ...base,
      checks: [{ name: 'spares #1 taxable = amount - discount', ok: true }, { name: 'spares: sum of line totals = printed sub total', ok: false, detail: '8248.48 vs 8356.48' }],
      checksPassed: 1,
    }
    vi.mocked(invoiceExtractApi.extract).mockResolvedValue({ data: bad } as never)
    const user = userEvent.setup()
    renderPage()
    await user.upload(screen.getByLabelText('PDF file'), new File(['%PDF-1.4'], 'inv.pdf', { type: 'application/pdf' }))
    await user.click(screen.getByRole('button', { name: 'Read the PDF' }))

    expect(await screen.findByRole('status')).toHaveTextContent('1 of 2 checks failed')
    expect(screen.getByText(/8248\.48 vs 8356\.48/)).toBeInTheDocument()
  })

  it('shows the server message when the file cannot be read', async () => {
    vi.mocked(invoiceExtractApi.extract).mockRejectedValue({ response: { data: { message: 'This is not a PDF file.' } } })
    const user = userEvent.setup()
    renderPage()
    await user.upload(screen.getByLabelText('PDF file'), new File(['hello'], 'a.pdf', { type: 'application/pdf' }))
    await user.click(screen.getByRole('button', { name: 'Read the PDF' }))

    expect(await screen.findByText('This is not a PDF file.')).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'Spares' })).not.toBeInTheDocument()
  })
})

async function readIt(user: ReturnType<typeof userEvent.setup>) {
  renderPage()
  await user.upload(screen.getByLabelText('PDF file'), new File(['%PDF-1.4'], 'inv.pdf', { type: 'application/pdf' }))
  await user.click(screen.getByRole('button', { name: 'Read the PDF' }))
  await screen.findByText('Tax invoice (IGST)')
}

describe('Extract invoice — Edit and Save (rev 102)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    window.HTMLElement.prototype.scrollIntoView = vi.fn()
    vi.mocked(invoiceExtractApi.extract).mockResolvedValue({ data: base } as never)
    vi.mocked(invoiceExtractApi.listSaved).mockResolvedValue({ data: [] } as never)
    vi.mocked(invoiceExtractApi.recheck).mockImplementation((async (d: InvoiceExtract) => ({ data: d })) as never)
    vi.mocked(invoiceExtractApi.save).mockResolvedValue({ data: { saved: true, id: 31, duplicates: [] } } as never)
  })

  it('shows Edit and Save only after a PDF has been read', async () => {
    const user = userEvent.setup()
    renderPage()
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument()

    await user.upload(screen.getByLabelText('PDF file'), new File(['%PDF-1.4'], 'inv.pdf', { type: 'application/pdf' }))
    await user.click(screen.getByRole('button', { name: 'Read the PDF' }))

    expect(await screen.findByRole('button', { name: 'Edit' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled()
  })

  it('saves an unedited read with the read copy and the same copy, and shows the record number', async () => {
    const user = userEvent.setup()
    await readIt(user)

    await user.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(invoiceExtractApi.save).toHaveBeenCalledWith(base, base, false))
    expect(await screen.findByText(/Saved \(record #31\)/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument()
    expect(invoiceExtractApi.listSaved).toHaveBeenCalledTimes(2)       // once on opening, once after saving
  })

  it('lets a figure be edited, re-checks it on the server, marks the document Edited and saves the edited copy', async () => {
    const user = userEvent.setup()
    await readIt(user)

    await user.click(screen.getByRole('button', { name: 'Edit' }))
    const total = screen.getByLabelText('Spares line 1 Total')
    await user.clear(total)
    await user.type(total, '1651.99')

    await waitFor(() => expect(invoiceExtractApi.recheck).toHaveBeenCalled(), { timeout: 3000 })
    const calls = vi.mocked(invoiceExtractApi.recheck).mock.calls
    const sent = calls[calls.length - 1][0]
    expect(sent.spares[0].total).toBe(1651.99)
    expect(screen.getAllByText('Edited').length).toBeGreaterThan(0)

    await user.click(screen.getByRole('button', { name: 'Done editing' }))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled())
    await user.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(invoiceExtractApi.save).toHaveBeenCalled())
    const [readCopy, savedCopy] = vi.mocked(invoiceExtractApi.save).mock.calls[0]
    expect(readCopy.spares[0].total).toBe(1651.49)
    expect(savedCopy.spares[0].total).toBe(1651.99)
  })

  it('discards edits back to what was read', async () => {
    const user = userEvent.setup()
    await readIt(user)
    await user.click(screen.getByRole('button', { name: 'Edit' }))
    const code = screen.getByLabelText('Spares line 1 Code')
    await user.clear(code)
    await user.type(code, 'XX1')
    await user.click(screen.getByRole('button', { name: 'Discard edits' }))

    expect(screen.queryByRole('button', { name: 'Discard edits' })).not.toBeInTheDocument()
    expect(screen.getByText('ID334315')).toBeInTheDocument()
  })

  it('warns, but still allows saving, when checks fail', async () => {
    vi.mocked(invoiceExtractApi.extract).mockResolvedValue({
      data: { ...base, checks: [{ name: 'spares #1 total = taxable + tax', ok: false, detail: '1651.99 vs 1651.49' }], checksPassed: 0, checksTotal: 1 },
    } as never)
    const user = userEvent.setup()
    await readIt(user)

    await user.click(screen.getByRole('button', { name: 'Save' }))

    expect(await screen.findByRole('alertdialog', { name: 'Confirm save' })).toHaveTextContent('1 check do not pass')
    expect(invoiceExtractApi.save).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: 'Save anyway' }))
    await waitFor(() => expect(invoiceExtractApi.save).toHaveBeenCalledTimes(1))
    expect(await screen.findByText(/Saved \(record #31\)/)).toBeInTheDocument()
  })

  it('warns about an invoice number that is already saved and saves another copy only when confirmed', async () => {
    vi.mocked(invoiceExtractApi.save)
      .mockResolvedValueOnce({ data: { saved: false, duplicates: [{ id: 7, documentType: 'TAX_INVOICE', documentLabel: 'Tax invoice (IGST)', fileName: 'old.pdf', checksPassed: 2, checksTotal: 2, edited: false, savedAt: '2026-12-10T10:00:00Z', savedByName: 'Asha' }] } } as never)
      .mockResolvedValueOnce({ data: { saved: true, id: 32, duplicates: [] } } as never)
    const user = userEvent.setup()
    await readIt(user)

    await user.click(screen.getByRole('button', { name: 'Save' }))

    const box = await screen.findByRole('alertdialog', { name: 'Confirm save' })
    expect(box).toHaveTextContent('already saved')
    expect(box).toHaveTextContent('Record #7')
    await user.click(screen.getByRole('button', { name: 'Save another copy' }))
    await waitFor(() => expect(invoiceExtractApi.save).toHaveBeenLastCalledWith(base, base, true))
    expect(await screen.findByText(/Saved \(record #32\)/)).toBeInTheDocument()
  })

  it('lists the saved invoices and opens one read-only', async () => {
    vi.mocked(invoiceExtractApi.listSaved).mockResolvedValue({ data: [{ id: 5, documentType: 'TAX_INVOICE', documentLabel: 'Tax invoice (IGST)', fileName: 'a.pdf', docNo: '7731162600134', jobCardNo: '4010734608', vehicleNo: 'CG00AA0003', grandTotal: 16644.11, checksPassed: 2, checksTotal: 2, edited: true, savedByName: 'Asha', savedAt: '2026-12-10T10:00:00Z' }] } as never)
    vi.mocked(invoiceExtractApi.getSaved).mockResolvedValue({ data: { row: { id: 5, documentType: 'TAX_INVOICE', documentLabel: 'Tax invoice (IGST)', fileName: 'a.pdf', checksPassed: 2, checksTotal: 2, edited: true, savedByName: 'Asha', savedAt: '2026-12-10T10:00:00Z' }, invoice: base, read: base } } as never)
    window.scrollTo = vi.fn() as never
    const user = userEvent.setup()
    renderPage()

    const list = await screen.findByRole('region', { name: 'Saved invoices' })
    expect(within(list).getByText('7731162600134')).toBeInTheDocument()
    expect(within(list).getByText('Edited')).toBeInTheDocument()
    await user.click(within(list).getByRole('button', { name: 'Open saved invoice 5' }))

    expect(await screen.findByText('Saved record #5')).toBeInTheDocument()
    expect(screen.getByText('MAIN FILTER KIT')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Download CSV' })).toBeEnabled()
  })
})

describe('buildInvoiceCsv', () => {
  it('has one row per line with the document it came from, quotes awkward text, and starts with a BOM', () => {
    const csv = buildInvoiceCsv(base)
    const lines = csv.replace('﻿', '').trim().split('\r\n')

    expect(csv.startsWith('﻿')).toBe(true)
    expect(lines[0]).toContain('File,Document,Invoice / claim no,Job card no,Vehicle,Section,Page,No,Code')
    expect(lines).toHaveLength(1 + 2 + 1 + 1)                                  // header + 2 spares + 1 lube + 1 free item
    expect(lines[1]).toContain('inv.pdf,Tax invoice (IGST),7731162600134,4010734608,CG00AA0003,Spares')
    expect(lines[1]).toContain('ID334315')
    expect(lines[3]).toContain('"EICHER Life Max Green 209 LTR, with ""quotes"""')
    expect(lines[4]).toContain('Free under warranty/AMC/FOC')
    expect(lines[4]).toContain('FREE SERVICE -1')
  })

  it('takes the vehicle of a counter-sale spares invoice from the receiver PO number', () => {
    const sale: InvoiceExtract = {
      ...base, documentType: 'SPARES_COUNTER', documentLabel: 'Counter-sale spares invoice (IGST)',
      header: [{ label: 'Invoice No.', value: '7730072604980' }, { label: 'Vehicle No. (Receiver PO No)', value: 'TG00AA0001' }],
      lube: [], labour: [], freeItems: [],
      spares: [{ code: 'IM300858L', description: 'EICHER Mile MAX DEF 1/20 L/(S1)', qty: 20, taxable: 1322 }],
    }
    const row = buildInvoiceCsv(sale).replace('\uFEFF', '').trim().split('\r\n')[1]

    expect(row).toContain('7730072604980,,TG00AA0001,Spares')
    expect(row).toContain('IM300858L')
  })

  it('labels the claim number and vehicle of a warranty claim', () => {
    const claim: InvoiceExtract = {
      ...base, documentType: 'WARRANTY_CLAIM', documentLabel: 'Warranty claim invoice',
      header: [{ label: 'Claim No.', value: '7731N261100138' }, { label: 'Job Card No. (Eicher)', value: '4010756021' }, { label: 'Vehicle Regn No.', value: 'OD00AA0001' }],
      spares: [], lube: [], freeItems: [],
      labour: [{ code: '0117999991', description: 'Service Van Branded', manHr: 267, ratePerHr: 22, taxable: 5874, tds: -117.48, total: 6813.84 }],
    }
    const row = buildInvoiceCsv(claim).replace('﻿', '').trim().split('\r\n')[1]

    expect(row).toContain('7731N261100138,4010756021,OD00AA0001,Labour')
    expect(row).toContain('267,22')
    expect(row).toContain('-117.48')
  })
})
