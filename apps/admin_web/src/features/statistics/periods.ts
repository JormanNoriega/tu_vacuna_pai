export const periods = ['Hoy', 'Esta semana', 'Mes actual', 'Último trimestre', 'Este año'] as const
export type Period = (typeof periods)[number]
export type Granularity = 'day' | 'week' | 'month'

/**
 * Mismos límites UTC que `admin_web_statistics_real_view.dart`, para que los
 * cortes coincidan con los buckets que arma el backend.
 */
export function periodRange(period: Period, now = new Date()): { from: string; to: string } {
  const y = now.getUTCFullYear()
  const m = now.getUTCMonth()
  const d = now.getUTCDate()
  const utc = (yy: number, mm: number, dd: number) => new Date(Date.UTC(yy, mm, dd)).toISOString()
  switch (period) {
    case 'Hoy':
      return { from: utc(y, m, d), to: utc(y, m, d + 1) }
    case 'Esta semana': {
      const weekday = (now.getUTCDay() + 6) % 7 // lunes = 0
      return { from: utc(y, m, d - weekday), to: utc(y, m, d - weekday + 7) }
    }
    case 'Último trimestre':
      return { from: utc(y, m - 2, 1), to: utc(y, m + 1, 1) }
    case 'Este año':
      return { from: utc(y, 0, 1), to: utc(y + 1, 0, 1) }
    case 'Mes actual':
      return { from: utc(y, m, 1), to: utc(y, m + 1, 1) }
  }
}

const monthNames = ['Ene', 'Feb', 'Mar', 'Abr', 'May', 'Jun', 'Jul', 'Ago', 'Sep', 'Oct', 'Nov', 'Dic']

/** Etiqueta corta del eje X, igual que `_seriesLabel` en Flutter. */
export function seriesLabel(label: string, granularity: string): string {
  if (granularity === 'month') {
    const month = Number(label.split('-')[1])
    return monthNames[month - 1] ?? label
  }
  if (granularity === 'week') return label.length >= 10 ? label.slice(5).replace(/-/g, '/') : label
  return label.length >= 10 ? label.slice(8) : label
}

const longMonths = ['enero', 'febrero', 'marzo', 'abril', 'mayo', 'junio', 'julio', 'agosto', 'septiembre', 'octubre', 'noviembre', 'diciembre']

/** Título legible del período en el tooltip: "Semana del 26 oct 2026", "octubre de 2026", "26 oct 2026". */
export function seriesTitle(label: string, granularity: string): string {
  const [y, m, d] = label.split('-').map(Number)
  if (!y || !m) return label
  if (granularity === 'month') return `${longMonths[m - 1]} de ${y}`
  const day = `${d} ${monthNames[m - 1]?.toLowerCase()} ${y}`
  return granularity === 'week' ? `Semana del ${day}` : day
}
