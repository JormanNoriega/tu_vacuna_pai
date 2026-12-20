import type { ReactNode } from 'react'

/**
 * Barra superior de la página: ocupa todo el ancho del área de trabajo y queda
 * fija al desplazar, con título, contexto y acciones principales.
 */
export function PageHeader({ title, description, actions }: {
  title: string
  description?: string
  actions?: ReactNode
}) {
  return (
    // min-h-[72px] = alto del bloque de marca del menú, para que ambos bordes inferiores queden alineados.
    <header className="sticky top-0 z-20 -mx-6 -mt-6 mb-6 flex min-h-[72px] flex-wrap items-center justify-between gap-x-4 gap-y-2 border-b border-line bg-surface px-6 py-2.5">
      <div className="min-w-0">
        <h1 className="truncate text-xl leading-[26px] font-bold tracking-[-0.15px] text-ink">{title}</h1>
        {description && <p className="mt-0.5 truncate text-[13px] text-muted">{description}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </header>
  )
}
