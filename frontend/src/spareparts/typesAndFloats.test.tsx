import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { sparePartsApi, type FloatRow, type SpareAccess, type StockCell, type StockRow } from '../api/spareParts'
import BillForm from './BillForm'
import FloatPage from './FloatPage'
import StockPage from './StockPage'
import UploadPage from './UploadPage'

const state = vi.hoisted(() => ({ access: null as unknown as SpareAccess }))
vi.mock('./SpareAccessContext', () => ({
  useSpareAccess: () => ({
    access: state.access,
    loading: false,
    reload: () => undefined,
    visible: true,
    can: (p: string, b?: number | null) =>
      !state.access.owner && state.access.permissions.includes(p as never) && (b == null || state.access.actBranchIds.includes(b)),
  }),
}))
vi.mock('../api/spareParts', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api/spareParts')>()),
  sparePartsApi: {
    stock: vi.fn(), bill: vi.fn(), addPart: vi.fn(), floats: vi.fn(), issueFloat: vi.fn(), returnFloat: vi.fn(), closeFloat: vi.fn(),
    changeBin: vi.fn(), reclassify: vi.fn(), binHistory: vi.fn(),
  },
}))

const OOR = { id: 12, code: 'OOR', name: 'Rayagada' }
const cell = (partType: StockCell['partType'], quality: StockCell['quality'], quantity: number, bin: string): StockCell =>
  ({ branchId: 12, partType, quality, quantity, bin })

const tyre: StockRow = {
  partId: 7, partCode: '3456791-CHG2', description: 'Tier', unitPrice: 700,
  cells: [cell('NEW', 'NEW', 2, 'BOX-1'), cell('USED', 'GOOD', 1, 'BOX-4'), cell('FLOAT', 'EMERGENCY_ONLY', 3, 'SHOW')],
  totalQuantity: 6, inTransit: 0, totalValue: 4200, earlierCodes: [], floatOut: 1,
}

beforeEach(() => {
  vi.clearAllMocks()
  state.access = {
    enabled: true, canView: true, canSeeDashboard: false, owner: false, role: 'STORE_KEEPER', actBranchIds: [12],
    permissions: ['BILL_PART', 'FLOAT_ISSUE', 'CHANGE_BIN', 'UPLOAD_ADD'], branches: [OOR],
  }
  Element.prototype.scrollIntoView = vi.fn()
  vi.mocked(sparePartsApi.stock).mockResolvedValue({ data: { rows: [tyre], truncated: false } } as never)
  vi.mocked(sparePartsApi.binHistory).mockResolvedValue({ data: [] } as never)
})

const page = (ui: React.ReactElement) => render(<MemoryRouter>{ui}</MemoryRouter>)

describe('Stock lines by type and quality', () => {
  it('lists each line with its bin, shows what is out on float, and offers Issue float and Bin / type', async () => {
    page(<StockPage />)

    const row = (await screen.findByText('3456791-CHG2')).closest('tr')!
    expect(within(row).getByText('Used (Good)')).toBeInTheDocument()
    expect(within(row).getByText('Float (Emergency use only)')).toBeInTheDocument()
    expect(within(row).getByText('BOX-4')).toBeInTheDocument()
    expect(within(row).getByText('1 out on float')).toBeInTheDocument()
    expect(within(row).getByRole('button', { name: 'Issue float' })).toBeInTheDocument()
    expect(within(row).getByRole('button', { name: 'Bin / type' })).toBeInTheDocument()
  })

  it('changes the bin of the chosen line', async () => {
    vi.mocked(sparePartsApi.changeBin).mockResolvedValue({ data: {} } as never)
    const user = userEvent.setup()
    page(<StockPage />)

    await user.click(await screen.findByRole('button', { name: 'Bin / type' }))
    const bin = screen.getByLabelText(/New bin number/)
    await user.clear(bin)
    await user.type(bin, 'RACK-9')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    expect(sparePartsApi.changeBin).toHaveBeenCalledWith({ branchId: 12, partId: 7, partType: 'NEW', quality: 'NEW', bin: 'RACK-9' })
  })
})

describe('Float stock is never billed', () => {
  it('offers only the sellable lines on a job card, and sends the chosen one', async () => {
    vi.mocked(sparePartsApi.bill).mockResolvedValue({ data: { quantityAfter: 0 } } as never)
    const user = userEvent.setup()
    page(<BillForm myBranches={[OOR]} allBranches={[OOR]} initialPart={tyre} onDone={vi.fn()} />)

    const which = screen.getByLabelText('Which stock?')
    expect(within(which).getAllByRole('option').map((o) => o.textContent)).toEqual(['New — 2 · BOX-1', 'Used (Good) — 1 · BOX-4'])
    expect(screen.getByText(/3 float cannot be used on a job card/)).toBeInTheDocument()

    await user.selectOptions(which, 'USED/GOOD')
    await user.type(screen.getByLabelText(/Job card number/), '4010615068')
    await user.click(screen.getByRole('button', { name: 'Use this spare' }))

    expect(sparePartsApi.bill).toHaveBeenCalledWith(expect.objectContaining({ partType: 'USED', quality: 'GOOD', quantity: 1 }))
  })
})

describe('Adding a part', () => {
  it('fills the quality from the type, and asks for it on a used part', async () => {
    vi.mocked(sparePartsApi.addPart).mockResolvedValue({ data: {} } as never)
    const user = userEvent.setup()
    page(<UploadPage />)

    const type = screen.getByLabelText('Type') as HTMLSelectElement
    const quality = screen.getByLabelText('Quality') as HTMLSelectElement
    expect(quality.value).toBe('NEW')
    await user.selectOptions(type, 'FLOAT')
    expect(quality.value).toBe('EMERGENCY_ONLY')
    await user.selectOptions(type, 'USED')
    expect(quality.value).toBe('')

    await user.type(screen.getByLabelText('Part ID'), 'AB1')
    await user.type(screen.getByLabelText('Description'), 'Pump')
    await user.selectOptions(quality, 'SAME_AS_NEW')
    await user.click(screen.getByRole('button', { name: 'Add part' }))

    expect(sparePartsApi.addPart).toHaveBeenCalledWith(expect.objectContaining({ partType: 'USED', quality: 'SAME_AS_NEW' }))
  })
})

describe('Float tab', () => {
  const out: FloatRow = {
    id: 4, floatNo: 'FL-4', branchId: 12, branchCode: 'OOR', partId: 7, partCode: '3456791-CHG2', description: 'Tier',
    quality: 'EMERGENCY_ONLY', quantity: 2, qtyReturned: 0, qtyLost: 0, qtyOut: 2, issuedTo: 'Ramesh', purpose: 'demo vehicle',
    expectedReturn: '2026-01-01', issuedByName: 'Keeper', issuedAt: '2025-12-20T10:00:00Z', lostReason: null, closedByName: null,
    closedAt: null, overdue: true, canReturn: true, canClose: false,
  }

  it('shows who has it and that it is overdue, and takes part of it back', async () => {
    vi.mocked(sparePartsApi.floats).mockResolvedValue({ data: [out] } as never)
    vi.mocked(sparePartsApi.returnFloat).mockResolvedValue({ data: {} } as never)
    const user = userEvent.setup()
    page(<FloatPage />)

    expect(await screen.findByText('Overdue')).toBeInTheDocument()
    expect(screen.getByText('Ramesh')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Not returned…' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Return' }))
    const qty = screen.getByLabelText('Quantity returned')
    await user.clear(qty)
    await user.type(qty, '1')
    await user.click(screen.getByRole('button', { name: 'Save return' }))

    expect(sparePartsApi.returnFloat).toHaveBeenCalledWith(4, { quantity: 1, bin: undefined, note: undefined })
  })
})
