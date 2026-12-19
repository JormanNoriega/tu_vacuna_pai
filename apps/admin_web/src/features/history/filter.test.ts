import { filterItems } from './filter'
import type { HistoryItem } from './api'

const item = (over: Partial<HistoryItem>): HistoryItem => ({
  id: '1', patientId: 'p', patientName: 'Ana Pérez', document: 'CC 123',
  professionalName: 'Luis Gómez', date: '2026-12-01T10:00:00Z', status: 'COMPLETED',
  doses: [{ vaccine: 'Influenza', label: 'Única', lot: 'L1', status: 'REGISTERED' }],
  ...over,
})

describe('filterItems', () => {
  const items = [item({}), item({ id: '2', patientName: 'Juan Ruiz', document: 'TI 9', doses: [{ vaccine: 'VPH' }] })]

  it('sin texto devuelve todo', () => expect(filterItems(items, '  ')).toHaveLength(2))
  it('filtra por paciente, documento, vacunador o biológico', () => {
    expect(filterItems(items, 'juan')).toHaveLength(1)
    expect(filterItems(items, 'cc 123')).toHaveLength(1)
    expect(filterItems(items, 'gómez')).toHaveLength(2)
    expect(filterItems(items, 'vph')[0]?.id).toBe('2')
  })
})
