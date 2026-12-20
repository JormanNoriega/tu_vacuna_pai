import type { ReactNode } from 'react'
import type { LucideIcon } from 'lucide-react'
import { Pill, type Tone } from './ui'

const compact = new Intl.NumberFormat('es-CO', { maximumFractionDigits: 1 })

/**
 * Indicador numérico. `undefined` = cargando o sin consulta y se pinta "—";
 * un fallo se muestra como "No disponible", nunca como cero.
 */
export function StatTile({ label, value, unit, hint, icon: Icon, iconClassName = 'text-primary', badge, failed }: {
  label: string
  value: number | undefined
  /** Unidad tras la cifra ("dosis", "lotes"). */
  unit?: string
  hint?: ReactNode
  icon?: LucideIcon
  iconClassName?: string
  /** Píldora junto a la cifra, p. ej. "< 30 días"; siempre acompaña texto, no reemplaza el valor. */
  badge?: { label: string; tone: Tone }
  failed?: boolean
}) {
  return (
    <div className="rounded-xl border border-line bg-surface px-5 py-4 shadow-(--shadow-card)">
      <div className="flex items-start justify-between gap-3">
        <p className="text-[13px] font-semibold text-ink">{label}</p>
        {Icon && <Icon size={18} aria-hidden className={`shrink-0 ${iconClassName}`} />}
      </div>
      <div className="mt-2 flex flex-wrap items-center justify-between gap-2">
        <p className="font-display text-[28px] leading-9 font-bold tracking-[-0.25px] text-ink tabular-nums">
          {failed ? (
            <span className="font-sans text-base font-medium text-muted">No disponible</span>
          ) : value === undefined ? (
            '—'
          ) : (
            <>
              {compact.format(value)}
              {unit && <span className="ml-1.5 text-[22px] font-bold">{unit}</span>}
            </>
          )}
        </p>
        {badge && !failed && value !== undefined && <Pill tone={badge.tone}>{badge.label}</Pill>}
      </div>
      {hint && <p className="mt-1 text-xs text-muted">{hint}</p>}
    </div>
  )
}
