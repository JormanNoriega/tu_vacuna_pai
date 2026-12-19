import { useSearchParams } from 'react-router-dom'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { PageHeader } from '../../components/PageHeader'
import { Tabs } from '../../components/ui'
import { AssignmentsTab } from './AssignmentsTab'
import { CampaignsTab } from './CampaignsTab'
import { CustodyEventsTab } from './CustodyEventsTab'

type Tab = 'entregas' | 'jornadas' | 'devoluciones'
const tabs: { value: Tab; label: string }[] = [
  { value: 'entregas', label: 'Entregas a vacunadores' },
  { value: 'jornadas', label: 'Jornadas y campañas' },
  { value: 'devoluciones', label: 'Devoluciones y novedades' },
]

export function DeliveriesPage() {
  const { me } = useSignedIn()
  const [params, setParams] = useSearchParams()
  const tab = (tabs.find((t) => t.value === params.get('tab'))?.value ?? 'entregas') as Tab
  const institutionId = me.institution?.id
  const canWrite = hasPermission(me, 'INVENTORY_WRITE')
  if (!institutionId) return null
  return (
    <>
      <PageHeader title="Entregas y custodia" description="Traslado de frascos a vacunadores, jornadas y devoluciones." />
      <Tabs value={tab} onChange={(v) => setParams({ tab: v })} items={tabs} />
      {tab === 'entregas' && <AssignmentsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'jornadas' && <CampaignsTab institutionId={institutionId} canWrite={canWrite} />}
      {tab === 'devoluciones' && <CustodyEventsTab institutionId={institutionId} canWrite={canWrite} />}
    </>
  )
}
