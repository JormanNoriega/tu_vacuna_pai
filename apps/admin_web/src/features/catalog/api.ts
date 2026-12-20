import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from '../../api/client'

export type Vaccine = Schemas['Vaccine']
export type VaccineRequest = Schemas['VaccineRequest']
export type InstitutionVaccine = Schemas['InstitutionVaccine']
export type Option = Schemas['Option']

export const PAI_CATEGORY = 'Programa Ampliado de Inmunización (PAI)'
export const SPECIAL_CATEGORY = 'Especial'

/** Tipos de opción que gestiona cada alcance (igual que `_canManageType` en Flutter). */
export const globalOptionTypes = [
  { type: 'dose', label: 'Dosis' },
  { type: 'pneumococcalType', label: 'Tipo neumococo' },
] as const
export const institutionOptionTypes = [
  { type: 'laboratory', label: 'Laboratorios' },
  { type: 'syringe', label: 'Jeringas' },
  { type: 'dropper', label: 'Goteros' },
  { type: 'observation', label: 'Observaciones' },
] as const

export type Scope = { kind: 'global' } | { kind: 'institution'; institutionId: string }

/** Cuerpo de opción: `displayName` = `value`, como `optionPayload` en Flutter. */
export function optionBody(o: { fieldType: string; value: string; isDefault?: boolean; sortOrder?: number; version?: number; isActive?: boolean }) {
  return {
    fieldType: o.fieldType,
    value: o.value,
    displayName: o.value,
    sortOrder: o.sortOrder ?? 0,
    isDefault: o.isDefault ?? false,
    isActive: o.isActive ?? true,
    version: o.version ?? 0,
  }
}

// ---------- Global (SUPER_ADMIN)
export function useGlobalVaccines(enabled: boolean) {
  return useQuery({
    queryKey: ['catalog', 'global'],
    queryFn: () => unwrap<Vaccine[]>(api.GET('/catalogs/vaccines')),
    enabled,
  })
}

export function useSaveVaccine() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ body, existing }: { body: VaccineRequest; existing?: Vaccine }) =>
      existing
        ? unwrap<Vaccine>(api.PUT('/catalogs/vaccines/{id}', {
            params: { path: { id: existing.id! }, query: { version: existing.version ?? 0 } },
            body,
          }))
        : unwrap<Vaccine>(api.POST('/catalogs/vaccines', { body })),
    onSettled: () => qc.invalidateQueries({ queryKey: ['catalog', 'global'] }),
  })
}

export function useDeactivateVaccine() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: Vaccine) =>
      unwrap(api.DELETE('/catalogs/vaccines/{id}', { params: { path: { id: v.id! }, query: { version: v.version ?? 0 } } })),
    onSettled: () => qc.invalidateQueries({ queryKey: ['catalog', 'global'] }),
  })
}

// ---------- Institución
const instKey = (institutionId: string) => ['catalog', 'institution', institutionId]

export function useInstitutionVaccines(institutionId: string | undefined) {
  return useQuery({
    queryKey: instKey(institutionId ?? ''),
    queryFn: () =>
      unwrap<InstitutionVaccine[]>(api.GET('/institutions/{institutionId}/vaccines', { params: { path: { institutionId: institutionId! } } })),
    enabled: Boolean(institutionId),
  })
}

export function useAvailableVaccines(institutionId: string | undefined) {
  return useQuery({
    queryKey: [...instKey(institutionId ?? ''), 'available'],
    queryFn: () =>
      unwrap<Vaccine[]>(api.GET('/institutions/{institutionId}/vaccines/available', { params: { path: { institutionId: institutionId! } } })),
    enabled: Boolean(institutionId),
  })
}

export function useToggleVaccine(institutionId: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ vaccineId, enable }: { vaccineId: string; enable: boolean }) => {
      const params = { params: { path: { institutionId, vaccineId } } }
      return unwrap(
        enable
          ? api.POST('/institutions/{institutionId}/vaccines/{vaccineId}/enable', params)
          : api.POST('/institutions/{institutionId}/vaccines/{vaccineId}/disable', params),
      )
    },
    onSettled: () => qc.invalidateQueries({ queryKey: instKey(institutionId) }),
  })
}

// ---------- Opciones (ambos alcances)
const optionsKey = (scope: Scope, vaccineId: string) =>
  ['catalog', 'options', scope.kind === 'global' ? 'global' : scope.institutionId, vaccineId]

export function useOptions(scope: Scope, vaccineId: string) {
  return useQuery({
    queryKey: optionsKey(scope, vaccineId),
    queryFn: () =>
      scope.kind === 'global'
        ? unwrap<Option[]>(api.GET('/catalogs/vaccines/{id}/options', { params: { path: { id: vaccineId } } }))
        : unwrap<Option[]>(api.GET('/institutions/{institutionId}/vaccines/{vaccineId}/options', {
            params: { path: { institutionId: scope.institutionId, vaccineId } },
          })),
  })
}

export function useOptionMutations(scope: Scope, vaccineId: string) {
  const qc = useQueryClient()
  const invalidate = () => qc.invalidateQueries({ queryKey: optionsKey(scope, vaccineId) })

  const save = useMutation({
    mutationFn: ({ body, existing }: { body: ReturnType<typeof optionBody>; existing?: Option }) => {
      if (scope.kind === 'global') {
        return existing
          ? unwrap(api.PUT('/catalogs/vaccines/{vaccineId}/options/{id}', { params: { path: { vaccineId, id: existing.id! } }, body }))
          : unwrap(api.POST('/catalogs/vaccines/{id}/options', { params: { path: { id: vaccineId } }, body }))
      }
      const path = { institutionId: scope.institutionId, vaccineId }
      return existing
        ? unwrap(api.PUT('/institutions/{institutionId}/vaccines/{vaccineId}/options/{optionId}', { params: { path: { ...path, optionId: existing.id! } }, body }))
        : unwrap(api.POST('/institutions/{institutionId}/vaccines/{vaccineId}/options', { params: { path }, body }))
    },
    onSettled: invalidate,
  })

  const importSuggested = useMutation({
    mutationFn: () => {
      if (scope.kind !== 'institution') throw new Error('Solo aplica a la institución.')
      return unwrap(api.POST('/institutions/{institutionId}/vaccines/{vaccineId}/import-suggested-options', {
        params: { path: { institutionId: scope.institutionId, vaccineId } },
      }))
    },
    onSettled: invalidate,
  })

  return { save, importSuggested }
}

// Condición de conservación por biológico (catálogo global; doc 17, decisión 2).
export type StorageCondition = Schemas['VaccineStorageCondition']
export type StorageConditions = Schemas['VaccineStorageConditions']

export function useStorageConditions(enabled = true) {
  return useQuery({
    queryKey: ['catalog', 'storage-conditions'],
    queryFn: () => unwrap<StorageConditions>(api.GET('/catalogs/vaccines/storage-conditions')),
    enabled,
  })
}

export function useSaveStorageCondition() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ vaccineId, body }: { vaccineId: string; body: Schemas['VaccineStorageConditionRequest'] }) =>
      unwrap<StorageCondition>(api.PUT('/catalogs/vaccines/{vaccineId}/storage-condition', { params: { path: { vaccineId } }, body })),
    onSettled: () => qc.invalidateQueries({ queryKey: ['catalog', 'storage-conditions'] }),
  })
}

/** Texto corto de la condición, p. ej. «2 a 8 °C» o «Especial sin definir». */
export function storageText(c: StorageCondition | undefined): string {
  if (!c) return '—'
  if (!c.defined) return 'Especial sin definir'
  return `${c.minCelsius} a ${c.maxCelsius} °C${c.mode === 'SPECIAL' ? ' (especial)' : ''}`
}
