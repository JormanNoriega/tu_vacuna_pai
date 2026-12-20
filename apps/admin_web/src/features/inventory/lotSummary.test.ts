import { describe, expect, it } from 'vitest'
import { summarizeLots } from './lotSummary'
import type { Lot } from './types'

const lot = (id: string, expiresOn: string, availableVials: number, dosesPerVial = 10): Lot => ({
  id, vaccineId: 'v', vaccineName: 'Vacuna', manufacturer: 'Lab', lotNumber: id, expiresOn, dosesPerVial, availableVials,
})

describe('summarizeLots', () => {
  it('cuenta existencias y clasifica alertas por urgencia', () => {
    const s = summarizeLots(
      [
        lot('ok', '2027-06-01', 5),
        lot('soon', '2026-12-30', 2),
        lot('limit', '2027-01-18', 1, 1),
        lot('expired', '2026-12-01', 3),
        lot('empty', '2027-03-01', 0),
        lot('gone', '2026-01-01', 0),
      ],
      '2026-12-19',
    )
    expect(s.vialsInDepot).toBe(11)
    expect(s.dosesInDepot).toBe(50 + 20 + 1 + 30)
    expect(s.lotsWithStock).toBe(4)
    expect([s.expiringLots, s.expiringVials]).toEqual([2, 3])
    expect([s.expiredLots, s.expiredVials]).toEqual([1, 3])
    expect(s.alerts.map((a) => a.lot.id)).toEqual(['expired', 'soon', 'limit', 'empty'])
  })
})
