import { useSearchParams } from 'react-router-dom'
import { PageHeader } from '../../components/PageHeader'
import { Tabs } from '../../components/ui'
import { RegistroTab } from './RegistroTab'
import { ExpedienteTab } from './ExpedienteTab'
import { ReportesTab } from './ReportesTab'

type Tab = 'registro' | 'expediente' | 'reportes'
const tabs: { value: Tab; label: string }[] = [
  { value: 'registro', label: 'Registro de dosis' },
  { value: 'expediente', label: 'Expediente clínico' },
  { value: 'reportes', label: 'Reportes' },
]

export function HistoryPage() {
  const [params, setParams] = useSearchParams()
  const raw = params.get('tab')
  const tab: Tab = raw === 'expediente' || raw === 'reportes' ? raw : 'registro'

  return (
    <>
      <PageHeader title="Historial clínico" description="Atenciones, expedientes y reportes PAI de la institución." />
      <Tabs value={tab} onChange={(next) => setParams({ tab: next })} items={tabs} />
      {tab === 'registro' && <RegistroTab />}
      {tab === 'expediente' && <ExpedienteTab />}
      {tab === 'reportes' && <ReportesTab />}
    </>
  )
}
