import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap } from '../../api/client'
import { rawJson } from '../../api/raw'
import type {
  Assignment, Campaign, Conciliation, CustodyEvent, CustodyWorkflow, DepotRegularization,
  DifferenceResolution, Lot, Movement, Participant, PendingClinicalLot, PendingFollowUp,
} from './types'

const base = (institutionId: string) => `/institutions/${encodeURIComponent(institutionId)}/inventory`

export const invKey = (institutionId: string, ...rest: string[]) => ['inventory', institutionId, ...rest]

const P = (institutionId: string) => ({ params: { path: { institutionId } } })
const PA = (institutionId: string, assignmentId: string) => ({ params: { path: { institutionId, assignmentId } } })

function useInv<T>(institutionId: string, key: string[], fn: () => Promise<T>) {
  return useQuery({ queryKey: invKey(institutionId, ...key), queryFn: fn, enabled: Boolean(institutionId) })
}

export const useLots = (i: string) =>
  useInv(i, ['lots'], () => unwrap<Lot[]>(api.GET('/institutions/{institutionId}/inventory/lots', P(i))))
export const useMovements = (i: string) =>
  useInv(i, ['movements'], () => unwrap<Movement[]>(api.GET('/institutions/{institutionId}/inventory/movements', P(i))))
export const usePendingFollowUps = (i: string) =>
  useInv(i, ['pending-follow-ups'], () => unwrap<PendingFollowUp[]>(api.GET('/institutions/{institutionId}/inventory/pending-follow-ups', P(i))))
export const usePendingClinicalLots = (i: string) =>
  useInv(i, ['clinical-lots-pending'], () => unwrap<PendingClinicalLot[]>(api.GET('/institutions/{institutionId}/inventory/clinical-lots/pending', P(i))))
export const useAssignments = (i: string) =>
  useInv(i, ['assignments'], () => unwrap<Assignment[]>(api.GET('/institutions/{institutionId}/inventory/assignments', P(i))))
export const useCampaigns = (i: string) =>
  useInv(i, ['campaigns'], () => unwrap<Campaign[]>(api.GET('/institutions/{institutionId}/inventory/campaigns', P(i))))
export const useCustodyEvents = (i: string) =>
  useInv(i, ['custody-events'], () => unwrap<CustodyEvent[]>(api.GET('/institutions/{institutionId}/inventory/custody-events', P(i))))
export const useParticipants = (i: string, campaignId: string) =>
  useInv(i, ['participants', campaignId], () =>
    unwrap<Participant[]>(api.GET('/institutions/{institutionId}/inventory/campaigns/{campaignId}/participants', { params: { path: { institutionId: i, campaignId } } })))
export const useConciliation = (i: string, a: string) =>
  useInv(i, ['conciliation', a], () => unwrap<Conciliation>(api.GET('/institutions/{institutionId}/inventory/assignments/{assignmentId}/conciliation', PA(i, a))))
export const useDifferenceResolutions = (i: string, a: string) =>
  useInv(i, ['resolutions', a], () =>
    unwrap<DifferenceResolution[]>(api.GET('/institutions/{institutionId}/inventory/assignments/{assignmentId}/difference-resolutions', PA(i, a))))
export const useDepotRegularizations = (i: string, r: string) =>
  useInv(i, ['depot', r], () =>
    unwrap<DepotRegularization[]>(api.GET('/institutions/{institutionId}/inventory/difference-resolutions/{resolutionId}/depot-regularizations', { params: { path: { institutionId: i, resolutionId: r } } })))
export const useCustodyWorkflow = (i: string, a: string) =>
  useInv(i, ['workflow', a], () =>
    unwrap<CustodyWorkflow>(api.GET('/institutions/{institutionId}/inventory/assignments/{assignmentId}/custody-workflow', PA(i, a))))

/**
 * Escritura de inventario. El cuerpo lleva su propio UUID (id/movementId/operationId)
 * generado una vez por formulario: un reintento tras un 5xx reutiliza el mismo
 * identificador y el backend no duplica el registro. Los cuerpos están descritos
 * en openapi.yaml (`Inv*Request`).
 */
export function useInvPost<TBody>(institutionId: string, method: 'POST' | 'PUT' = 'POST') {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ resource, body }: { resource: string; body: TBody }) =>
      rawJson<unknown>(method, `${base(institutionId)}/${resource}`, body),
    onSettled: () => qc.invalidateQueries({ queryKey: ['inventory', institutionId] }),
  })
}
