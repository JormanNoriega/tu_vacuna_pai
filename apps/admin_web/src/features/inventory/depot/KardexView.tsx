import { EmptyState, ErrorBanner, Table } from '../../../components/ui'
import { formatDateTime } from '../../../lib/dates'
import { useKardex } from '../api'
import { movementKindLabel, reasonLabel, type DepotLot } from '../types'

/** Libro del lote en orden de registro, con el saldo corrido de disponible y cuarentena. */
export function KardexView({ institutionId, lot }: { institutionId: string; lot: DepotLot }) {
  const kardex = useKardex(institutionId, lot.id)
  if (kardex.isError) return <ErrorBanner message={`No se pudo consultar el kardex: ${kardex.error.message}`} onRetry={() => void kardex.refetch()} />
  const rows = kardex.data ?? []
  const last = rows.at(-1)
  const mismatch = last && (last.availableAfter !== lot.availableVials || last.quarantinedAfter !== lot.quarantinedVials)
  return (
    <div className="space-y-3">
      <p className="text-sm text-muted">
        {lot.vaccineName} · lote <span className="font-mono">{lot.lotNumber}</span> · {lot.manufacturer}
      </p>
      {mismatch && <ErrorBanner message="El saldo corrido no coincide con el saldo actual del lote. Actualiza la vista; si persiste, repórtalo." />}
      <Table head={['Registrado', 'Movimiento', 'Frascos', 'Disponible', 'Cuarentena', 'Detalle']}>
        {rows.map((m) => {
          const out = ['DISPATCH', 'WRITE_OFF', 'ADJUSTMENT_OUT'].includes(m.kind)
          return (
            <tr key={m.id}>
              <td className="whitespace-nowrap">{formatDateTime(m.recordedAt)}</td>
              <td>
                <p>{movementKindLabel[m.kind] ?? m.kind}{m.balance === 'QUARANTINE' && !m.kind.startsWith('QUARANTINE') ? ' · cuarentena' : ''}</p>
                {m.reason && <p className="text-xs text-muted">{reasonLabel(m.kind, m.reason)}</p>}
              </td>
              <td className={`font-mono tabular-nums ${out ? 'text-danger' : 'text-primary'}`}>{out ? '−' : '+'}{m.vials}</td>
              <td className="font-mono tabular-nums">{m.availableAfter}</td>
              <td className="font-mono tabular-nums">{m.quarantinedAfter}</td>
              <td className="text-muted">
                <p>{m.note}</p>
                {m.evidence && <p className="text-xs">Soporte: {m.evidence}</p>}
              </td>
            </tr>
          )
        })}
      </Table>
      {kardex.isPending && <EmptyState>Cargando kardex…</EmptyState>}
      {!kardex.isPending && rows.length === 0 && <EmptyState>El lote no tiene movimientos.</EmptyState>}
    </div>
  )
}
