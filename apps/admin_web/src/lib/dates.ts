/** Fechas en `YYYY-MM-DD` (input type=date) según la zona local del navegador. */
export function toInputDate(date: Date): string {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

export function daysAgo(days: number, from = new Date()): string {
  const d = new Date(from)
  d.setDate(d.getDate() - days)
  return toInputDate(d)
}

/**
 * Convierte un rango de días locales [desde, hasta] en instantes ISO
 * semiabiertos [desde 00:00, hasta+1 00:00), como hace la app Flutter.
 */
export function dayRangeToInstants(fromDay: string, toDay: string): { from: string; to: string } {
  const [fy, fm, fd] = fromDay.split('-').map(Number) as [number, number, number]
  const [ty, tm, td] = toDay.split('-').map(Number) as [number, number, number]
  return {
    from: new Date(fy, fm - 1, fd).toISOString(),
    to: new Date(ty, tm - 1, td + 1).toISOString(),
  }
}

const dateTimeFmt = new Intl.DateTimeFormat('es-CO', { dateStyle: 'medium', timeStyle: 'short' })
const dateFmt = new Intl.DateTimeFormat('es-CO', { dateStyle: 'medium' })

export const formatDateTime = (iso?: string | null) => (iso ? dateTimeFmt.format(new Date(iso)) : '—')
export const formatDate = (iso?: string | null) =>
  iso ? dateFmt.format(iso.length === 10 ? new Date(`${iso}T00:00:00`) : new Date(iso)) : '—'
