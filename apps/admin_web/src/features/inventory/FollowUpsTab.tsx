import { Link } from 'react-router-dom'
import { Card, EmptyState, ErrorBanner, Table } from '../../components/ui'
import { formatDateTime } from '../../lib/dates'
import { usePendingFollowUps } from './api'
import { resolutionKindLabel } from './types'
import { QuarantinedReturns } from './depot/QuarantinedReturns'

export function FollowUpsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  return (
    <div className="space-y-4">
      <QuarantinedReturns institutionId={institutionId} canWrite={canWrite} />
      <PendingFollowUps institutionId={institutionId} />
    </div>
  )
}

function PendingFollowUps({ institutionId }: { institutionId: string }) {
  const items = usePendingFollowUps(institutionId)
  if (items.isError) return <ErrorBanner message={`No se pudieron consultar los pendientes: ${items.error.message}`} onRetry={() => void items.refetch()} />
  return (
    <Card className="p-0">
      <p className="px-4 pt-4 text-sm text-muted">Cantidades registradas para seguimiento logístico; no son saldos ni dictamen sanitario.</p>
      <Table head={['Registrado', 'Tipo', 'Vacuna / lote', 'Original', 'Regularizado', 'Pendiente', '']}>
        {items.data?.map((f) => (
          <tr key={f.id}>
            <td className="whitespace-nowrap px-3 py-2">{formatDateTime(f.recordedAt)}</td>
            <td className="px-3 py-2">{resolutionKindLabel[f.kind] ?? f.kind}</td>
            <td className="px-3 py-2"><p>{f.vaccineName}</p><p className="font-mono text-xs text-muted">{f.lotNumber}</p></td>
            <td className="px-3 py-2 tabular-nums">{f.originalVials}</td>
            <td className="px-3 py-2 tabular-nums">{f.regularizedVials}</td>
            <td className="px-3 py-2 font-semibold tabular-nums">{f.pendingVials}</td>
            <td className="px-3 py-2 text-right">
              <Link className="text-sm font-medium text-primary hover:underline" to={`/entregas/${f.assignmentId}`}>Ver entrega</Link>
            </td>
          </tr>
        ))}
      </Table>
      {items.isPending && <EmptyState>Consultando pendientes…</EmptyState>}
      {items.data?.length === 0 && <EmptyState>No hay pendientes.</EmptyState>}
    </Card>
  )
}
