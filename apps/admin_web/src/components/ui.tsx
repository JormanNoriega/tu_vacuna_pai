import type { InputHTMLAttributes, ReactNode, SelectHTMLAttributes } from 'react'
import { AlertTriangle, CheckCircle2, Clock, Inbox, Search, XCircle, type LucideIcon } from 'lucide-react'
import { Button } from './Button'

const fieldBase =
  'h-10 rounded-lg border border-line-strong px-3 text-sm text-ink placeholder:text-faint transition-colors duration-100 hover:border-faint focus:border-primary focus:outline-none focus:ring-2 focus:ring-primary/20 disabled:text-faint'

export const inputClass = `${fieldBase} bg-surface disabled:bg-subtle`

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="flex flex-col gap-1.5 text-xs font-semibold tracking-[0.2px] text-muted">
      {label}
      {children}
    </label>
  )
}

export function Input(props: InputHTMLAttributes<HTMLInputElement>) {
  if (props.type === 'search') {
    // Búsqueda con lupa y fondo tonal, como en las barras de herramientas de tabla.
    const { className = '', ...rest } = props
    return (
      <span className={`relative inline-flex ${className}`}>
        <Search size={16} aria-hidden className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-faint" />
        <input {...rest} className={`${fieldBase} w-full bg-subtle pl-9! focus:bg-surface`} />
      </span>
    )
  }
  return <input {...props} className={`${inputClass} ${props.className ?? ''}`} />
}

export function Select(props: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select {...props} className={`${inputClass} pr-8! ${props.className ?? ''}`} />
}

export function Card({ children, className = '' }: { children: ReactNode; className?: string }) {
  return (
    // En Tailwind v4 dos utilidades de padding en conflicto no respetan el orden del
    // atributo class: solo se aplica el padding por defecto si la vista no trae uno.
    <section className={`overflow-hidden rounded-xl border border-line bg-surface shadow-(--shadow-card) ${/(^|\s)p-\d/.test(className) ? '' : 'p-5'} ${className}`}>
      {children}
    </section>
  )
}

/** Encabezado de una tarjeta cuyo cuerpo es una tabla a sangre (`Card className="p-0"`). */
export function CardHeader({ title, description, actions }: { title: string; description?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-4">
      <div>
        <h2 className="text-lg leading-6 font-bold text-ink">{title}</h2>
        {description && <p className="mt-0.5 text-[13px] text-muted">{description}</p>}
      </div>
      {actions}
    </div>
  )
}

/** Barra de búsqueda/filtros/acciones en la cabecera de una tarjeta con tabla. */
export function Toolbar({ children, className = '' }: { children: ReactNode; className?: string }) {
  return <div className={`flex flex-wrap items-center gap-3 border-b border-line px-5 py-4 ${className}`}>{children}</div>
}

/** Pie de tabla: conteo a la izquierda y paginación/acciones a la derecha. */
export function TableFooter({ children, actions }: { children: ReactNode; actions?: ReactNode }) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line px-5 py-3 text-[13px] text-muted [&_button]:h-8 [&_button]:px-3 [&_button]:text-xs">
      <span>{children}</span>
      {actions && <div className="flex items-center gap-2">{actions}</div>}
    </div>
  )
}

export function ErrorBanner({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div role="alert" className="flex items-center justify-between gap-4 rounded-xl border border-danger/25 bg-danger-container/40 p-4 text-sm text-on-danger-container">
      <span className="flex items-center gap-2">
        <AlertTriangle size={18} aria-hidden className="shrink-0" />
        {message}
      </span>
      {onRetry && <Button variant="secondary" onClick={onRetry}>Reintentar</Button>}
    </div>
  )
}

export function EmptyState({ children }: { children: ReactNode }) {
  return (
    <div className="flex flex-col items-center gap-2 px-6 py-10 text-center text-sm text-muted">
      <span className="flex size-11 items-center justify-center rounded-full bg-canvas text-faint" aria-hidden>
        <Inbox size={22} />
      </span>
      <p>{children}</p>
    </div>
  )
}

export function Tabs<T extends string>({ value, onChange, items }: {
  value: T
  onChange: (value: T) => void
  items: { value: T; label: string }[]
}) {
  return (
    // Sin margen negativo: el indicador es una sombra interior, así la tira no
    // desborda verticalmente ni muestra barra de desplazamiento.
    <div role="tablist" className="scrollbar-none mb-6 flex gap-1 overflow-x-auto overflow-y-hidden border-b border-line">
      {items.map((item) => (
        <button
          key={item.value}
          role="tab"
          type="button"
          aria-selected={value === item.value}
          onClick={() => onChange(item.value)}
          className={`shrink-0 whitespace-nowrap px-3 py-2.5 text-sm font-semibold transition-[color,box-shadow] duration-100 first:pl-0.5 ${
            value === item.value
              ? 'text-primary shadow-[inset_0_-2px_0_var(--color-primary)]'
              : 'text-muted hover:text-ink hover:shadow-[inset_0_-2px_0_var(--color-line-strong)]'
          }`}
        >
          {item.label}
        </button>
      ))}
    </div>
  )
}

const statusLabels: Record<string, string> = {
  DRAFT: 'Borrador',
  IN_PROGRESS: 'En curso',
  COMPLETED: 'Completada',
  CANCELLED: 'Anulada',
  REGISTERED: 'Registrada',
  ACTIVE: 'Activo',
  INACTIVE: 'Inactivo',
  FINISHED: 'Finalizada',
}

export type Tone = 'good' | 'warning' | 'critical' | 'neutral'

const toneOf: Record<string, Tone> = {
  COMPLETED: 'good',
  REGISTERED: 'good',
  ACTIVE: 'good',
  RECEIVED: 'good',
  CLOSED_WITH_DIFFERENCE: 'good',
  CLOSED: 'good',
  COUNTED: 'warning',
  RETURN_AVAILABLE: 'good',
  IN_TRANSIT: 'warning',
  PARTIALLY_RECEIVED: 'warning',
  IN_PROGRESS: 'warning',
  RETURN_PENDING: 'warning',
  RETURN_QUARANTINED: 'warning',
  INCIDENT_QUARANTINED: 'warning',
  CANCELLED: 'critical',
  INACTIVE: 'critical',
  INCIDENT_LOST: 'critical',
}

const toneStyle: Record<Tone, { className: string; icon: LucideIcon }> = {
  good: { className: 'bg-success-container text-success', icon: CheckCircle2 },
  warning: { className: 'bg-warning-container text-warning', icon: Clock },
  critical: { className: 'bg-danger-container text-on-danger-container', icon: XCircle },
  neutral: { className: 'bg-[#e8ecf6] text-muted', icon: Clock },
}

/** Píldora de texto sin icono (p. ej. dentro de un indicador), con los tonos de estado. */
export function Pill({ tone, children }: { tone: Tone; children: ReactNode }) {
  return (
    <span className={`inline-flex items-center whitespace-nowrap rounded-full px-2.5 py-0.5 text-xs font-semibold ${toneStyle[tone].className}`}>
      {children}
    </span>
  )
}

/** El estado nunca depende solo del color: siempre lleva icono y texto. */
export function StatusBadge({ status, label }: { status: string | undefined; label?: string }) {
  const { className, icon: Icon } = toneStyle[(status && toneOf[status]) || 'neutral']
  return (
    <span className={`inline-flex items-center gap-1 whitespace-nowrap rounded-full px-2.5 py-0.5 text-xs font-semibold ${className}`}>
      <Icon size={12} aria-hidden strokeWidth={2.5} />
      {label ?? (status ? statusLabels[status] ?? status : '—')}
    </span>
  )
}

export function Table({ head, children }: { head: string[]; children: ReactNode }) {
  return (
    <div className="overflow-x-auto">
      {/* Las acciones de fila se compactan aquí para no repetir tamaños en cada vista. */}
      {/* El espaciado de celdas se fija aquí (gana a px/py de cada vista) para que todas las tablas respiren igual. */}
      <table className="w-full border-collapse text-left text-sm [&_tbody_button]:h-8 [&_tbody_button]:px-3 [&_tbody_button]:text-xs [&_td]:px-4 [&_td]:py-3 [&_td]:align-middle [&_td:first-child]:pl-5 [&_td:last-child]:pr-5 [&_th:first-child]:pl-5 [&_th:last-child]:pr-5">
        <thead className="bg-canvas/70">
          <tr className="border-b border-line text-xs text-muted">
            {head.map((h, i) => (
              <th key={`${h}-${i}`} scope="col" className="px-4 py-2.5 font-semibold whitespace-nowrap">{h}</th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-line [&_tr]:transition-colors [&_tr]:duration-100 [&_tr:hover]:bg-subtle">{children}</tbody>
      </table>
    </div>
  )
}
