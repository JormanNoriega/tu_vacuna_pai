import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { PageHeader } from '../../components/PageHeader'
import { Card, EmptyState, ErrorBanner, Field, Input, StatusBadge, Table } from '../../components/ui'
import { useInstitutionMutations, useInstitutions, type Institution } from './api'

export function InstitutionsPage() {
  const institutions = useInstitutions()
  const m = useInstitutionMutations()
  const [creating, setCreating] = useState(false)
  const [config, setConfig] = useState<Institution | null>(null)
  const [cloning, setCloning] = useState<Institution | null>(null)
  const actionError = m.setStatus.error

  return (
    <>
      <PageHeader
        title="Instituciones"
        description="Instituciones de salud registradas en la plataforma."
        actions={<Button onClick={() => setCreating(true)}>Nueva institución</Button>}
      />
      {actionError && <div className="mb-4"><ErrorBanner message={`No se confirmó el cambio: ${actionError.message}`} /></div>}
      {institutions.isError ? (
        <ErrorBanner message={`No se pudieron cargar las instituciones: ${institutions.error.message}`} onRetry={() => void institutions.refetch()} />
      ) : (
        <Card className="p-0">
          <Table head={['Código', 'Nombre', 'Ventana offline', 'Estado', '']}>
            {[...(institutions.data ?? [])].sort((a, b) => (a.name ?? '').localeCompare(b.name ?? '', 'es')).map((i) => (
              <tr key={i.id}>
                <td className="px-3 py-2 font-mono text-[13px]">{i.code}</td>
                <td className="px-3 py-2 font-medium">{i.name}</td>
                <td className="px-3 py-2 tabular-nums">{i.offlineWindowHours} h</td>
                <td className="px-3 py-2"><StatusBadge status={i.status} /></td>
                <td className="space-x-2 whitespace-nowrap px-3 py-2 text-right">
                  <Button variant="secondary" onClick={() => setConfig(i)}>Ventana offline</Button>
                  <Button variant="secondary" onClick={() => setCloning(i)}>Clonar catálogo</Button>
                  <Button
                    variant="secondary"
                    disabled={m.setStatus.isPending}
                    onClick={() => m.setStatus.mutate({ id: i.id!, status: i.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE' })}
                  >
                    {i.status === 'ACTIVE' ? 'Inactivar' : 'Activar'}
                  </Button>
                </td>
              </tr>
            ))}
          </Table>
          {institutions.isPending && <EmptyState>Cargando…</EmptyState>}
          {institutions.data?.length === 0 && <EmptyState>No hay instituciones registradas.</EmptyState>}
        </Card>
      )}
      <Dialog open={creating} onClose={() => setCreating(false)} title="Nueva institución">
        {creating && <CreateForm onClose={() => setCreating(false)} />}
      </Dialog>
      <Dialog open={config !== null} onClose={() => setConfig(null)} title={`Ventana offline · ${config?.name ?? ''}`}>
        {config && <ConfigForm institution={config} onClose={() => setConfig(null)} />}
      </Dialog>
      <Dialog open={cloning !== null} onClose={() => setCloning(null)} title={`Clonar catálogo · ${cloning?.name ?? ''}`}>
        {cloning && <CloneForm institution={cloning} onClose={() => setCloning(null)} />}
      </Dialog>
    </>
  )
}

function CreateForm({ onClose }: { onClose: () => void }) {
  const { create } = useInstitutionMutations()
  const [code, setCode] = useState('')
  const [name, setName] = useState('')
  const [hours, setHours] = useState('')
  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await create.mutateAsync({ code: code.trim(), name: name.trim(), offlineWindowHours: hours ? Number(hours) : null })
      onClose()
    } catch { /* create.error */ }
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Código *"><Input required maxLength={32} value={code} onChange={(e) => setCode(e.target.value)} /></Field>
      <Field label="Nombre *"><Input required maxLength={200} value={name} onChange={(e) => setName(e.target.value)} /></Field>
      <Field label="Ventana offline (horas, 1–168)"><Input type="number" min={1} max={168} value={hours} onChange={(e) => setHours(e.target.value)} /></Field>
      {create.isError && <ErrorBanner message={create.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={create.isPending}>{create.isPending ? 'Creando…' : 'Crear'}</Button>
      </div>
    </form>
  )
}

function ConfigForm({ institution, onClose }: { institution: Institution; onClose: () => void }) {
  const { setConfig } = useInstitutionMutations()
  const [hours, setHours] = useState(String(institution.offlineWindowHours ?? 72))
  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await setConfig.mutateAsync({ id: institution.id!, offlineWindowHours: Number(hours) })
      onClose()
    } catch { /* setConfig.error */ }
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">Horas que un dispositivo puede trabajar sin validar la sesión en línea.</p>
      <Field label="Horas (1–168)"><Input required type="number" min={1} max={168} value={hours} onChange={(e) => setHours(e.target.value)} /></Field>
      {setConfig.isError && <ErrorBanner message={setConfig.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={setConfig.isPending}>Guardar</Button>
      </div>
    </form>
  )
}

function CloneForm({ institution, onClose }: { institution: Institution; onClose: () => void }) {
  const { cloneCatalog } = useInstitutionMutations()
  const [includeDefaultConfig, setInclude] = useState(true)
  const result = cloneCatalog.data
  return (
    <div className="space-y-4">
      <p className="text-sm text-muted">Habilita en la institución las vacunas activas del catálogo global. Las configuraciones existentes no se modifican.</p>
      <label className="inline-flex items-center gap-2 text-sm">
        <input type="checkbox" checked={includeDefaultConfig} onChange={(e) => setInclude(e.target.checked)} /> Incluir opciones operativas sugeridas
      </label>
      {cloneCatalog.isError && <ErrorBanner message={cloneCatalog.error.message} />}
      {result && (
        <p className="text-sm text-secondary">
          Se habilitaron {result.vaccinesEnabled} de {result.vaccinesTotal} vacunas y se copiaron {result.optionsCopied} opciones.
        </p>
      )}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>{result ? 'Cerrar' : 'Cancelar'}</Button>
        {!result && (
          <Button disabled={cloneCatalog.isPending} onClick={() => cloneCatalog.mutate({ id: institution.id!, includeDefaultConfig })}>
            {cloneCatalog.isPending ? 'Clonando…' : 'Clonar'}
          </Button>
        )}
      </div>
    </div>
  )
}
