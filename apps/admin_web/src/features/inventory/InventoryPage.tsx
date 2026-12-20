import { useMemo } from 'react'
import { useSearchParams } from 'react-router-dom'
import { AlertTriangle, Archive, Clock, ShieldAlert } from 'lucide-react'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { PageHeader } from '../../components/PageHeader'
import { StatTile } from '../../components/StatTile'
import { Tabs } from '../../components/ui'
import { useDepotLots } from './api'
import type { DepotLot } from './types'
import { LotsTab } from './LotsTab'
import { IntakesTab } from './depot/IntakesTab'
import { CountsTab } from './depot/CountsTab'
import { MovementsTab } from './MovementsTab'
import { FollowUpsTab } from './FollowUpsTab'
import { ClinicalLotsTab } from './ClinicalLotsTab'

type Tab = 'lotes' | 'ingresos' | 'conteos' | 'movimientos' | 'seguimientos' | 'lotes-clinicos'
const tabs: { value: Tab; label: string }[] = [
  { value: 'lotes', label: 'Lotes y existencias' },
  { value: 'ingresos', label: 'Ingresos' },
  { value: 'conteos', label: 'Conteos físicos' },
  { value: 'movimientos', label: 'Movimientos' },
  { value: 'seguimientos', label: 'Ajustes y regularizaciones' },
  { value: 'lotes-clinicos', label: 'Lotes declarados' },
]

export function InventoryPage() {
  const { me } = useSignedIn()
  const [params, setParams] = useSearchParams()
  const tab = (tabs.find((t) => t.value === params.get('tab'))?.value ?? 'lotes') as Tab
  const institutionId = me.institution?.id
  const canWrite = hasPermission(me, 'INVENTORY_WRITE')
  if (!institutionId) return null

  return (
    <>
      <PageHeader title="Inventario" description="Depósito institucional: ingresos, bajas, cuarentena, conteos y entregas. No representa saldo clínico de dosis." />
      <InventoryKpis institutionId={institutionId} />
      <Tabs value={tab} onChange={(v) => setParams({ tab: v })} items={tabs} />
      {tab === 'lotes' && <LotsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'ingresos' && <IntakesTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'conteos' && <CountsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'movimientos' && <MovementsTab institutionId={institutionId} />}
      {tab === 'seguimientos' && <FollowUpsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'lotes-clinicos' && <ClinicalLotsTab institutionId={institutionId} canWrite={canWrite} />}
    </>
  )
}

/** Indicadores del depósito; comparten la consulta de lotes con la pestaña de lotes. */
function InventoryKpis({ institutionId }: { institutionId: string }) {
  const lots = useDepotLots(institutionId)
  const s = useMemo(() => {
    if (!lots.data) return undefined
    const withStock = (l: DepotLot) => l.availableVials + l.quarantinedVials + l.inTransitVials + l.inCustodyVials > 0
    const expiring = lots.data.filter((l) => l.expiryLevel && l.expiryLevel !== 'EXPIRED' && withStock(l))
    const expired = lots.data.filter((l) => l.expiryLevel === 'EXPIRED' && l.availableVials + l.quarantinedVials > 0)
    return {
      available: lots.data.reduce((n, l) => n + l.availableVials, 0),
      doses: lots.data.reduce((n, l) => n + l.availableVials * l.dosesPerVial, 0),
      lotsWithStock: lots.data.filter((l) => l.availableVials > 0).length,
      quarantined: lots.data.reduce((n, l) => n + l.quarantinedVials, 0),
      quarantinedLots: lots.data.filter((l) => l.quarantinedVials > 0).length,
      expiringLots: expiring.length,
      nearest: Math.min(...expiring.map((l) => l.daysToExpiry)),
      expiredLots: expired.length,
      expiredVials: expired.reduce((n, l) => n + l.availableVials + l.quarantinedVials, 0),
    }
  }, [lots.data])
  const failed = lots.isError
  return (
    <section className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      <StatTile icon={Archive} label="Frascos disponibles" value={s?.available} unit="frascos" failed={failed}
        hint={s && `${s.doses} dosis · ${s.lotsWithStock} lotes`} />
      <StatTile icon={ShieldAlert} iconClassName="text-warning" label="En cuarentena" value={s?.quarantined} unit="frascos" failed={failed}
        badge={s && s.quarantined > 0 ? { label: 'Decidir destino', tone: 'warning' } : undefined}
        hint={s && `${s.quarantinedLots} lotes retenidos`} />
      <StatTile icon={Clock} iconClassName="text-warning" label="Por vencer" value={s?.expiringLots} unit="lotes" failed={failed}
        badge={s && s.expiringLots > 0 ? { label: `${s.nearest} días`, tone: 'warning' } : undefined}
        hint="Con frascos en depósito, tránsito o vacunadores" />
      <StatTile icon={AlertTriangle} iconClassName="text-danger" label="Vencidos en depósito" value={s?.expiredLots} unit="lotes" failed={failed}
        badge={s && s.expiredLots > 0 ? { label: 'Dar de baja', tone: 'critical' } : undefined}
        hint={s && `${s.expiredVials} frascos vencidos aún registrados`} />
    </section>
  )
}
