import { useMemo, useState } from 'react'
import { UserPlus } from 'lucide-react'
import { useSignedIn } from '../../auth/SignedInContext'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { Card, EmptyState, ErrorBanner, Input, Select, StatusBadge, Table } from '../../components/ui'
import { professionLabel, roleName, useUsers, type User } from './api'
import { CreateVaccinatorDialog } from './CreateVaccinatorDialog'
import { EditUserDialog } from './EditUserDialog'
import { filterUsers, summarizeUsers } from './filters'

const PAGE_SIZE = 15

export function UsersPage() {
  const { me } = useSignedIn()
  const institutionId = me.institution?.id
  const users = useUsers(institutionId)
  const [text, setText] = useState('')
  const [role, setRole] = useState('')
  const [status, setStatus] = useState('')
  const [page, setPage] = useState(0)
  const [creating, setCreating] = useState(false)
  const [editing, setEditing] = useState<User | null>(null)

  const filtered = useMemo(() => filterUsers(users.data ?? [], { text, role, status }), [users.data, text, role, status])
  const pageCount = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE))
  const current = Math.min(page, pageCount - 1)
  const rows = filtered.slice(current * PAGE_SIZE, (current + 1) * PAGE_SIZE)
  const stats = users.data ? summarizeUsers(users.data) : undefined

  const resetPage = <T,>(set: (v: T) => void) => (v: T) => { set(v); setPage(0) }

  return (
    <>
      <PageHeader
        title="Personal y vacunadores"
        description={me.institution?.name}
        actions={
          <>
            <Button variant="secondary" onClick={() => void users.refetch()} disabled={users.isFetching}>
              {users.isFetching ? 'Actualizando…' : 'Actualizar'}
            </Button>
            <Button onClick={() => setCreating(true)} disabled={!institutionId}>
              <UserPlus size={16} aria-hidden /> Registrar vacunador
            </Button>
          </>
        }
      />

      <section className="mb-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Stat label="Personal registrado" value={stats?.total} />
        <Stat label="Usuarios activos" value={stats?.active} />
        <Stat label="Profesionales de enfermería" value={stats?.nurses} />
        <Stat label="Auxiliares de enfermería" value={stats?.assistants} />
      </section>

      <Card className="mb-4 flex flex-wrap gap-3">
        <Input type="search" placeholder="Buscar por nombre, correo o documento" value={text} onChange={(e) => resetPage(setText)(e.target.value)} className="w-80" aria-label="Buscar" />
        <Select value={role} onChange={(e) => resetPage(setRole)(e.target.value)} aria-label="Rol">
          <option value="">Todos los roles</option>
          <option value="VACCINATOR">Vacunador</option>
          <option value="READ_ONLY">Solo lectura</option>
          <option value="ADMIN_INSTITUTION">Administrador</option>
        </Select>
        <Select value={status} onChange={(e) => resetPage(setStatus)(e.target.value)} aria-label="Estado">
          <option value="">Todos los estados</option>
          <option value="ACTIVE">Solo activos</option>
          <option value="INACTIVE">Solo inactivos</option>
        </Select>
      </Card>

      {users.isError ? (
        <ErrorBanner message={`No se pudo cargar el personal: ${users.error.message}`} onRetry={() => void users.refetch()} />
      ) : (
        <Card className="p-0">
          <Table head={['Nombre', 'Documento', 'Profesión', 'Roles', 'Estado', '']}>
            {rows.map((u) => (
              <tr key={u.id}>
                <td className="px-3 py-3">
                  <p className="font-medium">{u.fullName}</p>
                  <p className="text-xs text-muted">{u.email}</p>
                </td>
                <td className="px-3 py-3">{u.documentType ? `${u.documentType} ${u.documentNumber ?? ''}` : '—'}</td>
                <td className="px-3 py-3">
                  {professionLabel(u.professionCode)}
                  {u.professionalRegistrationNumber && (
                    <p className="text-xs text-muted">Reg. {u.professionalRegistrationNumber}</p>
                  )}
                </td>
                <td className="px-3 py-3">{(u.roles ?? []).map(roleName).join(', ') || '—'}</td>
                <td className="px-3 py-3"><StatusBadge status={u.status} /></td>
                <td className="px-3 py-3 text-right">
                  <Button variant="secondary" onClick={() => setEditing(u)}>Editar</Button>
                </td>
              </tr>
            ))}
          </Table>
          {users.isPending && <EmptyState>Cargando personal…</EmptyState>}
          {!users.isPending && rows.length === 0 && <EmptyState>No hay usuarios que coincidan.</EmptyState>}
          <footer className="flex items-center justify-between border-t border-line px-4 py-3 text-sm">
            <span className="text-muted">{filtered.length} usuarios · página {current + 1} de {pageCount}</span>
            <div className="flex gap-2">
              <Button variant="secondary" disabled={current === 0} onClick={() => setPage(current - 1)}>Anterior</Button>
              <Button variant="secondary" disabled={current >= pageCount - 1} onClick={() => setPage(current + 1)}>Siguiente</Button>
            </div>
          </footer>
        </Card>
      )}

      {institutionId && (
        <>
          <CreateVaccinatorDialog open={creating} onClose={() => setCreating(false)} institutionId={institutionId} />
          <EditUserDialog user={editing} onClose={() => setEditing(null)} institutionId={institutionId} />
        </>
      )}
    </>
  )
}

function Stat({ label, value }: { label: string; value: number | undefined }) {
  return (
    <div className="rounded-lg border border-line bg-surface p-4">
      <p className="text-sm text-muted">{label}</p>
      <p className="mt-1 text-2xl font-semibold tabular-nums">{value ?? '—'}</p>
    </div>
  )
}
