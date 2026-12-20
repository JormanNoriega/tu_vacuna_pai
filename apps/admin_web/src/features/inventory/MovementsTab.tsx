import { Card, EmptyState, ErrorBanner, Table } from '../../components/ui'
import { formatDateTime } from '../../lib/dates'
import { useMovements } from './api'

const kindLabel: Record<string, string> = { ENTRY: 'Entrada', DISPATCH: 'Entrega a vacunador', RETURN: 'Devolución', DEPOT_CORRECTION: 'Regularización de depósito' }

export function MovementsTab({ institutionId }: { institutionId: string }) {
  const movements = useMovements(institutionId)
  if (movements.isError) return <ErrorBanner message={`No se pudieron consultar los movimientos: ${movements.error.message}`} onRetry={() => void movements.refetch()} />
  const rows = [...(movements.data ?? [])].sort((a, b) => b.occurredAt.localeCompare(a.occurredAt))
  return (
    <Card className="p-0">
      <Table head={['Fecha', 'Tipo', 'Vacuna', 'Lote', 'Frascos', 'Nota']}>
        {rows.map((m) => (
          <tr key={m.id}>
            <td className="whitespace-nowrap px-3 py-2">{formatDateTime(m.occurredAt)}</td>
            <td className="px-3 py-2">{kindLabel[m.kind] ?? m.kind}</td>
            <td className="px-3 py-2">{m.vaccineName}</td>
            <td className="px-3 py-2 font-mono text-[13px]">{m.lotNumber}</td>
            <td className="px-3 py-2 tabular-nums">{m.vialCount}</td>
            <td className="px-3 py-2 text-muted">{m.note ?? '—'}</td>
          </tr>
        ))}
      </Table>
      {movements.isPending && <EmptyState>Cargando…</EmptyState>}
      {movements.data?.length === 0 && <EmptyState>No hay movimientos registrados.</EmptyState>}
    </Card>
  )
}
