import { useMemo, useState } from 'react'
import { Button } from '../../components/Button'
import { Card, EmptyState, ErrorBanner, Input, StatusBadge, Table, TableFooter, Toolbar } from '../../components/ui'
import { institutionOptionTypes, useAvailableVaccines, useInstitutionVaccines, useToggleVaccine, type InstitutionVaccine } from './api'
import { OptionsDialog } from './OptionsDialog'

export function InstitutionCatalog({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const vaccines = useInstitutionVaccines(institutionId)
  const available = useAvailableVaccines(canWrite ? institutionId : undefined)
  const toggle = useToggleVaccine(institutionId)
  const [text, setText] = useState('')
  const [onlyEnabled, setOnlyEnabled] = useState(false)
  const [options, setOptions] = useState<InstitutionVaccine | null>(null)

  const rows = useMemo(() => {
    const q = text.trim().toLowerCase()
    return (vaccines.data ?? [])
      .filter((v) => !onlyEnabled || v.enabled)
      .filter((v) => !q || `${v.name} ${v.code}`.toLowerCase().includes(q))
      .sort((a, b) => (a.name ?? '').localeCompare(b.name ?? '', 'es'))
  }, [vaccines.data, text, onlyEnabled])

  return (
    <div className="space-y-4">
      {toggle.isError && <ErrorBanner message={`No se pudo cambiar la vacuna: ${toggle.error.message}`} />}
      <Card className="p-0">
        <Toolbar>
          <Input type="search" placeholder="Buscar por nombre o código" value={text} onChange={(e) => setText(e.target.value)} className="w-full max-w-sm" aria-label="Buscar vacuna" />
          <label className="inline-flex h-10 items-center gap-2 rounded-lg border border-line-strong px-3 text-sm font-medium text-ink">
            <input type="checkbox" className="size-4 accent-primary" checked={onlyEnabled} onChange={(e) => setOnlyEnabled(e.target.checked)} /> Solo habilitadas
          </label>
        </Toolbar>
      {vaccines.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudo cargar el catálogo: ${vaccines.error.message}`} onRetry={() => void vaccines.refetch()} /></div>
      ) : (
        <>
          <Table head={['Vacuna', 'Código', 'Categoría', 'Dosis máx.', 'Estado', '']}>
            {rows.map((v) => (
              <tr key={v.vaccineId}>
                <td className="px-3 py-2 font-medium">{v.name}</td>
                <td className="px-3 py-2 font-mono text-[13px]">{v.code}</td>
                <td className="px-3 py-2">{v.category}</td>
                <td className="px-3 py-2 tabular-nums">{v.maxDoses ?? '—'}</td>
                <td className="px-3 py-2"><StatusBadge status={v.enabled ? 'ACTIVE' : 'INACTIVE'} /></td>
                <td className="space-x-2 whitespace-nowrap px-3 py-2 text-right">
                  <Button variant="secondary" onClick={() => setOptions(v)}>Opciones</Button>
                  {canWrite && (
                    <Button
                      variant="secondary"
                      disabled={toggle.isPending}
                      onClick={() => toggle.mutate({ vaccineId: v.vaccineId!, enable: !v.enabled })}
                    >
                      {v.enabled ? 'Deshabilitar' : 'Habilitar'}
                    </Button>
                  )}
                </td>
              </tr>
            ))}
          </Table>
          {vaccines.isPending && <EmptyState>Cargando catálogo…</EmptyState>}
          {!vaccines.isPending && rows.length === 0 && <EmptyState>No hay vacunas que coincidan.</EmptyState>}
        </>
      )}
        <TableFooter>Mostrando {rows.length} de {vaccines.data?.length ?? 0} vacunas</TableFooter>
      </Card>

      {canWrite && (available.data?.length ?? 0) > 0 && (
        <Card>
          <h2 className="mb-3 text-lg font-bold">Vacunas globales disponibles para habilitar</h2>
          <ul className="divide-y divide-line">
            {available.data!.map((v) => (
              <li key={v.id} className="flex items-center justify-between py-2 text-sm">
                <span>{v.name} <span className="text-muted">· {v.code}</span></span>
                <Button variant="secondary" disabled={toggle.isPending} onClick={() => toggle.mutate({ vaccineId: v.id!, enable: true })}>Habilitar</Button>
              </li>
            ))}
          </ul>
        </Card>
      )}

      {options && (
        <OptionsDialog
          vaccine={{ id: options.vaccineId!, name: options.name ?? '' }}
          scope={{ kind: 'institution', institutionId }}
          types={institutionOptionTypes}
          canWrite={canWrite}
          onClose={() => setOptions(null)}
        />
      )}
    </div>
  )
}
