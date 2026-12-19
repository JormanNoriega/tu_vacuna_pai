import { periodRange, seriesLabel } from './periods'

const now = new Date(Date.UTC(2026, 11, 17, 15)) // jueves 17-dic-2026

describe('periodRange', () => {
  it('Hoy cubre el día UTC', () => {
    expect(periodRange('Hoy', now)).toEqual({ from: '2026-12-17T00:00:00.000Z', to: '2026-12-18T00:00:00.000Z' })
  })
  it('Esta semana empieza el lunes', () => {
    expect(periodRange('Esta semana', now).from).toBe('2026-12-14T00:00:00.000Z')
  })
  it('Último trimestre incluye el mes actual', () => {
    expect(periodRange('Último trimestre', now)).toEqual({ from: '2026-10-01T00:00:00.000Z', to: '2027-01-01T00:00:00.000Z' })
  })
})

describe('seriesLabel', () => {
  it('abrevia según granularidad', () => {
    expect(seriesLabel('2026-03', 'month')).toBe('Mar')
    expect(seriesLabel('2026-03-09', 'week')).toBe('03/09')
    expect(seriesLabel('2026-03-09', 'day')).toBe('09')
  })
})
