import { useSearchParams } from 'react-router-dom'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { PageHeader } from '../../components/PageHeader'
import { Tabs } from '../../components/ui'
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
      <Tabs value={tab} onChange={(v) => setParams({ tab: v })} items={tabs} />
      {tab === 'lotes' && <LotsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'movimientos' && <MovementsTab institutionId={institutionId} />}
      {tab === 'seguimientos' && <FollowUpsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'lotes-clinicos' && <ClinicalLotsTab institutionId={institutionId} canWrite={canWrite} />}
    </>
  )
}
