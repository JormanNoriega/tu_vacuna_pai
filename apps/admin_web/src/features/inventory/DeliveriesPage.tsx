import { useSearchParams } from 'react-router-dom'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { PageHeader } from '../../components/PageHeader'
import { Tabs } from '../../components/ui'
import { AssignmentsTab } from './AssignmentsTab'
import { CampaignsTab } from './CampaignsTab'
import { CustodyEventsTab } from './CustodyEventsTab'
import { ReconciliationTab } from './consumption/ReconciliationTab'
import { CustodiesTab } from './custody/CustodiesTab'
import { DeliveryActsTab } from './custody/DeliveryActsTab'
import { LiquidationsTab } from './liquidation/LiquidationsTab'

type Tab = 'custodias' | 'conciliacion' | 'liquidaciones' | 'actas' | 'entregas' | 'jornadas' | 'devoluciones'
const tabs: { value: Tab; label: string }[] = [
  { value: 'custodias', label: 'Custodia por vacunador' },
  { value: 'conciliacion', label: 'Pendientes de conciliación' },
  { value: 'liquidaciones', label: 'Liquidaciones' },
  { value: 'actas', label: 'Actas de entrega' },
  { value: 'entregas', label: 'Entregas por lote' },
  { value: 'jornadas', label: 'Jornadas y campañas' },
  { value: 'devoluciones', label: 'Devoluciones y novedades' },
]

export function DeliveriesPage() {
  const { me } = useSignedIn()
  const [params, setParams] = useSearchParams()
  const tab = (tabs.find((t) => t.value === params.get('tab'))?.value ?? 'custodias') as Tab
  const institutionId = me.institution?.id
  const canWrite = hasPermission(me, 'INVENTORY_WRITE')
  if (!institutionId) return null
  return (
    <>
      <PageHeader title="Entregas y custodia" description="Frascos bajo responsabilidad de cada vacunador, consumo de dosis, liquidaciones, actas de entrega, jornadas y devoluciones." />
      <Tabs value={tab} onChange={(v) => setParams({ tab: v })} items={tabs} />
      {tab === 'custodias' && <CustodiesTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'conciliacion' && <ReconciliationTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'liquidaciones' && <LiquidationsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'actas' && <DeliveryActsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'entregas' && <AssignmentsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'jornadas' && <CampaignsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'devoluciones' && <CustodyEventsTab institutionId={institutionId} canWrite={canWrite} />}
    </>
  )
}
