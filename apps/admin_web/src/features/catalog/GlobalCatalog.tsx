import { useMemo, useState } from 'react'
import { Button } from '../../components/Button'
import { Card, EmptyState, ErrorBanner, Input, StatusBadge, Table, TableFooter, Toolbar } from '../../components/ui'
import { globalOptionTypes, useDeactivateVaccine, useGlobalVaccines, type Vaccine } from './api'
import { OptionsDialog } from './OptionsDialog'
import { VaccineFormDialog } from './VaccineFormDialog'

export function GlobalCatalog({ canWrite }: { canWrite: boolean }) {
  const vaccines = useGlobalVaccines(true)
  const deactivate = useDeactivateVaccine()
  const [text, setText] = useState('')
  const [editing, setEditing] = useState<Vaccine | 'new' | null>(null)
  const [options, setOptions] = useState<Vaccine | null>(null)

  const rows = useMemo(() => {
    const q = text.trim().toLowerCase()
    return (vaccines.data ?? [])
      .filter((v) => !q || `${v.name} ${v.code}`.toLowerCase().includes(q))
      .sort((a, b) => (a.name ?? '').localeCompare(b.name ?? '', 'es'))
  }, [vaccines.data, text])

  function onDeactivate(v: Vaccine) {
    if (window.confirm(`¿Desactivar "${v.name}"? Dejará de estar disponible para nuevas atenciones.`)) deactivate.mutate(v)
  }

  return (
    <div className="space-y-4">
      {deactivate.isError && <ErrorBanner message={`No se pudo desactivar: ${deactivate.error.message}`} />}
      <Card className="p-0">
        <Toolbar>
          <Input type="search" placeholder="Buscar por nombre o código" value={text} onChange={(e) => setText(e.target.value)} className="w-full max-w-sm" aria-label="Buscar vacuna" />
          <div className="flex-1" />
          {canWrite && <Button onClick={() => setEditing('new')}>Nueva vacuna</Button>}
        </Toolbar>
      {vaccines.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudo cargar el catálogo: ${vaccines.error.message}`} onRetry={() => void vaccines.refetch()} /></div>
      ) : (
        <>
          <Table head={['Vacuna', 'Código', 'Categoría', 'Dosis máx.', 'Edad (meses)', 'Estado', '']}>
            {rows.map((v) => (
              <tr key={v.id}>
                <td className="px-3 py-2 font-medium">{v.name}</td>
                <td className="px-3 py-2 font-mono text-[13px]">{v.code}</td>
                <td className="px-3 py-2">{v.category}</td>
                <td className="px-3 py-2 tabular-nums">{v.maxDoses}</td>
                <td className="px-3 py-2 tabular-nums">{v.minAgeMonths ?? '—'} – {v.maxAgeMonths ?? '—'}</td>
                <td className="px-3 py-2"><StatusBadge status={v.active ? 'ACTIVE' : 'INACTIVE'} /></td>
                <td className="space-x-2 whitespace-nowrap px-3 py-2 text-right">
                  <Button variant="secondary" onClick={() => setOptions(v)}>Dosis</Button>
                  {canWrite && <Button variant="secondary" onClick={() => setEditing(v)}>Editar</Button>}
                  {canWrite && v.active && <Button variant="secondary" onClick={() => onDeactivate(v)} disabled={deactivate.isPending}>Desactivar</Button>}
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
      <VaccineFormDialog target={editing} onClose={() => setEditing(null)} />
      {options && (
        <OptionsDialog
          vaccine={{ id: options.id!, name: options.name ?? '' }}
          scope={{ kind: 'global' }}
          types={globalOptionTypes}
          canWrite={canWrite}
          onClose={() => setOptions(null)}
        />
      )}
    </div>
  )
}
