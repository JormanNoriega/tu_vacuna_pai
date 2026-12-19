import type { HistoryItem } from './api'

/** Filtro local sobre la página actual (la API no filtra por texto). */
export function filterItems(items: HistoryItem[], text: string): HistoryItem[] {
  const q = text.trim().toLowerCase()
  if (!q) return items
  return items.filter((i) =>
    [i.patientName, i.document, i.professionalName, ...i.doses.map((d) => d.vaccine ?? '')]
      .some((v) => v.toLowerCase().includes(q)),
  )
}
