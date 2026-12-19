import type { ReactNode } from 'react'

export function FullScreenMessage({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <main className="grid min-h-full place-items-center p-6">
      <div className="w-full max-w-md rounded-lg border border-line bg-surface p-8 text-center" role="status">
        <h1 className="text-lg font-semibold">{title}</h1>
        {children && <div className="mt-3 space-y-4 text-sm text-muted">{children}</div>}
      </div>
    </main>
  )
}
