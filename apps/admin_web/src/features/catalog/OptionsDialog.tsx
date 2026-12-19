import { useState } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { EmptyState, ErrorBanner, Input } from '../../components/ui'
import { optionBody, useOptionMutations, useOptions, type Option, type Scope } from './api'

export function OptionsDialog({ vaccine, scope, types, canWrite, onClose }: {
  vaccine: { id: string; name: string }
  scope: Scope
  types: readonly { type: string; label: string }[]
  canWrite: boolean
  onClose: () => void
}) {
  const options = useOptions(scope, vaccine.id)
  const { save, importSuggested } = useOptionMutations(scope, vaccine.id)
  const error = save.error ?? importSuggested.error

  return (
    <Dialog open onClose={onClose} title={`Opciones · ${vaccine.name}`}>
      <div className="space-y-5">
        {options.isError && <ErrorBanner message={`No se pudieron cargar las opciones: ${options.error.message}`} onRetry={() => void options.refetch()} />}
        {error && <ErrorBanner message={error instanceof Error ? error.message : 'No se pudo guardar.'} />}
        {options.isPending && <EmptyState>Cargando…</EmptyState>}
        {options.data &&
          types.map((t) => (
            <OptionGroup
              key={t.type}
              type={t.type}
              label={t.label}
              items={options.data.filter((o) => o.fieldType === t.type && o.isActive !== false)}
              canWrite={canWrite}
              busy={save.isPending}
              onSave={(value, existing) =>
                save.mutate({
                  body: optionBody({ fieldType: t.type, value, isDefault: existing?.isDefault, sortOrder: existing?.sortOrder, version: existing?.version }),
                  existing,
                })
              }
              onDisable={(o) =>
                window.confirm(`“${o.displayName}” dejará de aparecer en nuevas atenciones. Los registros existentes se conservan.`) &&
                save.mutate({
                  body: optionBody({ fieldType: o.fieldType!, value: o.value!, sortOrder: o.sortOrder, version: o.version, isActive: false }),
                  existing: o,
                })
              }
            />
          ))}
        <div className="flex justify-between gap-2 border-t border-line pt-4">
          {scope.kind === 'institution' && canWrite ? (
            <Button variant="secondary" onClick={() => importSuggested.mutate()} disabled={importSuggested.isPending}>
              {importSuggested.isPending ? 'Importando…' : 'Importar opciones sugeridas'}
            </Button>
          ) : <span />}
          <Button variant="secondary" onClick={onClose}>Cerrar</Button>
        </div>
      </div>
    </Dialog>
  )
}

function OptionGroup({ label, items, canWrite, busy, onSave, onDisable }: {
  type: string
  label: string
  items: Option[]
  canWrite: boolean
  busy: boolean
  onSave: (value: string, existing?: Option) => void
  onDisable: (o: Option) => void
}) {
  const [draft, setDraft] = useState('')
  const [editing, setEditing] = useState<{ id: string; value: string } | null>(null)

  return (
    <section>
      <h3 className="mb-2 text-sm font-semibold">{label} ({items.length})</h3>
      <ul className="divide-y divide-line rounded-md border border-line">
        {items.length === 0 && <li className="px-3 py-2 text-sm text-muted">Sin opciones.</li>}
        {[...items].sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0)).map((o) => (
          <li key={o.id} className="flex items-center gap-2 px-3 py-2 text-sm">
            {editing && editing.id === o.id ? (
              <>
                <Input value={editing.value} onChange={(e) => setEditing({ id: o.id!, value: e.target.value })} className="flex-1" autoFocus aria-label="Nuevo valor" />
                <Button disabled={busy || !editing.value.trim()} onClick={() => { onSave(editing.value.trim(), o); setEditing(null) }}>Guardar</Button>
                <Button variant="secondary" onClick={() => setEditing(null)}>Cancelar</Button>
              </>
            ) : (
              <>
                <span className="flex-1">{o.displayName}{o.isDefault && <span className="ml-2 text-xs text-muted">(predeterminada)</span>}</span>
                {canWrite && <Button variant="secondary" onClick={() => setEditing({ id: o.id!, value: o.value ?? '' })}>Editar</Button>}
                {canWrite && <Button variant="secondary" disabled={busy} onClick={() => onDisable(o)}>Desactivar</Button>}
              </>
            )}
          </li>
        ))}
      </ul>
      {canWrite && (
        <form
          className="mt-2 flex gap-2"
          onSubmit={(e) => { e.preventDefault(); if (draft.trim()) { onSave(draft.trim()); setDraft('') } }}
        >
          <Input value={draft} onChange={(e) => setDraft(e.target.value)} placeholder={`Agregar a ${label.toLowerCase()}`} className="flex-1" aria-label={`Agregar a ${label}`} />
          <Button type="submit" variant="secondary" disabled={busy || !draft.trim()}>Agregar</Button>
        </form>
      )}
    </section>
  )
}
