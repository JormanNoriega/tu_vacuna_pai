import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Pill, Table, TableFooter, Toolbar } from '../../../components/ui'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useDepotLots, useIntake, useIntakes } from '../api'
import { intakeSourceLabel, type Intake } from '../types'
import { IntakeForm } from './IntakeForm'

/** Ingresos documentados del depósito y su detalle por lote. */
export function IntakesTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const intakes = useIntakes(institutionId)
  const lots = useDepotLots(institutionId)
  const [creating, setCreating] = useState(false)
  const [selected, setSelected] = useState<string | null>(null)
  const [registered, setRegistered] = useState<Intake | null>(null)

  return (
    <Card className="p-0">
      <Toolbar>
        <p className="text-sm text-muted">Cada ingreso agrupa los lotes recibidos en una misma entrega y se registra completo o no se registra.</p>
        <div className="flex-1" />
        {canWrite && <Button onClick={() => setCreating(true)}><Plus size={16} aria-hidden /> Registrar ingreso</Button>}
      </Toolbar>
      {intakes.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudieron consultar los ingresos: ${intakes.error.message}`} onRetry={() => void intakes.refetch()} /></div>
      ) : (
        <Table head={['Recepción', 'Procedencia', 'Entidad', 'Remisión', 'Lotes', 'Frascos', 'Temperatura', '']}>
          {intakes.data?.map((i) => (
            <tr key={i.id}>
              <td className="whitespace-nowrap">{formatDateTime(i.receivedAt)}</td>
              <td>{intakeSourceLabel[i.source] ?? i.source}</td>
              <td>{i.supplier}</td>
              <td className="font-mono text-[13px]">{i.documentNumber ?? '—'}</td>
              <td className="tabular-nums">{i.lineCount}</td>
              <td className="font-mono font-semibold tabular-nums">{i.totalVials}</td>
              <td><Temperature value={i.arrivalTemperature} decision={i.temperatureDecision} /></td>
              <td className="text-right"><Button variant="secondary" onClick={() => setSelected(i.id)}>Ver</Button></td>
            </tr>
          ))}
        </Table>
      )}
      {intakes.isPending && <EmptyState>Cargando ingresos…</EmptyState>}
      {intakes.data?.length === 0 && <EmptyState>Aún no hay ingresos documentados. Las entradas anteriores siguen en Movimientos.</EmptyState>}
      <TableFooter>{intakes.data?.length ?? 0} ingresos</TableFooter>

      <Dialog open={creating} onClose={() => setCreating(false)} title="Registrar ingreso al depósito">
        {creating && (
          <IntakeForm institutionId={institutionId} lots={lots.data ?? []} onClose={() => setCreating(false)}
            onDone={(intake) => { setCreating(false); setRegistered(intake) }} />
        )}
      </Dialog>
      <Dialog open={registered !== null} onClose={() => setRegistered(null)} title="Ingreso registrado">
        {registered && <IntakeDetail intake={registered} />}
      </Dialog>
      <Dialog open={selected !== null} onClose={() => setSelected(null)} title="Detalle del ingreso">
        {selected && <IntakeLoader institutionId={institutionId} intakeId={selected} />}
      </Dialog>
    </Card>
  )
}

function Temperature({ value, decision }: { value?: number | null; decision?: string | null }) {
  if (value === null || value === undefined) return <span className="text-muted">—</span>
  return (
    <span className="inline-flex items-center gap-2">
      <span className="font-mono tabular-nums">{value} °C</span>
      {decision === 'QUARANTINED' && <Pill tone="warning">Cuarentena</Pill>}
      {decision === 'ACCEPTED' && <Pill tone="warning">Aceptado fuera de rango</Pill>}
    </span>
  )
}

function IntakeLoader({ institutionId, intakeId }: { institutionId: string; intakeId: string }) {
  const intake = useIntake(institutionId, intakeId)
  if (intake.isError) return <ErrorBanner message={intake.error.message} onRetry={() => void intake.refetch()} />
  if (!intake.data) return <EmptyState>Cargando…</EmptyState>
  return <IntakeDetail intake={intake.data} />
}

function IntakeDetail({ intake }: { intake: Intake }) {
  return (
    <div className="space-y-4">
      {intake.warnings.length > 0 && (
        <ul className="space-y-1 rounded-lg bg-warning-container p-3 text-sm text-warning">
          {intake.warnings.map((w) => <li key={w}>{w}</li>)}
        </ul>
      )}
      <dl className="grid gap-x-6 gap-y-2 text-sm sm:grid-cols-2">
        <div><dt className="text-muted">Procedencia</dt><dd>{intakeSourceLabel[intake.source] ?? intake.source}</dd></div>
        <div><dt className="text-muted">Entidad</dt><dd>{intake.supplier}</dd></div>
        <div><dt className="text-muted">Remisión o acta</dt><dd>{intake.documentNumber ?? '—'}</dd></div>
        <div><dt className="text-muted">Recepción</dt><dd>{formatDateTime(intake.receivedAt)}</dd></div>
        <div><dt className="text-muted">Temperatura</dt><dd><Temperature value={intake.arrivalTemperature} decision={intake.temperatureDecision} /></dd></div>
        <div><dt className="text-muted">Rango de conservación aplicado</dt><dd>{intake.appliedMinCelsius == null ? '—' : `${intake.appliedMinCelsius} a ${intake.appliedMaxCelsius} °C`}</dd></div>
        <div><dt className="text-muted">Observaciones</dt><dd>{intake.note ?? '—'}</dd></div>
      </dl>
      <Table head={['Vacuna / laboratorio', 'Lote', 'Vencimiento', 'Frascos', 'Saldo']}>
        {intake.lines.map((l) => (
          <tr key={l.movementId}>
            <td><p className="font-semibold">{l.vaccineName}</p><p className="text-xs text-muted">{l.manufacturer}</p></td>
            <td className="font-mono text-[13px]">{l.lotNumber}</td>
            <td>{formatDate(l.expiresOn)}</td>
            <td className="font-mono tabular-nums">{l.vials}</td>
            <td>{l.balance === 'QUARANTINE' ? <Pill tone="warning">Cuarentena</Pill> : <Pill tone="good">Disponible</Pill>}</td>
          </tr>
        ))}
      </Table>
      <p className="text-sm text-muted">Total: {intake.totalVials} frascos</p>
    </div>
  )
}
