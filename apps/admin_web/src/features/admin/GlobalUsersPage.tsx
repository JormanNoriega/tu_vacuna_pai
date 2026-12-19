import { useRef, useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { PageHeader } from '../../components/PageHeader'
import { Card, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table } from '../../components/ui'
import { useAdminMutations, useInstitutionAdmins, useInstitutions, type Institution } from './api'

export function GlobalUsersPage() {
  const institutions = useInstitutions()
  const admins = useInstitutionAdmins(institutions.data)
  const { setStatus } = useAdminMutations()
  const [creating, setCreating] = useState(false)
  const nameOf = (id?: string) => institutions.data?.find((i) => i.id === id)?.name ?? '—'
  const error = institutions.error ?? admins.error

  return (
    <>
      <PageHeader
        title="Usuarios globales"
        description="Administradores de cada institución."
        actions={<Button onClick={() => setCreating(true)} disabled={!institutions.data?.length}>Nuevo administrador</Button>}
      />
      {setStatus.isError && <div className="mb-4"><ErrorBanner message={`No se confirmó el cambio: ${setStatus.error.message}`} /></div>}
      {error ? (
        <ErrorBanner message={`No se pudieron cargar los administradores: ${error.message}`} onRetry={() => { void institutions.refetch(); void admins.refetch() }} />
      ) : (
        <Card className="p-0">
          <Table head={['Nombre', 'Correo', 'Institución', 'Estado', '']}>
            {[...(admins.data ?? [])].sort((a, b) => (a.fullName ?? '').localeCompare(b.fullName ?? '', 'es')).map((u) => (
              <tr key={u.id}>
                <td className="px-3 py-2 font-medium">{u.fullName}</td>
                <td className="px-3 py-2">{u.email}</td>
                <td className="px-3 py-2">{nameOf(u.institutionId)}</td>
                <td className="px-3 py-2"><StatusBadge status={u.status} /></td>
                <td className="px-3 py-2 text-right">
                  <Button
                    variant="secondary"
                    disabled={setStatus.isPending}
                    onClick={() => setStatus.mutate({ id: u.id!, status: u.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE' })}
                  >
                    {u.status === 'ACTIVE' ? 'Inactivar' : 'Activar'}
                  </Button>
                </td>
              </tr>
            ))}
          </Table>
          {(institutions.isPending || admins.isPending) && <EmptyState>Cargando…</EmptyState>}
          {admins.data?.length === 0 && <EmptyState>No hay administradores registrados.</EmptyState>}
        </Card>
      )}
      <Dialog open={creating} onClose={() => setCreating(false)} title="Nuevo administrador de institución">
        {creating && institutions.data && <CreateAdminForm institutions={institutions.data} onClose={() => setCreating(false)} />}
      </Dialog>
    </>
  )
}

function CreateAdminForm({ institutions, onClose }: { institutions: Institution[]; onClose: () => void }) {
  const { create } = useAdminMutations()
  const [form, setForm] = useState({ email: '', fullName: '', institutionId: institutions[0]?.id ?? '', temporaryPassword: '' })
  // Mismo operationId en reintentos del mismo correo e institución (idempotencia).
  const pending = useRef<{ key: string; operationId: string } | null>(null)
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const email = form.email.trim()
    const key = `${email}|${form.institutionId}`
    if (pending.current?.key !== key) pending.current = { key, operationId: crypto.randomUUID() }
    try {
      await create.mutateAsync({ ...form, email, fullName: form.fullName.trim(), operationId: pending.current.operationId })
      onClose()
    } catch { /* create.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Nombre completo *"><Input required maxLength={200} value={form.fullName} onChange={set('fullName')} /></Field>
      <Field label="Correo *"><Input required type="email" maxLength={255} value={form.email} onChange={set('email')} autoComplete="off" /></Field>
      <Field label="Institución *">
        <Select required value={form.institutionId} onChange={set('institutionId')}>
          {institutions.map((i) => <option key={i.id} value={i.id}>{i.name}</option>)}
        </Select>
      </Field>
      <Field label="Contraseña temporal *"><Input required type="password" minLength={8} maxLength={128} value={form.temporaryPassword} onChange={set('temporaryPassword')} autoComplete="new-password" /></Field>
      {create.isError && <ErrorBanner message={create.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={create.isPending}>{create.isPending ? 'Creando…' : 'Crear'}</Button>
      </div>
    </form>
  )
}
