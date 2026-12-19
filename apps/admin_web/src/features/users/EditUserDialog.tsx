import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { ErrorBanner, Field, Select } from '../../components/ui'
import { assignableRoles, useUpdateUser, type User } from './api'

export function EditUserDialog({ user, onClose, institutionId }: {
  user: User | null
  onClose: () => void
  institutionId: string
}) {
  return (
    <Dialog open={user !== null} onClose={onClose} title={`Editar ${user?.fullName ?? ''}`}>
      {user && <EditForm key={user.id} user={user} onClose={onClose} institutionId={institutionId} />}
    </Dialog>
  )
}

function EditForm({ user, onClose, institutionId }: { user: User; onClose: () => void; institutionId: string }) {
  const update = useUpdateUser(institutionId)
  const [status, setStatus] = useState<'ACTIVE' | 'INACTIVE'>(user.status ?? 'ACTIVE')
  const [roles, setRoles] = useState<string[]>(user.roles ?? [])
  // Roles que el admin institucional no gestiona (p. ej. ADMIN_INSTITUTION) se conservan.
  const fixedRoles = roles.filter((r) => !assignableRoles.some((a) => a.code === r))

  const toggle = (code: string) =>
    setRoles((rs) => (rs.includes(code) ? rs.filter((r) => r !== code) : [...rs, code]))

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await update.mutateAsync({ user, status, roles })
      onClose()
    } catch {
      /* se muestra update.error */
    }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Estado">
        <Select value={status} onChange={(e) => setStatus(e.target.value as 'ACTIVE' | 'INACTIVE')}>
          <option value="ACTIVE">Activo</option>
          <option value="INACTIVE">Inactivo</option>
        </Select>
      </Field>
      <fieldset>
        <legend className="mb-2 text-sm font-medium">Roles</legend>
        {assignableRoles.map((r) => (
          <label key={r.code} className="mr-6 inline-flex items-center gap-2 text-sm">
            <input type="checkbox" checked={roles.includes(r.code)} onChange={() => toggle(r.code)} />
            {r.label}
          </label>
        ))}
        {fixedRoles.length > 0 && <p className="mt-2 text-xs text-muted">Se conservan: {fixedRoles.join(', ')}</p>}
      </fieldset>
      {roles.length === 0 && <p className="text-sm text-danger">El usuario debe tener al menos un rol.</p>}
      {update.isError && <ErrorBanner message={`No se confirmó el cambio: ${update.error.message}`} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={update.isPending || roles.length === 0}>
          {update.isPending ? 'Guardando…' : 'Guardar'}
        </Button>
      </div>
    </form>
  )
}
