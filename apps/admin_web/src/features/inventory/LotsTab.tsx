import { useMemo, useState } from 'react'
import { Plus } from 'lucide-react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Input, Select, StatusBadge, Table, TableFooter, Toolbar } from '../../components/ui'
import { formatDate } from '../../lib/dates'
import { useDepotLots } from './api'
import { IntakeForm } from './depot/IntakeForm'
import { KardexView } from './depot/KardexView'
import { QuarantineForm, ReleaseForm, WriteOffForm } from './depot/LotActionForms'
import { lotActionTitle, type LotAction } from './depot/lotActions'
import type { DepotLot } from './types'

type Filter = 'all' | 'stock' | 'alerts' | 'quarantine'

/** Depósito por lote: disponible, cuarentena, tránsito, custodia y vencimiento. */
export function LotsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const lots = useDepotLots(institutionId)
  const [text, setText] = useState('')
  const [filter, setFilter] = useState<Filter>('stock')
  const [intake, setIntake] = useState(false)
  const [action, setAction] = useState<{ lot: DepotLot; kind: LotAction | 'kardex' } | null>(null)

  const rows = useMemo(() => {
    const q = text.trim().toLowerCase()
    return (lots.data ?? [])
      .filter((l) => !q || `${l.vaccineName} ${l.lotNumber} ${l.manufacturer}`.toLowerCase().includes(q))
      .filter((l) => filter === 'all'
        || (filter === 'stock' && l.availableVials + l.quarantinedVials + l.inTransitVials + l.inCustodyVials + l.returnsInTransitVials > 0)
        || (filter === 'alerts' && l.expiryLevel !== null && l.availableVials + l.quarantinedVials + l.inTransitVials + l.inCustodyVials > 0)
        || (filter === 'quarantine' && l.quarantinedVials > 0))
      .sort((a, b) => a.vaccineName.localeCompare(b.vaccineName, 'es') || a.expiresOn.localeCompare(b.expiresOn))
  }, [lots.data, text, filter])

  const close = () => setAction(null)
  return (
    <div className="space-y-4">
      <Card className="p-0">
        <Toolbar>
          <Input type="search" placeholder="Buscar por vacuna, lote o laboratorio" value={text} onChange={(e) => setText(e.target.value)} className="w-full max-w-sm" aria-label="Buscar lote" />
          <Select aria-label="Filtrar lotes" value={filter} onChange={(e) => setFilter(e.target.value as Filter)} className="w-auto">
            <option value="stock">Con frascos</option>
            <option value="alerts">Vencidos o por vencer</option>
            <option value="quarantine">En cuarentena</option>
            <option value="all">Todos</option>
          </Select>
          <div className="flex-1" />
          {canWrite && <Button onClick={() => setIntake(true)}><Plus size={16} aria-hidden /> Registrar ingreso</Button>}
        </Toolbar>
        {lots.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudo consultar el inventario: ${lots.error.message}`} onRetry={() => void lots.refetch()} /></div>
        ) : (
          <>
            <Table head={['Vacuna / laboratorio', 'Lote', 'Vencimiento', 'Disponible', 'Cuarentena', 'En tránsito', 'Con vacunadores', 'Estado', '']}>
              {rows.map((l) => (
                <tr key={l.id}>
                  <td>
                    <p className="font-semibold text-ink">{l.vaccineName}</p>
                    <p className="text-xs text-muted">{l.manufacturer} · {l.dosesPerVial} dosis/frasco</p>
                  </td>
                  <td className="font-mono text-[13px]">{l.lotNumber}</td>
                  <td className="whitespace-nowrap">
                    <p className="font-mono text-[13px] font-medium">{formatDate(l.expiresOn)}</p>
                    <p className="text-xs text-muted">{l.daysToExpiry < 0 ? `hace ${-l.daysToExpiry} días` : `en ${l.daysToExpiry} días`}</p>
                  </td>
                  <td className={`font-mono text-[13px] font-semibold ${l.availableVials > 0 ? 'text-primary' : 'text-muted'}`}>{l.availableVials}</td>
                  <td className={`font-mono text-[13px] ${l.quarantinedVials > 0 ? 'font-semibold text-warning' : 'text-muted'}`}>{l.quarantinedVials}</td>
                  <td className="font-mono text-[13px] text-muted">{l.inTransitVials}</td>
                  <td className="font-mono text-[13px] text-muted" title="Saldo de custodia de los vacunadores; aún no descuenta dosis aplicadas">
                    {l.inCustodyVials}
                    {l.unadoptedAssignments > 0 && <span className="ml-1 font-sans text-xs text-warning" title="Hay entregas anteriores sin adoptar: el saldo es incompleto">+ ?</span>}
                    {l.returnsInTransitVials > 0 && <p className="font-sans text-xs">{l.returnsInTransitVials} en camino al depósito</p>}
                  </td>
                  <td><LotStatus lot={l} /></td>
                  <td>
                    <div className="flex justify-end gap-1">
                      <Button variant="secondary" onClick={() => setAction({ lot: l, kind: 'kardex' })}>Kardex</Button>
                      {canWrite && <LotMenu lot={l} onPick={(kind) => setAction({ lot: l, kind })} />}
                    </div>
                  </td>
                </tr>
              ))}
            </Table>
            {lots.isPending && <EmptyState>Cargando lotes…</EmptyState>}
            {!lots.isPending && rows.length === 0 && <EmptyState>No hay lotes con ese filtro.</EmptyState>}
          </>
        )}
        <TableFooter>Mostrando {rows.length} de {lots.data?.length ?? 0} lotes · «Con vacunadores» es el saldo de custodia (aún no descuenta dosis aplicadas); «+ ?» indica entregas anteriores sin adoptar.</TableFooter>
      </Card>

      <Dialog open={intake} onClose={() => setIntake(false)} title="Registrar ingreso al depósito">
        {intake && <IntakeForm institutionId={institutionId} lots={lots.data ?? []} onClose={() => setIntake(false)} onDone={() => setIntake(false)} />}
      </Dialog>
      <Dialog open={action !== null} onClose={close} title={action ? (action.kind === 'kardex' ? 'Kardex del lote' : lotActionTitle[action.kind]) : ''}>
        {action?.kind === 'kardex' && <KardexView institutionId={institutionId} lot={action.lot} />}
        {action?.kind === 'write-off' && <WriteOffForm institutionId={institutionId} lot={action.lot} onClose={close} />}
        {action?.kind === 'quarantine' && <QuarantineForm institutionId={institutionId} lot={action.lot} onClose={close} />}
        {action?.kind === 'release' && <ReleaseForm institutionId={institutionId} lot={action.lot} onClose={close} />}
      </Dialog>
    </div>
  )
}

/** Acciones de escritura disponibles según los saldos del lote. */
function LotMenu({ lot, onPick }: { lot: DepotLot; onPick: (kind: LotAction) => void }) {
  const expired = lot.expiryLevel === 'EXPIRED'
  const options: { kind: LotAction; enabled: boolean }[] = [
    { kind: 'write-off', enabled: lot.availableVials + lot.quarantinedVials > 0 },
    { kind: 'quarantine', enabled: lot.availableVials > 0 },
    { kind: 'release', enabled: lot.quarantinedVials > 0 && !expired },
  ]
  if (!options.some((o) => o.enabled)) return null
  return (
    <Select aria-label={`Acciones del lote ${lot.lotNumber}`} value="" className="h-8 w-auto text-xs"
      onChange={(e) => onPick(e.target.value as LotAction)}>
      <option value="" disabled>Acciones…</option>
      {options.filter((o) => o.enabled).map((o) => <option key={o.kind} value={o.kind}>{lotActionTitle[o.kind]}</option>)}
    </Select>
  )
}

function LotStatus({ lot }: { lot: DepotLot }) {
  if (lot.expiryLevel === 'EXPIRED') return <StatusBadge status="CANCELLED" label="Vencido" />
  if (lot.availableVials + lot.quarantinedVials <= 0) return <StatusBadge status={undefined} label="Sin existencias" />
  if (lot.availableVials === 0) return <StatusBadge status="IN_PROGRESS" label="Solo cuarentena" />
  if (lot.expiryLevel) return <StatusBadge status="IN_PROGRESS" label={`Vence en ≤ ${lot.expiryLevel.replace('WITHIN_', '')} días`} />
  return <StatusBadge status="ACTIVE" label="Disponible" />
}
