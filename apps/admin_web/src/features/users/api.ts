import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from '../../api/client'

export type User = Schemas['User']
export type CreateVaccinator = Schemas['CreateVaccinatorRequest']

export const professions = [
  { code: 'MEDICO', label: 'Médico', requiresRegistration: true },
  { code: 'ENFERMERO', label: 'Enfermero(a)', requiresRegistration: true },
  { code: 'AUXILIAR_ENFERMERIA', label: 'Auxiliar de enfermería', requiresRegistration: false },
  { code: 'ODONTOLOGO', label: 'Odontólogo', requiresRegistration: true },
  { code: 'BACTERIOLOGO', label: 'Bacteriólogo', requiresRegistration: true },
  { code: 'PROMOTOR_SALUD', label: 'Promotor de salud', requiresRegistration: false },
  { code: 'OTRO', label: 'Otro', requiresRegistration: false },
] as const

export const professionLabel = (code?: string | null) =>
  professions.find((p) => p.code === code)?.label ?? code ?? '—'

/** Roles que un administrador institucional puede asignar. */
export const assignableRoles = [
  { code: 'VACCINATOR', label: 'Vacunador' },
  { code: 'READ_ONLY', label: 'Solo lectura' },
] as const

export const roleName = (code: string) =>
  ({ VACCINATOR: 'Vacunador', READ_ONLY: 'Solo lectura', ADMIN_INSTITUTION: 'Administrador', SUPER_ADMIN: 'Super admin' })[code] ?? code

const usersKey = (institutionId: string) => ['users', institutionId]

export function useUsers(institutionId: string | undefined, roles?: string[]) {
  return useQuery({
    queryKey: [...usersKey(institutionId ?? ''), roles?.join(',') ?? ''],
    queryFn: () =>
      unwrap<User[]>(api.GET('/users', { params: { query: { institutionId: institutionId!, roles } } })),
    enabled: Boolean(institutionId),
  })
}

export function useCreateVaccinator(institutionId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: CreateVaccinator) => unwrap<User>(api.POST('/users/vaccinators', { body })),
    onSuccess: () => qc.invalidateQueries({ queryKey: usersKey(institutionId) }),
  })
}

/**
 * Online-first como en Flutter: estado y roles se escriben por separado y solo
 * se da por guardado cuando el servidor confirma ambas escrituras.
 */
export function useUpdateUser(institutionId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: async (v: { user: User; status: 'ACTIVE' | 'INACTIVE'; roles: string[] }) => {
      const id = v.user.id!
      if (v.status !== v.user.status) {
        await unwrap(api.PUT('/users/{id}/status', { params: { path: { id } }, body: { status: v.status } }))
      }
      const same = [...(v.user.roles ?? [])].sort().join() === [...v.roles].sort().join()
      if (!same) {
        await unwrap(api.PUT('/users/{id}/roles', { params: { path: { id } }, body: { roles: v.roles } }))
      }
    },
    onSettled: () => qc.invalidateQueries({ queryKey: usersKey(institutionId) }),
  })
}
