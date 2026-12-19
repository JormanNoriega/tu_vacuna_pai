import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from '../../api/client'

export type Patient = Schemas['Patient']
export type Attention = Schemas['Attention']
export type MedicalHistory = Schemas['MedicalHistory']

const key = (id: string) => ['patient', id]

export function usePatient(id: string) {
  return useQuery({
    queryKey: key(id),
    queryFn: () => unwrap<Patient>(api.GET('/patients/{id}', { params: { path: { id } } })),
  })
}

export function usePatientAttentions(id: string) {
  return useQuery({
    queryKey: [...key(id), 'attentions'],
    queryFn: () => unwrap<Attention[]>(api.GET('/attentions', { params: { query: { patientId: id } } })),
  })
}

export function useCountries() {
  return useQuery({ queryKey: ['geo', 'countries'], queryFn: () => unwrap<Schemas['GeoUnit'][]>(api.GET('/catalogs/geo/countries')), staleTime: Infinity })
}
export function useDepartments(enabled: boolean) {
  return useQuery({ queryKey: ['geo', 'departments'], queryFn: () => unwrap<Schemas['GeoUnit'][]>(api.GET('/catalogs/geo/departments')), staleTime: Infinity, enabled })
}
export function useMunicipalities(departmentId: string) {
  return useQuery({
    queryKey: ['geo', 'municipalities', departmentId],
    queryFn: () => unwrap<Schemas['GeoMunicipality'][]>(api.GET('/catalogs/geo/municipalities', { params: { query: { departmentId } } })),
    enabled: Boolean(departmentId),
    staleTime: Infinity,
  })
}

/** Cada PUT devuelve el paciente completo actualizado; se escribe en caché. */
export function usePatientMutations(id: string) {
  const qc = useQueryClient()
  const onSuccess = (p: Patient) => qc.setQueryData(key(id), p)
  const path = { params: { path: { id } } }
  return {
    demographics: useMutation({
      mutationFn: (body: Schemas['UpdatePatientDemographicsRequest']) => unwrap<Patient>(api.PUT('/patients/{id}/demographics', { ...path, body })),
      onSuccess,
    }),
    contact: useMutation({
      mutationFn: (body: Schemas['UpdatePatientContactRequest']) => unwrap<Patient>(api.PUT('/patients/{id}/contact', { ...path, body })),
      onSuccess,
    }),
    histories: useMutation({
      mutationFn: (body: Schemas['UpdatePatientMedicalHistoriesRequest']) => unwrap<Patient>(api.PUT('/patients/{id}/medical-histories', { ...path, body })),
      onSuccess,
    }),
  }
}

/** Contactos y direcciones actuales en la forma que acepta UpdatePatientContactRequest. */
export function currentContacts(p: Patient) {
  return (p.contacts ?? []).map((c) => ({ type: c.type, value: c.value, primary: c.primary ?? false }))
}
export function currentAddresses(p: Patient) {
  return (p.addresses ?? []).map((a) => ({
    street: a.street ?? null, municipalityId: a.municipalityId ?? null, departmentId: a.departmentId ?? null,
    countryId: a.countryId ?? null, locality: a.locality ?? null, area: a.area ?? null, primary: a.primary ?? false,
  }))
}
