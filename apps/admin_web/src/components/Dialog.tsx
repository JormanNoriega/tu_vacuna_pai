import { useEffect, useRef, type ReactNode } from 'react'
import { X } from 'lucide-react'

/** Modal nativo `<dialog>`: foco atrapado, Esc para cerrar, sin dependencias. */
export function Dialog({ open, onClose, title, children }: {
  open: boolean
  onClose: () => void
  title: string
  children: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const el = ref.current
    if (!el) return
    if (open && !el.open) el.showModal?.()
    if (!open && el.open) el.close?.()
  }, [open])

  return (
    <dialog
      ref={ref}
      onClose={onClose}
      aria-labelledby="dialog-title"
      className="m-auto w-full max-w-2xl rounded-xl border border-line bg-surface p-0 shadow-(--shadow-float) backdrop:bg-ink/40"
    >
      {open && (
        <div className="max-h-[85vh] overflow-y-auto">
          <div className="sticky top-0 z-10 flex items-center justify-between gap-4 border-b border-line bg-surface px-6 py-4">
            <h2 id="dialog-title" className="text-lg font-bold">{title}</h2>
            <button type="button" onClick={onClose} className="rounded-lg p-1.5 text-muted transition-colors hover:bg-subtle hover:text-ink" aria-label="Cerrar">
              <X size={18} aria-hidden />
            </button>
          </div>
          <div className="p-6">{children}</div>
        </div>
      )}
    </dialog>
  )
}
