import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { api, unwrap, type Schemas } from '../../api/client'

export type HistoryPage = Schemas['AttentionHistoryPage']
export type HistoryItem = Schemas['AttentionHistoryItem']
export type PatientSummary = Schemas['PatientSummary']
export type Attention = Schemas['Attention']
export type ReferenceCatalog = Schemas['ReferenceCatalog']

export function useAttentionHistory(range: { from: string; to: string }, page: number) {
  return useQuery({
    queryKey: ['attention-history', range.from, range.to, page],
    queryFn: () =>
      unwrap<HistoryPage>(api.GET('/attention-history', { params: { query: { ...range, page } } })),
    placeholderData: keepPreviousData,
  })
}

export function useDocumentTypes() {
  return useQuery({
    queryKey: ['catalogs', 'reference'],
    queryFn: () => unwrap<ReferenceCatalog[]>(api.GET('/catalogs/reference')),
    staleTime: 60 * 60_000,
    select: (catalogs) =>
      [...(catalogs.find((c) => c.code === 'document_type')?.options ?? [])].sort(
        (a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0),
      ),
  })
}

/** Igual que `HistoryController.loadHistory` en Flutter: primer paciente + sus atenciones. */
export async function fetchPatientRecord(documentType: string, documentNumber: string) {
  const patients = await unwrap<PatientSummary[]>(
    api.GET('/patients', { params: { query: { documentType, documentNumber } } }),
  )
  const patient = patients[0]
  if (!patient?.id) return { patient: null, attentions: [] as Attention[] }
  const attentions = await unwrap<Attention[]>(
    api.GET('/attentions', { params: { query: { patientId: patient.id } } }),
  )
  return { patient, attentions }
}

export interface ReportRange {
  from: string
  to: string
  vaccinatorId?: string
}

export function useReportVaccinators(range: { from: string; to: string }) {
  return useQuery({
    queryKey: ['reports', 'vaccinators', range.from, range.to],
    queryFn: () =>
      unwrap<Schemas['VaccinatorOption'][]>(
        api.GET('/reports/registro-diario/vaccinators', { params: { query: range } }),
      ),
  })
}

export function useReportSummary(range: ReportRange) {
  return useQuery({
    queryKey: ['reports', 'summary', range.from, range.to, range.vaccinatorId ?? ''],
    queryFn: () =>
      unwrap<Schemas['RegistroDiarioSummary']>(
        api.GET('/reports/registro-diario/summary', {
          params: { query: { from: range.from, to: range.to, vaccinatorId: range.vaccinatorId || undefined } },
        }),
      ),
  })
}
