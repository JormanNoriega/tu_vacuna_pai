import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap } from '../../api/client'
import { rawJson } from '../../api/raw'
import type {
  Assignment, Campaign, Conciliation, CustodyEvent, CustodyWorkflow, DepotRegularization,
  DepotLot, DepotMovement, DifferenceResolution, Intake, IntakeSummary, InventoryCount, CountSummary,
  Lot, Movement, Participant, PendingClinicalLot, PendingFollowUp, QuarantinedReturn,
  Custody, CustodyAdoption, CustodyMovement, DeliveryAct, PendingHistorical,
  ConsumptionActivation, DoseReconciliation,
  AttentionCampaign, CampaignAttention, CampaignDetail, CampaignNotice, Place,
  Liquidation, LiquidationSheet, LiquidationSummary, LiquidationVaccinator, UnexplainedDifference,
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

// Depósito institucional (etapa 1).
export const useDepotLots = (i: string) =>
  useInv(i, ['depot', 'lots'], () => unwrap<DepotLot[]>(api.GET('/institutions/{institutionId}/inventory/depot/lots', P(i))))
export const useExpiryAlerts = (i: string) =>
  useInv(i, ['depot', 'expiry-alerts'], () => unwrap<DepotLot[]>(api.GET('/institutions/{institutionId}/inventory/depot/expiry-alerts', P(i))))
export const useKardex = (i: string, lotId: string) =>
  useInv(i, ['depot', 'kardex', lotId], () =>
    unwrap<DepotMovement[]>(api.GET('/institutions/{institutionId}/inventory/depot/lots/{lotId}/kardex', { params: { path: { institutionId: i, lotId } } })))
export const useIntakes = (i: string) =>
  useInv(i, ['depot', 'intakes'], () => unwrap<IntakeSummary[]>(api.GET('/institutions/{institutionId}/inventory/depot/intakes', P(i))))
export const useIntake = (i: string, intakeId: string) =>
  useInv(i, ['depot', 'intake', intakeId], () =>
    unwrap<Intake>(api.GET('/institutions/{institutionId}/inventory/depot/intakes/{intakeId}', { params: { path: { institutionId: i, intakeId } } })))
export const useQuarantinedReturns = (i: string) =>
  useInv(i, ['depot', 'quarantined-returns'], () =>
    unwrap<QuarantinedReturn[]>(api.GET('/institutions/{institutionId}/inventory/depot/quarantined-returns', P(i))))
export const useCounts = (i: string) =>
  useInv(i, ['depot', 'counts'], () => unwrap<CountSummary[]>(api.GET('/institutions/{institutionId}/inventory/depot/counts', P(i))))
export const useCount = (i: string, countId: string) =>
  useInv(i, ['depot', 'count', countId], () =>
    unwrap<InventoryCount>(api.GET('/institutions/{institutionId}/inventory/depot/counts/{countId}', { params: { path: { institutionId: i, countId } } })))

// Custodia por vacunador y lote, adopción histórica y actas (etapa 2).
const PC = (institutionId: string, custodyId: string) => ({ params: { path: { institutionId, custodyId } } })
export const useCustodies = (i: string) =>
  useInv(i, ['custodies'], () => unwrap<Custody[]>(api.GET('/institutions/{institutionId}/inventory/custodies', P(i))))
export const useCustodyMovements = (i: string, custodyId: string) =>
  useInv(i, ['custodies', custodyId, 'movements'], () =>
    unwrap<CustodyMovement[]>(api.GET('/institutions/{institutionId}/inventory/custodies/{custodyId}/movements', PC(i, custodyId))))
export const useCustodyAdoptions = (i: string, custodyId: string) =>
  useInv(i, ['custodies', custodyId, 'adoptions'], () =>
    unwrap<CustodyAdoption[]>(api.GET('/institutions/{institutionId}/inventory/custodies/{custodyId}/adoptions', PC(i, custodyId))))
export const usePendingHistorical = (i: string, vaccinatorId: string) =>
  useInv(i, ['custodies', 'historical-pending', vaccinatorId], () =>
    unwrap<PendingHistorical[]>(api.GET('/institutions/{institutionId}/inventory/custodies/historical-pending',
      { params: { path: { institutionId: i }, query: { vaccinatorId } } })))
export const useDeliveryActs = (i: string) =>
  useInv(i, ['delivery-acts'], () => unwrap<DeliveryAct[]>(api.GET('/institutions/{institutionId}/inventory/delivery-acts', P(i))))
export const useDeliveryAct = (i: string, actId: string) =>
  useInv(i, ['delivery-acts', actId], () =>
    unwrap<DeliveryAct>(api.GET('/institutions/{institutionId}/inventory/delivery-acts/{actId}', { params: { path: { institutionId: i, actId } } })))

// Consumo de dosis (etapa 3).
export const useConsumptionActivation = (i: string) =>
  useInv(i, ['consumption', 'activation'], async () => {
    // 204 = la institución aún no programó la activación (no es un error).
    const call = api.GET('/institutions/{institutionId}/inventory/consumption/activation', P(i))
    if ((await call).response.status === 204) return null
    return unwrap<ConsumptionActivation>(call)
  })
export type ReconciliationFilter = 'pending' | 'multidose' | 'resolved' | 'all'
export const useReconciliation = (i: string, filter: ReconciliationFilter) =>
  useInv(i, ['consumption', 'reconciliation', filter], () =>
    unwrap<DoseReconciliation[]>(api.GET('/institutions/{institutionId}/inventory/consumption/reconciliation',
      { params: { path: { institutionId: i }, query: { filter } } })))

// Liquidación de la custodia (etapa 4).
export const useLiquidations = (i: string, campaignId?: string) =>
  useInv(i, ['liquidations', 'list', campaignId ?? ''], () =>
    unwrap<LiquidationSummary[]>(api.GET('/institutions/{institutionId}/inventory/liquidations',
      { params: { path: { institutionId: i }, query: { campaignId } } })))
export const useLiquidation = (i: string, id: string) =>
  useInv(i, ['liquidations', 'detail', id], () =>
    unwrap<Liquidation>(api.GET('/institutions/{institutionId}/inventory/liquidations/{id}', { params: { path: { institutionId: i, id } } })))
export const useLiquidationVaccinators = (i: string) =>
  useInv(i, ['liquidations', 'vaccinators'], () =>
    unwrap<LiquidationVaccinator[]>(api.GET('/institutions/{institutionId}/inventory/liquidations/vaccinators', P(i))))
export const useUnexplainedDifferences = (i: string) =>
  useInv(i, ['liquidations', 'unexplained'], () =>
    unwrap<UnexplainedDifference[]>(api.GET('/institutions/{institutionId}/inventory/liquidations/unexplained', P(i))))
export const useLiquidationSheet = (i: string, vaccinatorId: string) =>
  useInv(i, ['liquidations', 'sheet', vaccinatorId], () =>
    unwrap<LiquidationSheet>(api.GET('/institutions/{institutionId}/inventory/liquidations/sheet',
      { params: { path: { institutionId: i }, query: { vaccinatorId } } })))

// Jornadas y territorio (etapa 5).
const PJ = (institutionId: string, campaignId: string) => ({ params: { path: { institutionId, campaignId } } })
export const usePlaces = (i: string) =>
  useInv(i, ['places'], () => unwrap<Place[]>(api.GET('/institutions/{institutionId}/inventory/places', P(i))))
export const useCampaignDetail = (i: string, campaignId: string) =>
  useInv(i, ['campaigns', campaignId], () =>
    unwrap<CampaignDetail>(api.GET('/institutions/{institutionId}/inventory/campaigns/{campaignId}', PJ(i, campaignId))))
export const useCampaignAttentions = (i: string, campaignId: string) =>
  useInv(i, ['campaigns', campaignId, 'attentions'], () =>
    unwrap<CampaignAttention[]>(api.GET('/institutions/{institutionId}/inventory/campaigns/{campaignId}/attentions', PJ(i, campaignId))))
export const useCampaignNotices = (i: string) =>
  useInv(i, ['campaign-notices'], () => unwrap<CampaignNotice[]>(api.GET('/institutions/{institutionId}/inventory/campaign-notices', P(i))))
export const useAttentionCampaign = (i: string, attentionId: string) =>
  useInv(i, ['attention-campaigns', attentionId], () =>
    unwrap<AttentionCampaign>(api.GET('/institutions/{institutionId}/inventory/attention-campaigns/{attentionId}', { params: { path: { institutionId: i, attentionId } } })))

/**
 * Escritura de inventario. El cuerpo lleva su propio UUID (id/movementId/operationId)
 * generado una vez por formulario: un reintento tras un 5xx reutiliza el mismo
 * identificador y el backend no duplica el registro. Los cuerpos están descritos
 * en openapi.yaml (`Inv*Request`).
 */
export function useInvPost<TBody>(institutionId: string, method: 'POST' | 'PUT' | 'DELETE' = 'POST') {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: ({ resource, body }: { resource: string; body: TBody }) =>
      rawJson<unknown>(method, `${base(institutionId)}/${resource}`, body),
    onSettled: () => qc.invalidateQueries({ queryKey: ['inventory', institutionId] }),
  })
}
