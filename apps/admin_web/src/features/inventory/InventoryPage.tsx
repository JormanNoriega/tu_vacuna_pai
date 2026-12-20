import { useMemo } from 'react'
import { useSearchParams } from 'react-router-dom'
import { AlertTriangle, Archive, Clock, Syringe } from 'lucide-react'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { PageHeader } from '../../components/PageHeader'
import { StatTile } from '../../components/StatTile'
import { Tabs } from '../../components/ui'
import { toInputDate } from '../../lib/dates'
import { useLots } from './api'
import { EXPIRY_WINDOW_DAYS, summarizeLots } from './lotSummary'
import { LotsTab } from './LotsTab'
import { MovementsTab } from './MovementsTab'
import { FollowUpsTab } from './FollowUpsTab'
import { ClinicalLotsTab } from './ClinicalLotsTab'

type Tab = 'lotes' | 'movimientos' | 'seguimientos' | 'lotes-clinicos'
const tabs: { value: Tab; label: string }[] = [
  { value: 'lotes', label: 'Lotes y existencias' },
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
      <PageHeader title="Inventario" description="Logística en línea: lotes, entradas y seguimiento. No representa saldo clínico de dosis." />
      <InventoryKpis institutionId={institutionId} />
      <Tabs value={tab} onChange={(v) => setParams({ tab: v })} items={tabs} />
      {tab === 'lotes' && <LotsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'movimientos' && <MovementsTab institutionId={institutionId} />}
      {tab === 'seguimientos' && <FollowUpsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'lotes-clinicos' && <ClinicalLotsTab institutionId={institutionId} canWrite={canWrite} />}
    </>
  )
}

/** Indicadores del depósito; comparten la consulta de lotes con la pestaña de lotes. */
function InventoryKpis({ institutionId }: { institutionId: string }) {
  const lots = useLots(institutionId)
  const today = toInputDate(new Date())
  const s = useMemo(() => (lots.data ? summarizeLots(lots.data, today) : undefined), [lots.data, today])
  const failed = lots.isError
  return (
    <section className="mb-6 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      <StatTile icon={Archive} label="Frascos en depósito" value={s?.vialsInDepot} unit="frascos" failed={failed}
        hint={s && `${s.lotsWithStock} lotes con existencias`} />
      <StatTile icon={Syringe} label="Dosis en depósito" value={s?.dosesInDepot} unit="dosis" failed={failed}
        hint="Frascos × dosis por frasco" />
      <StatTile icon={Clock} iconClassName="text-warning" label="Próximos a vencer" value={s?.expiringLots} unit="lotes" failed={failed}
        badge={s && s.expiringLots > 0 ? { label: `< ${EXPIRY_WINDOW_DAYS} días`, tone: 'warning' } : undefined}
        hint={s && `${s.expiringVials} frascos para uso prioritario`} />
      <StatTile icon={AlertTriangle} iconClassName="text-danger" label="Vencidos en depósito" value={s?.expiredLots} unit="lotes" failed={failed}
        badge={s && s.expiredLots > 0 ? { label: 'Revisar', tone: 'critical' } : undefined}
        hint={s && `${s.expiredVials} frascos vencidos aún registrados`} />
    </section>
  )
}
