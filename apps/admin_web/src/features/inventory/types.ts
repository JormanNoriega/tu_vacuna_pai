import type { Schemas } from '../../api/client'

// Tipos generados desde docs/api/openapi.yaml (espejo de los records Java de inventario).
export type Lot = Schemas['InvLot']
export type Movement = Schemas['InvMovement']
export type PendingFollowUp = Schemas['InvPendingFollowUp']
export type AssignmentStatus = 'IN_TRANSIT' | 'PARTIALLY_RECEIVED' | 'RECEIVED' | 'CLOSED_WITH_DIFFERENCE'
export type Assignment = Schemas['InvAssignment']
export type ConciliationResolution = Schemas['InvConciliationResolution']
export type PendingReturn = Schemas['InvPendingReturn']
export type Conciliation = Schemas['InvConciliation']
export type DifferenceResolution = Schemas['InvDifferenceResolution']
export type DepotRegularization = Schemas['InvDepotRegularization']
export type Campaign = Schemas['InvCampaign']
export type Participant = Schemas['InvParticipant']

// Jornadas y territorio (etapa 5, doc 21).
export type Place = Schemas['InvPlace']
export type PlaceKind = Place['kind']
export type CampaignDetail = Schemas['InvCampaignDetail']
export type CampaignMember = Schemas['InvCampaignMember']
export type CampaignNotice = Schemas['InvCampaignNotice']
export type CampaignAttention = Schemas['InvCampaignAttention']
export type AttentionCampaign = Schemas['InvAttentionCampaign']

export type PendingClinicalLot = Schemas['InvPendingClinicalLot']
export type CustodyEvent = Schemas['InvCustodyEvent']
export type CustodyCount = Schemas['InvCustodyCount']
export type ClinicalDose = Schemas['InvClinicalDose']
export type CustodyWorkflow = Schemas['InvCustodyWorkflow']

export const assignmentStatusLabel: Record<string, string> = {
  IN_TRANSIT: 'Pendiente de recepción',
  PARTIALLY_RECEIVED: 'Diferencia pendiente',
  RECEIVED: 'Recibida',
  CLOSED_WITH_DIFFERENCE: 'Diferencia resuelta',
}
export const custodyStateLabel: Record<string, string> = {
  COUNT_REQUIRED: 'Sin conteo por entrega (se liquida por vacunador)',
  REQUIRES_REVIEW: 'Diferencias o anulaciones por revisar',
  REVIEW_REQUIRED: 'Conteo pendiente de revisión',
  REVIEWED_CUSTODY_CONTINUES: 'Revisión registrada · Custodia o devoluciones continúan',
  REVIEWED: 'Revisión registrada · No certifica cierre sanitario',
}
export const custodyEventStatusLabel: Record<string, string> = {
  RETURN_PENDING: 'Devolución por confirmar',
  RETURN_AVAILABLE: 'Devuelto disponible',
  RETURN_QUARANTINED: 'Devuelto en cuarentena',
  INCIDENT_LOST: 'Pérdida reportada',
  INCIDENT_QUARANTINED: 'Cuarentena reportada',
}
export const resolutionKindLabel: Record<string, string> = {
  LOST: 'Pérdida en traslado',
  DISPATCH_CORRECTION: 'Corrección de despacho',
}

// Depósito institucional (etapa 1, doc 17).
export type DepotLot = Schemas['InvDepotLot']
export type DepotMovement = Schemas['InvDepotMovement']
export type Intake = Schemas['InvIntake']
export type IntakeSummary = Schemas['InvIntakeSummary']
export type QuarantinedReturn = Schemas['InvQuarantinedReturn']
export type InventoryCount = Schemas['InvCount']
export type CountLine = Schemas['InvCountLine']
export type CountSummary = Schemas['InvCountSummary']

export const intakeSourceLabel: Record<string, string> = {
  SECRETARIA_SALUD: 'Secretaría de Salud',
  MINISTERIO: 'Ministerio de Salud',
  COMPRA: 'Compra',
  TRASLADO: 'Traslado',
  DONACION: 'Donación',
  OTRO: 'Otro',
}
export const movementKindLabel: Record<string, string> = {
  ENTRY: 'Entrada',
  DISPATCH: 'Entrega a vacunador',
  RETURN: 'Devolución',
  DEPOT_CORRECTION: 'Regularización de depósito',
  WRITE_OFF: 'Baja',
  QUARANTINE_IN: 'Pasa a cuarentena',
  QUARANTINE_RELEASE: 'Liberado de cuarentena',
  QUARANTINE_RETURN: 'Recibido en cuarentena desde un vacunador',
  ADJUSTMENT_IN: 'Ajuste por conteo (+)',
  ADJUSTMENT_OUT: 'Ajuste por conteo (−)',
}
export const writeOffReasonLabel: Record<string, string> = {
  EXPIRED: 'Vencido',
  BROKEN: 'Rotura',
  COLD_CHAIN: 'Ruptura de cadena de frío',
  LOST: 'Pérdida o faltante',
  OTHER: 'Otro',
}
export const quarantineReasonLabel: Record<string, string> = {
  COLD_CHAIN: 'Sospecha de cadena de frío',
  DAMAGE: 'Daño o empaque comprometido',
  QUALITY_ALERT: 'Alerta sanitaria o de calidad',
  OTHER: 'Otro',
}
export const adjustmentReasonLabel: Record<string, string> = {
  RECORDING_ERROR: 'Error de registro',
  UNRECORDED_LOSS: 'Pérdida no registrada',
  UNRECORDED_ENTRY: 'Entrada no registrada',
  OTHER: 'Otro',
}
export const reasonLabel = (kind: string, reason?: string | null): string => {
  if (!reason) return ''
  if (kind === 'WRITE_OFF') return writeOffReasonLabel[reason] ?? reason
  if (kind === 'QUARANTINE_IN') return quarantineReasonLabel[reason] ?? reason
  return adjustmentReasonLabel[reason] ?? reason
}
export const countStatusLabel: Record<string, string> = {
  OPEN: 'Abierto',
  CLOSED: 'Cerrado',
  CANCELLED: 'Cancelado',
}

// Custodia por vacunador y lote (etapa 2, doc 18).
export type Custody = Schemas['InvCustody']
export type CustodyMovement = Schemas['InvCustodyMovement']
export type CustodyAdoption = Schemas['InvCustodyAdoption']
export type PendingHistorical = Schemas['InvPendingHistorical']
export type DeliveryAct = Schemas['InvDeliveryAct']

export const custodyMovementLabel: Record<string, string> = {
  RECEIPT_IN: 'Recepción',
  RETURN_OUT: 'Devolución declarada',
  INCIDENT_OUT: 'Novedad (pérdida o cuarentena)',
  HISTORICAL_OPENING: 'Adopción de entrega anterior',
  ADOPTION_CORRECTION_IN: 'Corrección de adopción (+)',
  ADOPTION_CORRECTION_OUT: 'Corrección de adopción (−)',
  CONSUMPTION_OPEN: 'Consumo: frasco abierto por una dosis',
  CONSUMPTION_REVERSAL_IN: 'Reversión de consumo (dosis anulada)',
  CUSTODY_ADJUSTMENT_IN: 'Ajuste de liquidación (+)',
  CUSTODY_ADJUSTMENT_OUT: 'Ajuste de liquidación (−)',
}

// Consumo de dosis (etapa 3, doc 19).
export type ConsumptionActivation = Schemas['InvConsumptionActivation']
export type DoseReconciliation = Schemas['InvDoseReconciliation']
export type DoseAction = Schemas['InvDoseAction']

/** Motivo de la incidencia logística: nunca impidió registrar la dosis. */
export const consumptionReasonLabel: Record<string, string> = {
  LOT_UNRESOLVED: 'Lote sin identificar (provisional)',
  NOT_IN_CUSTODY: 'Lote que no está en su custodia',
  NO_BALANCE: 'Sin frascos cerrados en custodia',
  CUSTODY_INCOMPLETE: 'Custodia incompleta (historia sin adoptar)',
  EXPIRED_LOT: 'Lote vencido a la fecha de aplicación',
  AFTER_LIQUIDATION: 'Anterior a una liquidación ya cerrada',
}

export const reconciliationStateLabel: Record<string, string> = {
  PENDING: 'Incidencia pendiente',
  CANCELLED_REVIEW: 'Dosis anulada: revisar consumo',
  MULTIDOSE_PENDING: 'Multidosis pendiente',
  RESOLVED: 'Resuelta',
}

export const doseActionLabel: Record<string, string> = {
  CONSUME_NOW: 'Consumida desde la custodia',
  DOCUMENT: 'Documentada sin efecto en existencias',
  REVERSE: 'Consumo revertido: frasco devuelto a la custodia',
  KEEP: 'Consumo mantenido',
}

// Liquidación de la custodia (etapa 4, doc 20).
export type Liquidation = Schemas['InvLiquidation']
export type LiquidationLine = Schemas['InvLiquidationLine']
export type LiquidationSummary = Schemas['InvLiquidationSummary']
export type LiquidationSheet = Schemas['InvLiquidationSheet']
export type LiquidationVaccinator = Schemas['InvLiquidationVaccinator']
export type UnexplainedDifference = Schemas['InvUnexplainedDifference']

export const liquidationStatusLabel: Record<string, string> = {
  COUNTED: 'Por revisar',
  CLOSED: 'Cerrada',
  CANCELLED: 'Anulada',
}
export const liquidationReasonLabel: Record<string, string> = {
  BROKEN: 'Rotura o daño',
  LOST: 'Pérdida o robo',
  COLD_CHAIN: 'Descarte por cadena de frío',
  REGISTRATION_ERROR: 'Error de registro',
  UNEXPLAINED: 'Sin explicar',
}
/** Cantidad con signo tipográfico; el cero no lleva signo. */
export const signed = (n: number) => (n === 0 ? '0' : `${n > 0 ? '+' : '−'}${Math.abs(n)}`)
/** Motivos que solo explican un faltante. */
export const shortageOnlyReasons = new Set(['BROKEN', 'LOST', 'COLD_CHAIN'])

/** Número visible del frasco abierto (para anotar en la etiqueta física). */
export const vialCode = (n: number | null | undefined) => (n == null ? null : `F-${String(n).padStart(6, '0')}`)
