import type { InputHTMLAttributes, ReactNode, SelectHTMLAttributes } from 'react'
import { Button } from './Button'

export const inputClass = 'rounded-md border border-line bg-surface px-3 py-2 text-sm'

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="flex flex-col gap-1 text-sm font-medium">
      {label}
      {children}
    </label>
  )
}

export function Input(props: InputHTMLAttributes<HTMLInputElement>) {
  return <input {...props} className={`${inputClass} ${props.className ?? ''}`} />
}

export function Select(props: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select {...props} className={`${inputClass} ${props.className ?? ''}`} />
}

export function Card({ children, className = '' }: { children: ReactNode; className?: string }) {
  return <section className={`rounded-lg border border-line bg-surface p-5 ${className}`}>{children}</section>
}

export function ErrorBanner({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div role="alert" className="flex items-center justify-between gap-4 rounded-lg border border-danger/40 bg-surface p-4 text-sm text-danger">
      <span>{message}</span>
      {onRetry && <Button variant="secondary" onClick={onRetry}>Reintentar</Button>}
    </div>
  )
}

export function EmptyState({ children }: { children: ReactNode }) {
  return <p className="p-6 text-center text-sm text-muted">{children}</p>
}

export function Tabs<T extends string>({ value, onChange, items }: {
  value: T
  onChange: (value: T) => void
  items: { value: T; label: string }[]
}) {
  return (
    <div role="tablist" className="mb-6 flex gap-1 border-b border-line">
      {items.map((item) => (
        <button
          key={item.value}
          role="tab"
          type="button"
          aria-selected={value === item.value}
          onClick={() => onChange(item.value)}
          className={`-mb-px border-b-2 px-4 py-2 text-sm font-medium ${
            value === item.value ? 'border-primary text-primary' : 'border-transparent text-muted hover:text-ink'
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
}

export function StatusBadge({ status }: { status: string | undefined }) {
  const tone =
    status === 'CANCELLED' || status === 'INACTIVE'
      ? 'bg-danger/10 text-danger'
      : status === 'COMPLETED' || status === 'REGISTERED' || status === 'ACTIVE'
        ? 'bg-secondary/10 text-secondary'
        : 'bg-canvas text-muted'
  return (
    <span className={`inline-block rounded px-2 py-0.5 text-xs font-semibold ${tone}`}>
      {status ? statusLabels[status] ?? status : '—'}
    </span>
  )
}

export function Table({ head, children }: { head: string[]; children: ReactNode }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-left text-sm">
        <thead>
          <tr className="border-b border-line text-xs uppercase text-muted">
            {head.map((h) => (
              <th key={h} scope="col" className="px-3 py-2 font-semibold">{h}</th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-line">{children}</tbody>
      </table>
    </div>
  )
}
