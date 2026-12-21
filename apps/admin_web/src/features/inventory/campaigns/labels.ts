import type { CampaignDetail, CampaignMember, CampaignNotice, PlaceKind } from '../types'

export const placeKindLabel: Record<PlaceKind, string> = {
  VEREDA: 'Vereda',
  CORREGIMIENTO: 'Corregimiento',
  BARRIO: 'Barrio',
  PUESTO: 'Puesto',
  OTRO: 'Otro',
}

/** Estado de cuentas de la jornada. No certifica el uso sanitario. */
export const campaignAccountsLabel: Record<CampaignDetail['accounts'], string> = {
  OPEN: 'Sin finalizar',
  PENDING: 'Faltan liquidaciones',
  OUTDATED: 'Revisar: llegaron registros después',
  REVIEWED: 'Cuentas revisadas',
}

export const memberAccountsLabel: Record<CampaignMember['accounts'], string> = {
  NOT_NEEDED: 'Sin entregas ni atenciones',
  PENDING: 'Sin liquidar',
  OUTDATED: 'Liquidada, con registros posteriores',
  REVIEWED: 'Liquidada',
}

export const noticeLabel: Record<CampaignNotice['kind'], string> = {
  LATE: 'Llegó después de finalizar la jornada',
  OUT_OF_DATES: 'Su fecha está fuera de la jornada',
  NOT_IN_TEAM: 'Quien la registró no está en el equipo',
  UNKNOWN_PLACE: 'No se reconoció el lugar',
  UNKNOWN_CAMPAIGN: 'No se reconoció la jornada',
}

/** Estados de cuentas → tono de `StatusBadge`. */
export const accountsTone: Record<string, string> = {
  REVIEWED: 'COMPLETED',
  PENDING: 'IN_PROGRESS',
  OUTDATED: 'IN_PROGRESS',
}

/** Atenciones registradas que quedarían fuera de las fechas nuevas. */
export const attentionsOutside = (days: CampaignDetail['days'], startsOn: string, endsOn: string) =>
  days.filter((d) => d.day < startsOn || d.day > endsOn).reduce((sum, d) => sum + d.attentions, 0)
