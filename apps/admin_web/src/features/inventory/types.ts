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
