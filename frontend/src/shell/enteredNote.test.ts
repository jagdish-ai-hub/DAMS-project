import { describe, expect, it } from 'vitest'
import { enteredNote, istDateOf } from './ui'

describe('enteredNote (rev 104)', () => {
  it('says when a payment was entered if that is a different day from its payment date', () => {
    expect(enteredNote('2026-12-16', '2026-11-17T06:00:24Z')).toBe('entered 17 Nov 2026')
  })

  it('stays quiet when the payment date is the day it was entered', () => {
    expect(enteredNote('2026-11-17', '2026-11-17T06:00:24Z')).toBe('')
  })

  it('uses India time, not UTC, for the entry day', () => {
    // 21:00 UTC on 16 Nov is 02:30 IST on 17 Nov
    expect(istDateOf('2026-11-16T21:00:00Z')).toBe('2026-11-17')
    expect(enteredNote('2026-11-17', '2026-11-16T21:00:00Z')).toBe('')
  })

  it('shows nothing when there is no entry time', () => {
    expect(enteredNote('2026-11-17', null)).toBe('')
  })
})
