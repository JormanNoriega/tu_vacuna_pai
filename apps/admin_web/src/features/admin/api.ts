import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from '../../api/client'
import type { User } from '../users/api'

export type Institution = Schemas['Institution']
type Status = 'ACTIVE' | 'INACTIVE'

const institutionsKey = ['institutions']

export function useInstitutions() {
  return useQuery({
    queryKey: institutionsKey,
    queryFn: () => unwrap<Institution[]>(api.GET('/institutions')),
  })
}

export function useInstitutionMutations() {
  const qc = useQueryClient()
  const onSettled = () => qc.invalidateQueries({ queryKey: institutionsKey })
  return {
    create: useMutation({
      mutationFn: (body: Schemas['CreateInstitutionRequest']) => unwrap<Institution>(api.POST('/institutions', { body })),
      onSettled,
    }),
    setStatus: useMutation({
      mutationFn: ({ id, status }: { id: string; status: Status }) =>
        unwrap<Institution>(api.PUT('/institutions/{id}/status', { params: { path: { id } }, body: { status } })),
      onSettled,
    }),
    setConfig: useMutation({
      mutationFn: ({ id, offlineWindowHours }: { id: string; offlineWindowHours: number }) =>
        unwrap<Institution>(api.PUT('/institutions/{id}/config', { params: { path: { id } }, body: { offlineWindowHours } })),
      onSettled,
    }),
    cloneCatalog: useMutation({
      mutationFn: ({ id, includeDefaultConfig }: { id: string; includeDefaultConfig: boolean }) =>
        unwrap<Schemas['CloneCatalogResponse']>(
          api.POST('/institutions/{institutionId}/vaccines/clone', { params: { path: { institutionId: id } }, body: { includeDefaultConfig } }),
        ),
    }),
  }
}

/** Igual que `ListInstitutionAdmins` en Flutter: consulta cada institución y agrega. */
export function useInstitutionAdmins(institutions: Institution[] | undefined) {
  return useQuery({
    queryKey: ['users', 'institution-admins', institutions?.map((i) => i.id).join(',')],
    enabled: Boolean(institutions),
    queryFn: async () => {
      const lists = await Promise.all(
        (institutions ?? []).map((i) =>
          unwrap<User[]>(api.GET('/users', { params: { query: { institutionId: i.id!, roles: ['ADMIN_INSTITUTION'] } } })),
        ),
      )
      return lists.flat()
    },
  })
}

export function useAdminMutations() {
  const qc = useQueryClient()
  const onSettled = () => qc.invalidateQueries({ queryKey: ['users'] })
  return {
    create: useMutation({
      mutationFn: (body: Schemas['CreateInstitutionAdminRequest']) => unwrap<User>(api.POST('/users/institution-admins', { body })),
      onSettled,
    }),
    setStatus: useMutation({
      mutationFn: ({ id, status }: { id: string; status: Status }) =>
        unwrap<User>(api.PUT('/users/{id}/status', { params: { path: { id } }, body: { status } })),
      onSettled,
    }),
  }
}
