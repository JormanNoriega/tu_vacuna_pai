import { useMemo, useState } from 'react'
import { HeartPulse, Stethoscope, UserCheck, UserPlus, Users } from 'lucide-react'
import { useSignedIn } from '../../auth/SignedInContext'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { StatTile } from '../../components/StatTile'
import { Card, EmptyState, ErrorBanner, Input, Select, StatusBadge, Table, TableFooter, Toolbar } from '../../components/ui'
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

      <section className="mb-4 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatTile icon={Users} label="Personal registrado" value={stats?.total} failed={users.isError} />
        <StatTile icon={UserCheck} label="Usuarios activos" value={stats?.active} failed={users.isError} />
        <StatTile icon={Stethoscope} label="Profesionales de enfermería" value={stats?.nurses} failed={users.isError} />
        <StatTile icon={HeartPulse} label="Auxiliares de enfermería" value={stats?.assistants} failed={users.isError} />
      </section>

      <Card className="p-0">
        <Toolbar>
        <Input type="search" placeholder="Buscar por nombre, correo o documento" value={text} onChange={(e) => resetPage(setText)(e.target.value)} className="w-full max-w-sm" aria-label="Buscar" />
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
        </Toolbar>

      {users.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudo cargar el personal: ${users.error.message}`} onRetry={() => void users.refetch()} /></div>
      ) : (
        <>
          <Table head={['Nombre', 'Documento', 'Profesión', 'Roles', 'Estado', '']}>
            {rows.map((u) => (
              <tr key={u.id}>
                <td className="px-3 py-3">
                  <p className="font-semibold">{u.fullName}</p>
                  <p className="text-xs text-muted">{u.email}</p>
                </td>
                <td className="px-3 py-3 font-mono text-[13px] whitespace-nowrap">{u.documentType ? `${u.documentType} ${u.documentNumber ?? ''}` : '—'}</td>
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
          <TableFooter
            actions={
              <>
                <Button variant="secondary" disabled={current === 0} onClick={() => setPage(current - 1)}>Anterior</Button>
                <Button variant="secondary" disabled={current >= pageCount - 1} onClick={() => setPage(current + 1)}>Siguiente</Button>
              </>
            }
          >
            Mostrando {rows.length} de {filtered.length} usuarios · página {current + 1} de {pageCount}
          </TableFooter>
        </>
      )}
      </Card>

      {institutionId && (
        <>
          <CreateVaccinatorDialog open={creating} onClose={() => setCreating(false)} institutionId={institutionId} />
          <EditUserDialog user={editing} onClose={() => setEditing(null)} institutionId={institutionId} />
        </>
      )}
    </>
  )
}

