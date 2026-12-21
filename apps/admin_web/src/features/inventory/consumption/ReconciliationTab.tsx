import { useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Pill, Select, Table, Tabs, Toolbar } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDate } from '../../../lib/dates'
import { useConsumptionActivation, useInvPost, useReconciliation, type ReconciliationFilter } from '../api'
import {
  consumptionReasonLabel, doseActionLabel, reconciliationStateLabel, vialCode, type DoseReconciliation,
} from '../types'

/** La activación y las dosis se leen en hora de Colombia (doc 19, §12). */
const bogota = new Intl.DateTimeFormat('es-CO', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'America/Bogota' })
const inBogota = (iso: string) => `${bogota.format(new Date(iso))} (hora de Colombia)`

const filters: { value: ReconciliationFilter; label: string }[] = [
  { value: 'pending', label: 'Pendientes' },
  { value: 'multidose', label: 'Multidosis pendiente' },
  { value: 'resolved', label: 'Incidencias resueltas' },
  { value: 'all', label: 'Todas' },
]

/**
 * Bandeja de conciliación del consumo. Cada dosis aplicada desde la activación tiene una resolución
 * logística: consumo confirmado, incidencia o multidosis pendiente. Las incidencias nunca impidieron
 * registrar la dosis; aquí el administrador las cierra consumiendo desde la custodia o documentándolas.
 */
export function ReconciliationTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const [filter, setFilter] = useState<ReconciliationFilter>('pending')
  const rows = useReconciliation(institutionId, filter)
  const [deciding, setDeciding] = useState<DoseReconciliation | null>(null)
  const data = rows.data ?? []
  const critical = filter === 'pending' ? data.filter((r) => r.critical).length : 0

  return (
    <div className="space-y-4">
      <ActivationCard institutionId={institutionId} canWrite={canWrite} />
      {critical > 0 && (
        <div role="alert" className="rounded-lg border border-danger/40 bg-danger-container px-4 py-3 text-sm text-danger">
          {critical === 1 ? '1 dosis se registró' : `${critical} dosis se registraron`} con un <strong>lote vencido</strong> a
          la fecha de aplicación. El registro clínico se conserva; requiere revisión clínica y logística.
        </div>
      )}
      <Card className="p-0">
        <Toolbar>
          <Tabs value={filter} onChange={setFilter} items={filters} />
        </Toolbar>
        {filter === 'multidose' && (
          <p className="px-5 pt-3 text-sm text-muted">
            El consumo multidosis aún no está activo: estas dosis están registradas clínicamente, pero no descuentan
            frascos ni abren uno, hasta contar con reglas verificadas por biológico (apertura, conservación y tiempo de uso).
          </p>
        )}
        {rows.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudo consultar la bandeja: ${rows.error.message}`} onRetry={() => void rows.refetch()} /></div>
        ) : (
          <Table head={['Aplicada', 'Vacunador', 'Vacuna / lote', 'Situación', 'Detalle', '']}>
            {data.map((r) => (
              <tr key={r.doseId}>
                <td className="whitespace-nowrap">{inBogota(r.appliedAt).replace(' (hora de Colombia)', '')}</td>
                <td>{r.vaccinatorName}</td>
                <td>
                  {r.vaccineName}
                  <div className="font-mono text-xs text-muted">
                    {r.lotNumber ?? 'sin lote'}{r.expiresOn && <> · vence {formatDate(r.expiresOn)}</>}
                  </div>
                </td>
                <td>
                  <div className="flex flex-wrap gap-1">
                    <Pill tone={tone(r)}>{reconciliationStateLabel[r.state] ?? r.state}</Pill>
                    {r.doseCancelled && <Pill tone="neutral">Dosis anulada</Pill>}
                  </div>
                  {r.reason && <div className={`mt-1 text-xs ${r.critical ? 'font-semibold text-danger' : 'text-muted'}`}>{consumptionReasonLabel[r.reason] ?? r.reason}{r.liquidationNumber != null && ` (N.º ${r.liquidationNumber})`}</div>}
                </td>
                <td className="text-sm text-muted">
                  {r.declaredNote && <div>Vacunador: «{r.declaredNote}»</div>}
                  {r.vialNumber != null && <div>Frasco <span className="font-mono">{vialCode(r.vialNumber)}</span></div>}
                  {r.actions.map((a) => (
                    <div key={a.id}>
                      {doseActionLabel[a.action] ?? a.action}
                      {a.vialNumber != null && <> (<span className="font-mono">{vialCode(a.vialNumber)}</span>)</>}: {a.note} — {a.recordedByName}
                    </div>
                  ))}
                </td>
                <td>{canWrite && decisions(r).length > 0 && <Button variant="secondary" onClick={() => setDeciding(r)}>Decidir</Button>}</td>
              </tr>
            ))}
          </Table>
        )}
        {rows.isPending && <EmptyState>Cargando bandeja…</EmptyState>}
        {!rows.isPending && !rows.isError && data.length === 0 && <EmptyState>No hay dosis en esta vista.</EmptyState>}
      </Card>
      <Dialog open={deciding != null} onClose={() => setDeciding(null)} title="Conciliar dosis">
        {deciding && <DecisionForm institutionId={institutionId} row={deciding} onDone={() => setDeciding(null)} />}
      </Dialog>
    </div>
  )
}

function tone(r: DoseReconciliation) {
  if (r.critical && r.state === 'PENDING') return 'critical' as const
  if (r.state === 'RESOLVED') return 'good' as const
  if (r.state === 'MULTIDOSE_PENDING') return 'neutral' as const
  return 'warning' as const
}

type Decision = Schemas['InvDoseActionRequest']['action']

/** Decisiones posibles según la situación; el servidor vuelve a validarlas. */
function decisions(r: DoseReconciliation): { value: Decision; label: string }[] {
  if (r.state === 'PENDING') {
    const document = { value: 'DOCUMENT' as const, label: 'Documentar sin efecto en existencias' }
    return r.doseCancelled ? [document] : [{ value: 'CONSUME_NOW', label: 'Consumir ahora desde la custodia del vacunador' }, document]
  }
  if (r.state === 'CANCELLED_REVIEW') {
    return [
      { value: 'REVERSE', label: 'Revertir: el frasco sigue cerrado (error de registro)' },
      { value: 'KEEP', label: 'Mantener el consumo: el frasco se usó o se perdió' },
    ]
  }
  return []
}

function DecisionForm({ institutionId, row, onDone }: { institutionId: string; row: DoseReconciliation; onDone: () => void }) {
  const post = useInvPost<Schemas['InvDoseActionRequest']>(institutionId)
  const id = useOperationId()
  const options = decisions(row)
  // Tras una liquidación cerrada lo habitual es documentar: el cierre ya ajustó lo que faltaba.
  const late = row.reason === 'AFTER_LIQUIDATION'
  const [action, setAction] = useState<Decision>(late ? 'DOCUMENT' : options[0]?.value ?? 'DOCUMENT')
  const [note, setNote] = useState('')

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: `consumption/reconciliation/${row.doseId}/actions`,
        body: { id: id.current, action, note: note.trim() },
      })
      onDone()
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-3">
      <p className="text-sm text-muted">
        {row.vaccinatorName} · {row.vaccineName} · lote <span className="font-mono">{row.lotNumber ?? 'sin lote'}</span>
        {row.reason && <> · {consumptionReasonLabel[row.reason] ?? row.reason}</>}
      </p>
      {late && (
        <p className="rounded-lg bg-warning-container px-4 py-3 text-sm text-warning">
          Se aplicó antes del corte de la liquidación N.º {row.liquidationNumber}, ya cerrada. Si su frasco faltaba en ese conteo, documéntala:
          el ajuste ya lo descontó y consumirla ahora lo descontaría dos veces.
        </p>
      )}
      <Field label="Decisión">
        <Select value={action} onChange={(e) => { setAction(e.target.value as Decision); id.renew() }}>
          {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </Select>
      </Field>
      {action === 'CONSUME_NOW' && (
        <p className="text-xs text-muted">Abre un frasco monodosis de la custodia del vacunador en este lote. Si el lote era provisional, resuélvelo antes en Inventario.</p>
      )}
      <Field label="Motivo *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onDone}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Registrando…' : 'Registrar decisión'}</Button>
      </div>
    </form>
  )
}

/** Activación por institución: un instante en hora de Colombia; reprogramable solo mientras no llegue. */
function ActivationCard({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const activation = useConsumptionActivation(institutionId)
  const put = useInvPost<{ enabledAt: string | null }>(institutionId, 'PUT')
  const [scheduled, setScheduled] = useState('')
  const a = activation.data
  const effective = a?.effective ?? false

  async function activate(at: string | null) {
    if (at === null && !window.confirm('Desde este momento, cada dosis registrada descontará la custodia del vacunador. Esta activación no se puede deshacer. ¿Continuar?')) return
    try {
      await put.mutateAsync({ resource: 'consumption/activation', body: { enabledAt: at } })
      setScheduled('')
    } catch { /* put.error */ }
  }

  return (
    <Card>
      <CardHeader
        title="Consumo automático de dosis"
        description={
          activation.isPending ? 'Consultando…'
            : effective && a ? <>Activo desde {inBogota(a.enabledAt)}, por {a.enabledByName}. Las dosis aplicadas antes de ese instante no generan consumo.</>
            : a ? <>Programado para {inBogota(a.enabledAt)}, por {a.enabledByName}.</>
            : 'Sin activar: las dosis se registran sin descontar la custodia. Las dosis con lote vencido sí generan incidencia.'
        }
        actions={effective ? <Pill tone="good">Activo</Pill> : a ? <Pill tone="warning">Programado</Pill> : <Pill tone="neutral">Sin activar</Pill>}
      />
      {activation.isError && <ErrorBanner message={`No se pudo consultar la activación: ${activation.error.message}`} onRetry={() => void activation.refetch()} />}
      {canWrite && !effective && !activation.isPending && !activation.isError && (
        <div className="flex flex-wrap items-end gap-3 pt-3">
          <Button onClick={() => void activate(null)} disabled={put.isPending}>Activar ahora</Button>
          <Field label="o programar (hora de Colombia)">
            <Input type="datetime-local" value={scheduled} onChange={(e) => setScheduled(e.target.value)} />
          </Field>
          <Button variant="secondary" disabled={!scheduled || put.isPending} onClick={() => void activate(`${scheduled}:00-05:00`)}>Programar</Button>
        </div>
      )}
      {put.isError && <div className="pt-3"><ErrorBanner message={put.error.message} /></div>}
    </Card>
  )
}
