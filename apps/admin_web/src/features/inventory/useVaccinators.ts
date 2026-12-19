import { useUsers } from '../users/api'

/** Vacunadores activos de la institución y un mapa id → nombre. */
export function useVaccinators(institutionId: string) {
  const users = useUsers(institutionId, ['VACCINATOR'])
  const active = (users.data ?? []).filter((u) => u.status === 'ACTIVE' && u.roles?.includes('VACCINATOR'))
  const names = new Map((users.data ?? []).map((u) => [u.id ?? '', u.fullName ?? '']))
  return { query: users, active, nameOf: (id?: string | null) => (id ? names.get(id) || 'Vacunador no disponible' : '—') }
}
