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
  COUNT_REQUIRED: 'Pendiente de conteo',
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
  QUARANTINE_RETURN: 'Devolución en cuarentena',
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
}
