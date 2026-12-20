import { daysAgo } from '../../lib/dates'
import type { Lot } from './types'

export const EXPIRY_WINDOW_DAYS = 30

export type LotAlertKind = 'expired' | 'expiring' | 'empty'

export interface LotAlert {
  lot: Lot
  kind: LotAlertKind
}

export interface LotSummary {
  vialsInDepot: number
  dosesInDepot: number
  lotsWithStock: number
  expiringLots: number
  expiringVials: number
  expiredLots: number
  expiredVials: number
  /** Ordenadas por urgencia: vencidos con existencias, por vencer y sin existencias. */
  alerts: LotAlert[]
}

const rank: Record<LotAlertKind, number> = { expired: 0, expiring: 1, empty: 2 }

/**
 * Resumen logístico de los lotes (no es saldo clínico). Solo cuentan como alerta de
 * vencimiento los lotes que aún tienen frascos en depósito; `today` es `YYYY-MM-DD` local.
 */
export function summarizeLots(lots: Lot[], today: string): LotSummary {
  const limit = daysAgo(-EXPIRY_WINDOW_DAYS, new Date(`${today}T12:00:00`))
  const s: LotSummary = {
    vialsInDepot: 0, dosesInDepot: 0, lotsWithStock: 0,
    expiringLots: 0, expiringVials: 0, expiredLots: 0, expiredVials: 0, alerts: [],
  }
  for (const lot of lots) {
    const vials = lot.availableVials
    if (vials <= 0) {
      // Un lote vencido y agotado ya no requiere acción.
      if (lot.expiresOn >= today) s.alerts.push({ lot, kind: 'empty' })
      continue
    }
    s.vialsInDepot += vials
    s.dosesInDepot += vials * lot.dosesPerVial
    s.lotsWithStock += 1
    if (lot.expiresOn < today) {
      s.expiredLots += 1
      s.expiredVials += vials
      s.alerts.push({ lot, kind: 'expired' })
    } else if (lot.expiresOn <= limit) {
      s.expiringLots += 1
      s.expiringVials += vials
      s.alerts.push({ lot, kind: 'expiring' })
    }
  }
  s.alerts.sort((a, b) => rank[a.kind] - rank[b.kind] || a.lot.expiresOn.localeCompare(b.lot.expiresOn))
  return s
}
