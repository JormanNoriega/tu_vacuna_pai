import { dayRangeToInstants } from './dates'
import { filenameFromDisposition } from './download'

describe('dayRangeToInstants', () => {
  it('cubre el día final completo (semiabierto)', () => {
    const { from, to } = dayRangeToInstants('2026-12-01', '2026-12-01')
    expect(new Date(to).getTime() - new Date(from).getTime()).toBe(24 * 3600 * 1000)
  })
})

describe('filenameFromDisposition', () => {
  it('lee filename simple y RFC 5987', () => {
    expect(filenameFromDisposition('attachment; filename="r.xlsx"', 'x')).toBe('r.xlsx')
    expect(filenameFromDisposition("attachment; filename*=UTF-8''reporte%20a.csv", 'x')).toBe('reporte a.csv')
    expect(filenameFromDisposition(null, 'x')).toBe('x')
  })
})
