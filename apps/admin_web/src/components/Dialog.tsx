import { useEffect, useRef, type ReactNode } from 'react'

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
      className="m-auto w-full max-w-2xl rounded-lg border border-line bg-surface p-0 backdrop:bg-ink/40"
    >
      {open && (
        <div className="max-h-[85vh] overflow-y-auto p-6">
          <h2 id="dialog-title" className="mb-4 text-lg font-semibold">{title}</h2>
          {children}
        </div>
      )}
    </dialog>
  )
}
