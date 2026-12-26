import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import NewReceiptPage from './NewReceiptPage'
import { autofillApi, type AutofillMatch, type AutofillRead } from '../api/receiptAutofill'
import { customersApi } from '../api/customers'
import { receiptsApi } from '../api/receipts'

vi.mock('../api/masters', () => {
  const ok = (rows: unknown[]) => Promise.resolve({ data: rows })
  const row = (id: number, name: string) => ({ id, name, active: true, requiresBank: false, isCash: name === 'Cash' })
  return {
    mastersApi: {
      list: vi.fn((key: string) => ok(
        key === 'settlement-modes' ? [row(1, 'Cash')]
          : key === 'receive-categories' ? [row(1, 'Workshop')]
          : key === 'claim-types' ? [row(7, 'Warranty'), row(8, 'AMC')]
          : [])),
      listSelectable: vi.fn(() => ok([row(22, 'Received'), row(4, 'Awaiting Claim')])),
    },
  }
})
vi.mock('../api/customers', () => ({
  customersApi: { search: vi.fn(() => Promise.resolve({ data: [] })), get: vi.fn(), update: vi.fn(), vehicles: vi.fn(() => Promise.resolve({ data: [] })) },
}))
vi.mock('../api/vehicles', () => ({ vehiclesApi: { search: vi.fn(() => Promise.resolve({ data: [] })), byNumber: vi.fn(() => Promise.reject(new Error('404'))) } }))
vi.mock('../api/jobCards', () => ({
  jobCardsApi: { search: vi.fn(() => Promise.resolve({ data: [] })), get: vi.fn(), patch: vi.fn() },
}))
vi.mock('../api/receipts', () => ({ receiptsApi: { create: vi.fn(), get: vi.fn(), attachToDocument: vi.fn() } }))
vi.mock('../api/receiptAutofill', () => ({ autofillApi: { status: vi.fn(), read: vi.fn(), match: vi.fn(), outcome: vi.fn() } }))
vi.mock('./AttachmentsPanel', () => ({ default: () => null }))
vi.mock('./PrintReceiptModal', () => ({ default: () => null }))
vi.mock('./UpiQrModal', () => ({ default: () => null }))

const read: AutofillRead = {
  readId: 5, documentType: 'TAX_INVOICE', documentLabel: 'Tax invoice', checksPassed: 3, checksTotal: 3, problems: [],
  fields: {
    customerName: 'Sample Traders', phone: '9000000001', vehicleNo: 'OD00AA0001', chassisNo: 'MC2SAMPLE1', gstNo: null,
    jobCardNo: '4010000000', invoiceNo: '7731', invoiceAmount: 1200, claimKind: null, billToText: null, poNumber: null,
  },
}
const nothing: AutofillMatch = { vehicle: null, candidates: [], jobCard: null, jobCardNote: null, invoiceOn: [] }
const pdf = new File(['%PDF-'], 'invoice.pdf', { type: 'application/pdf' })

function renderPage() {
  return render(<MemoryRouter initialEntries={['/app/new-receipt']}><NewReceiptPage /></MemoryRouter>)
}

async function upload(user: ReturnType<typeof userEvent.setup>) {
  await user.upload(await screen.findByLabelText('Invoice PDF'), pdf)
  return screen.findByRole('dialog', { name: 'Check what was read' })
}

const confirmButton = () => screen.getByRole('button', { name: 'Confirm and fill' })
// The popup has a "Customer name" box too: this is the one on the form.
const formCustomer = () => screen.getByPlaceholderText('Search or type a customer name')

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(autofillApi.status).mockResolvedValue({ data: { enabled: true } } as never)
  vi.mocked(autofillApi.read).mockResolvedValue({ data: read } as never)
  vi.mocked(autofillApi.match).mockResolvedValue({ data: nothing } as never)
  vi.mocked(autofillApi.outcome).mockResolvedValue({} as never)
})

describe('Receipt auto-fill trial (rev 107)', () => {
  it('shows nothing when the flag is off', async () => {
    vi.mocked(autofillApi.status).mockResolvedValue({ data: { enabled: false } } as never)
    renderPage()
    await screen.findByText('— Not a claim —')
    expect(screen.queryByRole('button', { name: 'Fill from invoice PDF' })).not.toBeInTheDocument()
  })

  it('fills only after the cashier confirms, with their correction, then attaches the PDF on save', async () => {
    vi.mocked(receiptsApi.create).mockResolvedValue({ data: { id: 91, documentNo: null, lines: [], workflowStatus: 'DRAFT', history: [] } } as never)
    vi.mocked(receiptsApi.attachToDocument).mockResolvedValue({} as never)
    const user = userEvent.setup()
    renderPage()

    const dialog = await upload(user)
    await within(dialog).findByText(/New customer: will be created/)
    expect(formCustomer()).toHaveValue('')       // nothing filled yet

    const mobile = within(dialog).getByLabelText('Mobile')
    await user.clear(mobile)
    await user.type(mobile, '9000000009')
    await waitFor(() => expect(confirmButton()).toBeEnabled(), { timeout: 2000 })
    await user.click(confirmButton())

    expect(formCustomer()).toHaveValue('Sample Traders')
    expect(screen.getByLabelText('Contact number')).toHaveValue('9000000009')
    expect(screen.getByPlaceholderText('4009941587')).toHaveValue('4010000000')
    expect(screen.getByPlaceholderText('Total amount')).toHaveValue(1200)
    expect(autofillApi.outcome).toHaveBeenCalledWith(5, true, ['phone'])

    await user.click(screen.getByRole('button', { name: /Save Draft/i }))

    await waitFor(() => expect(receiptsApi.attachToDocument).toHaveBeenCalledWith(91, pdf, 'Invoice'))
    expect(vi.mocked(receiptsApi.create).mock.calls[0][0]).toMatchObject({
      customerName: 'Sample Traders', dbmId: '4010000000', invoiceNo: '7731', invoiceAmount: 1200, vehicleNo: 'OD00AA0001', lines: [],
    })
  })

  it('makes the cashier choose when the vehicle is on record under another name, and renames only on save', async () => {
    vi.mocked(autofillApi.match).mockResolvedValue({ data: {
      ...nothing,
      vehicle: { vehicleId: 3, vehicleNo: 'OD00AA0001', customerId: 40, customerName: 'Old Name', phone: null, gstNo: null, sameName: false },
      invoiceOn: ['OOR-JUL26-R-009'],
    } } as never)
    vi.mocked(customersApi.get).mockResolvedValue({ data: { id: 40, name: 'Old Name', phone: null, vehicles: [], lastContactPhone: null, gstNo: null } } as never)
    const user = userEvent.setup()
    renderPage()

    const dialog = await upload(user)
    expect(await within(dialog).findByText(/already on OOR-JUL26-R-009/)).toBeInTheDocument()
    expect(confirmButton()).toBeDisabled()                                // never picked for them

    await user.click(within(dialog).getByRole('radio', { name: /Update their name to “Sample Traders”/ }))
    await user.click(confirmButton())

    expect(formCustomer()).toHaveValue('Sample Traders')
    expect(customersApi.update).not.toHaveBeenCalled()
  })

  it('never picks a customer on a similar name alone', async () => {
    vi.mocked(autofillApi.match).mockResolvedValue({ data: {
      ...nothing, candidates: [{ customerId: 41, name: 'Sample Traders', phone: null, gstNo: null, matchedOn: 'NAME', sameName: true }],
    } } as never)
    const user = userEvent.setup()
    renderPage()

    const dialog = await upload(user)
    await within(dialog).findByRole('radio', { name: /similar name/ })
    expect(confirmButton()).toBeDisabled()
  })

  it('Skip leaves the form empty but keeps the PDF to attach', async () => {
    const user = userEvent.setup()
    renderPage()
    await upload(user)

    await user.click(screen.getByRole('button', { name: 'Skip, type myself' }))

    expect(formCustomer()).toHaveValue('')
    expect(screen.getByText('invoice.pdf')).toBeInTheDocument()
    expect(autofillApi.outcome).toHaveBeenCalledWith(5, false, [])
  })
})
