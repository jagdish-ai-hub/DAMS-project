import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router-dom'
import { CashRecordCard, RecordCard, dateCorrectable, type AnyDoc } from './reviewShared'
import type { CashDocument } from '../api/cash'

// not about documents — keep the card's Documents section out of this test's way
vi.mock('../cashier/AttachmentsPanel', () => ({ default: () => null }))

function receipt(): AnyDoc {
  return {
    id: 1, documentNo: 'OOJ-NOV26-R-164', workflowStatus: 'APPROVED', settled: true,
    jobCardId: 5, branchCode: 'OOJ', customerName: 'Acme Transport', b2b: false, gstNo: null,
    businessStatusName: 'Received', pendingAmount: 0, totalReceived: 1650, invoiceAmount: null,
    createdAt: '2026-11-17T06:00:00Z',
    lines: [{
      id: 11, lineNo: 1, transactionDate: '2026-12-16', settlementModeName: 'Cash', amount: 1650,
      originalAmount: null, overrideReason: null, bankName: null, transactionRef: null, remark: null,
    }],
    history: [],
  } as unknown as AnyDoc
}

function renderCard(props: { canCorrectDate: boolean; onCorrectDate?: (n: number, d: string, r: string) => Promise<boolean | void> }) {
  return render(
    <MemoryRouter>
      <RecordCard doc={receipt()} canOverride={false} busy={false} onOverride={async () => {}} onError={onError}
        canCorrectDate={props.canCorrectDate} onCorrectDate={props.onCorrectDate} />
    </MemoryRouter>,
  )
}
const onError = vi.fn()

describe('Correct date (rev 103)', () => {
  it('is offered only when the viewer may correct dates', () => {
    renderCard({ canCorrectDate: false, onCorrectDate: async () => {} })
    expect(screen.queryByText('Correct date')).not.toBeInTheDocument()
  })

  it('asks for a date and a reason, then sends both for that line', async () => {
    onError.mockClear()
    const onCorrect = vi.fn().mockResolvedValue(true)
    renderCard({ canCorrectDate: true, onCorrectDate: onCorrect })

    fireEvent.click(screen.getByText('Correct date'))
    // a reason is mandatory
    fireEvent.change(screen.getByLabelText('Corrected date'), { target: { value: '2026-11-16' } })
    fireEvent.click(screen.getByText('Save date'))
    expect(onError).toHaveBeenLastCalledWith('A reason is required to correct the date')
    expect(onCorrect).not.toHaveBeenCalled()

    fireEvent.change(screen.getByLabelText('Reason for the date correction'), { target: { value: 'Cashier typed Dec for Nov' } })
    fireEvent.click(screen.getByText('Save date'))
    await waitFor(() => expect(onCorrect).toHaveBeenCalledWith(1, '2026-11-16', 'Cashier typed Dec for Nov'))
    await waitFor(() => expect(screen.queryByLabelText('Corrected date')).not.toBeInTheDocument())
  })

  it('keeps the editor open when the server refuses (e.g. a closed cash day)', async () => {
    const onCorrect = vi.fn().mockResolvedValue(false)
    renderCard({ canCorrectDate: true, onCorrectDate: onCorrect })
    fireEvent.click(screen.getByText('Correct date'))
    fireEvent.change(screen.getByLabelText('Corrected date'), { target: { value: '2026-11-16' } })
    fireEvent.change(screen.getByLabelText('Reason for the date correction'), { target: { value: 'typo' } })
    fireEvent.click(screen.getByText('Save date'))
    await waitFor(() => expect(onCorrect).toHaveBeenCalled())
    expect(screen.getByLabelText('Corrected date')).toBeInTheDocument()
    expect(screen.getByLabelText('Reason for the date correction')).toHaveValue('typo')
  })

  it('refuses the same date, and a future date, before calling the server', () => {
    onError.mockClear()
    const onCorrect = vi.fn()
    renderCard({ canCorrectDate: true, onCorrectDate: onCorrect })
    fireEvent.click(screen.getByText('Correct date'))
    fireEvent.change(screen.getByLabelText('Reason for the date correction'), { target: { value: 'typo' } })
    fireEvent.click(screen.getByText('Save date'))   // date still the current one
    expect(onError).toHaveBeenLastCalledWith('The corrected date is the same as the current date')
    fireEvent.change(screen.getByLabelText('Corrected date'), { target: { value: '2999-01-01' } })
    fireEvent.click(screen.getByText('Save date'))
    expect(onError).toHaveBeenLastCalledWith('The corrected date cannot be in the future')
    expect(onCorrect).not.toHaveBeenCalled()
  })

  it('works on a cash movement too', async () => {
    const onCorrect = vi.fn().mockResolvedValue(true)
    const doc = {
      id: 7, documentNo: 'OOJ-NOV26-C-005', direction: 'IN', workflowStatus: 'APPROVED', transactionDate: '2026-12-16',
      amount: 5000, branchCode: 'OOJ', bankName: null, transactionRef: null, remark: null, history: [],
    } as unknown as CashDocument
    render(<CashRecordCard doc={doc} canCorrectDate busy={false} onError={() => {}} onCorrectDate={onCorrect} />)
    fireEvent.click(screen.getByText('Correct date'))
    fireEvent.change(screen.getByLabelText('Corrected date'), { target: { value: '2026-11-16' } })
    fireEvent.change(screen.getByLabelText('Reason for the date correction'), { target: { value: 'typo' } })
    fireEvent.click(screen.getByText('Save date'))
    await waitFor(() => expect(onCorrect).toHaveBeenCalledWith('2026-11-16', 'typo'))
  })

  it('is possible only once the cashier has handed the document over', () => {
    for (const s of ['SUBMITTED', 'VERIFIED', 'FM_QUERIED', 'APPROVED', 'CLOSED']) expect(dateCorrectable(s)).toBe(true)
    for (const s of ['DRAFT', 'QUERIED', 'REJECTED']) expect(dateCorrectable(s)).toBe(false)
  })
})
