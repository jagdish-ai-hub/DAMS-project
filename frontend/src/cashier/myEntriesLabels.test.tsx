import { render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import MyEntriesPage from './MyEntriesPage'
import { myEntriesApi, type MyEntry } from '../api/myEntries'

vi.mock('../api/myEntries', () => ({ myEntriesApi: { list: vi.fn(), inbox: vi.fn() } }))

const receipt = (id: number, workflowStatus: string, settled: boolean): MyEntry => ({
  id, kind: 'RECEIPT', documentNo: `R-${id}`, workflowStatus, settled, jobCardId: null,
  jobCardReference: null, partyName: `Customer ${id}`, total: 10, pendingAmount: settled ? 0 : 5, lineCount: 1,
  overLimit: false, today: true, queried: false, createdAt: '2026-11-01T00:00:00Z', submittedAt: null,
  preApprovalStatus: null, preApprovalCovers: false,
})

describe('My Entries status words (rev 109)', () => {
  it('shows who a submitted receipt waits for, with "Fully paid" as a separate label', async () => {
    vi.mocked(myEntriesApi.list).mockResolvedValue({ data: [
      receipt(1, 'SUBMITTED', true), receipt(2, 'SUBMITTED', false), receipt(3, 'APPROVED', true),
    ] } as never)
    render(<MemoryRouter><MyEntriesPage /></MemoryRouter>)

    // The row is the nearest ancestor that also holds the row's button.
    const row = async (no: string) => {
      let el: HTMLElement = await screen.findByText(no)
      while (!el.querySelector('button')) el = el.parentElement!
      return el
    }
    expect(within(await row('R-1')).getByText('Waiting for accountant')).toBeInTheDocument()
    expect(within(await row('R-1')).getByText('Fully paid')).toBeInTheDocument()
    expect(within(await row('R-2')).getByText('Waiting for accountant')).toBeInTheDocument()
    expect(within(await row('R-2')).queryByText('Fully paid')).not.toBeInTheDocument()
    expect(within(await row('R-3')).getByText('APPROVED')).toBeInTheDocument()
    expect(within(await row('R-3')).getByText('Fully paid')).toBeInTheDocument()
    expect(screen.queryByText('SETTLED')).not.toBeInTheDocument()
  })
})
