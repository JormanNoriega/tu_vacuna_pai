import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, CardHeader, EmptyState, ErrorBanner, StatusBadge, Table, TableFooter } from '../../components/ui'
import { formatDate } from '../../lib/dates'
import { useCampaignNotices, useCampaigns } from './api'
import { AttentionCampaignPanel } from './campaigns/AttentionCampaignPanel'
import { NoticeTable } from './campaigns/CampaignDetailPage'
import { CampaignForm } from './campaigns/CampaignForms'
import { PlacesCard } from './campaigns/PlacesCard'

export function CampaignsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const { me } = useSignedIn()
  const canSeeAttentions = hasPermission(me, 'ATTENTION_READ')
  const campaigns = useCampaigns(institutionId)
  const notices = useCampaignNotices(institutionId)
  const [creating, setCreating] = useState(false)
  const [attention, setAttention] = useState<string | null>(null)

  return (
    <div className="space-y-4">
      {notices.isError && <ErrorBanner message={`No se pudieron consultar los avisos: ${notices.error.message}`} onRetry={() => void notices.refetch()} />}
      {(notices.data?.length ?? 0) > 0 && (
        <Card className="p-0">
          <CardHeader title={`Atenciones por revisar (${notices.data!.length})`} description="Se guardaron sin jornada porque la que indicó el teléfono no existe en la institución." />
          <NoticeTable notices={notices.data!} onInspect={canSeeAttentions ? setAttention : undefined} />
        </Card>
      )}
      <Card className="p-0">
        <CardHeader
          title="Jornadas"
          description="Jornadas intramurales y extramurales con su equipo, lugares y progreso."
          actions={canWrite && <Button onClick={() => setCreating(true)}>Nueva jornada</Button>}
        />
        {campaigns.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudieron consultar las jornadas: ${campaigns.error.message}`} onRetry={() => void campaigns.refetch()} /></div>
        ) : (
          <>
            <Table head={['Jornada', 'Lugar', 'Inicio', 'Fin', 'Estado']}>
              {[...(campaigns.data ?? [])].sort((a, b) => b.startsOn.localeCompare(a.startsOn)).map((c) => (
                <tr key={c.id}>
                  <td className="px-3 py-2 font-medium"><Link to={`/entregas/jornadas/${c.id}`} className="text-primary hover:underline">{c.name}</Link></td>
                  <td className="px-3 py-2">{c.location}</td>
                  <td className="px-3 py-2">{formatDate(c.startsOn)}</td>
                  <td className="px-3 py-2">{formatDate(c.endsOn)}</td>
                  <td className="px-3 py-2"><StatusBadge status={c.status} label={c.status === 'ACTIVE' ? 'Activa' : undefined} /></td>
                </tr>
              ))}
            </Table>
            {campaigns.isPending && <EmptyState>Cargando…</EmptyState>}
            {campaigns.data?.length === 0 && <EmptyState>No hay jornadas registradas.</EmptyState>}
          </>
        )}
        <TableFooter>{campaigns.data?.length ?? 0} jornadas</TableFooter>
      </Card>
      <PlacesCard institutionId={institutionId} canWrite={canWrite} />
      <Dialog open={creating} onClose={() => setCreating(false)} title="Nueva jornada">
        {creating && <CampaignForm institutionId={institutionId} onClose={() => setCreating(false)} />}
      </Dialog>
      <Dialog open={attention !== null} onClose={() => setAttention(null)} title="Jornada de la atención">
        {attention && <AttentionCampaignPanel institutionId={institutionId} attentionId={attention} canWrite={canWrite} onClose={() => setAttention(null)} />}
      </Dialog>
    </div>
  )
}
