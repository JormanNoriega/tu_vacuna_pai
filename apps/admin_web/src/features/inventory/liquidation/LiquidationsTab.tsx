import { useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Pill, Select, StatusBadge, Table, TableFooter } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useInvPost, useLiquidations, useLiquidationSheet, useLiquidationVaccinators, useUnexplainedDifferences } from '../api'
import { liquidationReasonLabel, liquidationStatusLabel, shortageOnlyReasons, signed, type LiquidationVaccinator, type UnexplainedDifference } from '../types'
import { LiquidationReview } from './LiquidationReview'

/** Liquidaciones de custodia (doc 20): quién falta, diferencias en seguimiento e historial. */
export function LiquidationsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const vaccinators = useLiquidationVaccinators(institutionId)
  const unexplained = useUnexplainedDifferences(institutionId)
  const history = useLiquidations(institutionId)
  const [reviewing, setReviewing] = useState<string | null>(null)
  const [counting, setCounting] = useState<LiquidationVaccinator | null>(null)
  const [explaining, setExplaining] = useState<UnexplainedDifference | null>(null)

  if (reviewing) return <LiquidationReview key={reviewing} institutionId={institutionId} id={reviewing} canWrite={canWrite} onBack={() => setReviewing(null)} />

  return (
    <div className="space-y-4">
      <Card className="p-0">
        <CardHeader title="Vacunadores con custodia" description="El vacunador cuenta desde el móvil. El conteo fija el corte; aquí se revisa y se cierra." />
        {vaccinators.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudieron consultar los vacunadores: ${vaccinators.error.message}`} onRetry={() => void vaccinators.refetch()} /></div>
        ) : (
          <Table head={['Vacunador', 'Frascos en custodia', 'Última liquidación', 'Pendiente', '']}>
            {(vaccinators.data ?? []).map((v) => (
              <tr key={v.vaccinatorId}>
                <td className="font-medium">{v.vaccinatorName}</td>
                <td><span className="font-mono">{v.heldVials}</span> <span className="text-muted">en {v.lots} lotes</span></td>
                <td className="whitespace-nowrap">{v.lastCutAt ? formatDateTime(v.lastCutAt) : <span className="text-muted">Nunca</span>}</td>
                <td>
                  <div className="flex flex-wrap gap-1">
                    {v.openLiquidationId && <Pill tone="warning">Conteo por revisar</Pill>}
                    {v.pendingIncidents > 0 && <Pill tone="warning">{v.pendingIncidents} dosis por conciliar</Pill>}
                    {v.unadoptedAssignments > 0 && <Pill tone="warning">{v.unadoptedAssignments} entregas sin adoptar</Pill>}
                  </div>
                </td>
                <td className="text-right">
                  {v.openLiquidationId
                    ? <Button onClick={() => setReviewing(v.openLiquidationId!)}>Revisar</Button>
                    : canWrite && <Button variant="secondary" onClick={() => setCounting(v)}>Conteo presencial</Button>}
                </td>
              </tr>
            ))}
          </Table>
        )}
        {vaccinators.isPending && <EmptyState>Cargando…</EmptyState>}
        {vaccinators.data?.length === 0 && <EmptyState>Ningún vacunador tiene custodia todavía.</EmptyState>}
      </Card>

      {unexplained.isError && <ErrorBanner message={`No se pudieron consultar las diferencias sin explicar: ${unexplained.error.message}`} onRetry={() => void unexplained.refetch()} />}
      {(unexplained.data ?? []).length > 0 && (
        <Card className="p-0">
          <CardHeader title="Diferencias sin explicar" description="Ya se ajustaron a lo contado. No son pérdidas: siguen aquí hasta registrar su explicación." />
          <Table head={['Liquidación', 'Vacunador', 'Vacuna / lote', 'Frascos', 'Nota', '']}>
            {(unexplained.data ?? []).map((u) => (
              <tr key={u.adjustmentId}>
                <td className="whitespace-nowrap font-mono">N.º {u.liquidationNumber}</td>
                <td>{u.vaccinatorName}</td>
                <td>{u.vaccineName}<div className="font-mono text-xs text-muted">{u.lotNumber}</div></td>
                <td className="font-mono">{signed(u.signedVials)}</td>
                <td className="text-muted">{u.note}</td>
                <td className="text-right">{canWrite && <Button variant="secondary" onClick={() => setExplaining(u)}>Explicar</Button>}</td>
              </tr>
            ))}
          </Table>
        </Card>
      )}

      <Card className="p-0">
        <CardHeader title="Historial" />
        {history.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudieron consultar las liquidaciones: ${history.error.message}`} onRetry={() => void history.refetch()} /></div>
        ) : (
          <Table head={['N.º', 'Corte', 'Vacunador', 'Jornada', 'Estado', 'Contó', 'Cerró o anuló', '']}>
            {(history.data ?? []).map((q) => (
              <tr key={q.id}>
                <td className="font-mono">{q.number}</td>
                <td className="whitespace-nowrap">{formatDateTime(q.cutAt)}</td>
                <td className="font-medium">{q.vaccinatorName}</td>
                <td className="text-muted">{q.campaignName ?? '—'}</td>
                <td><StatusBadge status={q.status} label={liquidationStatusLabel[q.status]} /></td>
                <td className="text-muted">{q.countedByName}</td>
                <td className="text-muted">{q.finishedByName ?? '—'}</td>
                <td className="text-right"><Button variant="secondary" onClick={() => setReviewing(q.id)}>Ver</Button></td>
              </tr>
            ))}
          </Table>
        )}
        {history.isPending && <EmptyState>Cargando…</EmptyState>}
        {history.data?.length === 0 && <EmptyState>Aún no hay liquidaciones.</EmptyState>}
        <TableFooter>Mostrando las {history.data?.length ?? 0} liquidaciones más recientes</TableFooter>
      </Card>

      <Dialog open={counting !== null} onClose={() => setCounting(null)} title={`Conteo presencial · ${counting?.vaccinatorName ?? ''}`}>
        {counting && <CountForm institutionId={institutionId} vaccinatorId={counting.vaccinatorId} onClose={() => setCounting(null)} onCounted={(id) => { setCounting(null); setReviewing(id) }} />}
      </Dialog>
      <Dialog open={explaining !== null} onClose={() => setExplaining(null)} title="Explicar diferencia">
        {explaining && <ExplanationForm institutionId={institutionId} item={explaining} onClose={() => setExplaining(null)} />}
      </Dialog>
    </div>
  )
}

const fields = [
  { key: 'openVials', label: 'Abiertos' }, { key: 'exhaustedVials', label: 'Agotados' },
  { key: 'discardedVials', label: 'Descartados' }, { key: 'discardedDoses', label: 'Dosis descartadas' },
] as const
type Counted = Record<'closedVials' | (typeof fields)[number]['key'], string>
const blank: Counted = { closedVials: '', openVials: '', exhaustedVials: '', discardedVials: '', discardedDoses: '' }

function CountForm({ institutionId, vaccinatorId, onClose, onCounted }: { institutionId: string; vaccinatorId: string; onClose: () => void; onCounted: (id: string) => void }) {
  const sheet = useLiquidationSheet(institutionId, vaccinatorId)
  const post = useInvPost<Schemas['InvLiquidationCountRequest']>(institutionId)
  const id = useOperationId()
  const [counts, setCounts] = useState<Record<string, Counted>>({})
  const [campaignId, setCampaignId] = useState('')
  const [note, setNote] = useState('')
  const of = (custodyId: string) => counts[custodyId] ?? blank
  const set = (custodyId: string, key: keyof Counted, value: string) => {
    setCounts((all) => ({ ...all, [custodyId]: { ...of(custodyId), [key]: value } }))
    id.renew()
  }

  if (sheet.isError) return <ErrorBanner message={`No se pudo preparar el conteo: ${sheet.error.message}`} onRetry={() => void sheet.refetch()} />
  if (!sheet.data) return <EmptyState>Preparando conteo…</EmptyState>
  if (sheet.data.blockers.length > 0) {
    return (
      <div className="space-y-3 text-sm">
        <p className="font-semibold text-ink">Todavía no se puede contar:</p>
        <ul className="list-disc space-y-1 pl-5 text-muted">{sheet.data.blockers.map((b) => <li key={b}>{b}</li>)}</ul>
        <div className="flex justify-end"><Button variant="secondary" onClick={onClose}>Cerrar</Button></div>
      </div>
    )
  }

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: 'liquidations',
        body: {
          id: id.current, vaccinatorId, campaignId: campaignId || null, note: note.trim(),
          lines: sheet.data!.lines.map((l) => {
            const c = of(l.custodyId)
            return {
              custodyId: l.custodyId, closedVials: Number(c.closedVials),
              ...(l.multidose && Object.fromEntries(fields.map((f) => [f.key, Number(c[f.key]) || 0]))),
            }
          }),
        },
      })
      onCounted(id.current)
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">Cuenta los frascos cerrados de cada lote junto al vacunador. Antes, registra las devoluciones y novedades que falten y pídele sincronizar el móvil. Al guardar se fija el corte.</p>
      {sheet.data.lines.map((l) => (
        <fieldset key={l.custodyId} className="space-y-2 rounded-lg border border-line p-3">
          <legend className="px-1 text-sm font-semibold text-ink">{l.vaccineName} · <span className="font-mono">{l.lotNumber}</span></legend>
          <p className="text-xs text-muted">Vence {formatDate(l.expiresOn)}{l.expired && ' · VENCIDO: cuéntalo y devuélvelo'}{l.toReceiveVials > 0 && ` · ${l.toReceiveVials} frascos por recibir, no los incluyas`}</p>
          <div className="grid gap-2 sm:grid-cols-5">
            <Field label="Frascos cerrados *"><Input required type="number" min={0} value={of(l.custodyId).closedVials} onChange={(e) => set(l.custodyId, 'closedVials', e.target.value)} /></Field>
            {l.multidose && fields.map((f) => (
              <Field key={f.key} label={f.label}><Input type="number" min={0} value={of(l.custodyId)[f.key]} onChange={(e) => set(l.custodyId, f.key, e.target.value)} /></Field>
            ))}
          </div>
        </fieldset>
      ))}
      <Field label="Jornada (opcional)">
        <Select value={campaignId} onChange={(e) => { setCampaignId(e.target.value); id.renew() }}>
          <option value="">Sin jornada</option>
          {sheet.data.campaigns.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </Select>
      </Field>
      <Field label="Cómo se hizo el conteo *"><Input required maxLength={1000} value={note} onChange={(e) => { setNote(e.target.value); id.renew() }} placeholder="Lugar y quién estuvo presente" /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Guardando…' : 'Guardar conteo'}</Button>
      </div>
    </form>
  )
}

function ExplanationForm({ institutionId, item, onClose }: { institutionId: string; item: UnexplainedDifference; onClose: () => void }) {
  const post = useInvPost<Schemas['InvAdjustmentExplanationRequest']>(institutionId)
  const id = useOperationId()
  const [reason, setReason] = useState('')
  const [note, setNote] = useState('')
  const reasons = Object.entries(liquidationReasonLabel).filter(([v]) => v !== 'UNEXPLAINED' && (item.signedVials < 0 || !shortageOnlyReasons.has(v)))

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: `liquidations/adjustments/${encodeURIComponent(item.adjustmentId)}/explanations`,
        body: { id: id.current, reason: reason as Schemas['InvAdjustmentExplanationRequest']['reason'], note: note.trim() },
      })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">
        {signed(item.signedVials)} frascos de {item.vaccineName}, lote <span className="font-mono">{item.lotNumber}</span>, de {item.vaccinatorName}.
        La explicación se agrega al acta N.º {item.liquidationNumber} sin cambiarla ni mover existencias.
      </p>
      <Field label="Motivo *">
        <Select required value={reason} onChange={(e) => { setReason(e.target.value); id.renew() }}>
          <option value="">Selecciona…</option>
          {reasons.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </Select>
      </Field>
      <Field label="Nota *"><Input required maxLength={1000} value={note} onChange={(e) => { setNote(e.target.value); id.renew() }} /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Registrando…' : 'Registrar explicación'}</Button>
      </div>
    </form>
  )
}
