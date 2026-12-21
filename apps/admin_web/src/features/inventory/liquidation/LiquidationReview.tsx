import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ArrowLeft, Plus, Printer, Trash2 } from 'lucide-react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge } from '../../../components/ui'
import { formatDateTime } from '../../../lib/dates'
import { useInvPost, useLiquidation } from '../api'
import { liquidationReasonLabel, liquidationStatusLabel, shortageOnlyReasons, signed, type LiquidationLine } from '../types'
import { DosesTable, LineNotes, VialsTable } from './LiquidationTables'

type Reason = Schemas['InvLiquidationAdjustmentRequest']['reason']
type Part = { key: string; reason: Reason | ''; vials: string; note: string }

const emptyPart = (vials = '', key: string = crypto.randomUUID()): Part => ({ key, reason: '', vials, note: '' })

/** Suma explicada de una línea, con el signo de su diferencia. */
const explained = (line: LiquidationLine, parts: Part[]) =>
  Math.sign(line.difference ?? 0) * parts.reduce((sum, p) => sum + (Number(p.vials) || 0), 0)

/** Revisión de una liquidación: diferencias, explicación, cierre o anulación. */
export function LiquidationReview({ institutionId, id, canWrite, onBack }: { institutionId: string; id: string; canWrite: boolean; onBack: () => void }) {
  const query = useLiquidation(institutionId, id)
  const close = useInvPost<Schemas['InvLiquidationCloseRequest']>(institutionId)
  const cancel = useInvPost<Schemas['InvLiquidationCancelRequest']>(institutionId)
  const [parts, setParts] = useState<Record<string, Part[]>>({})
  const [closeNote, setCloseNote] = useState('')
  const [cancelNote, setCancelNote] = useState<string | null>(null)
  const q = query.data

  if (query.isError) return <ErrorBanner message={`No se pudo consultar la liquidación: ${query.error.message}`} onRetry={() => void query.refetch()} />
  if (!q) return <EmptyState>Cargando liquidación…</EmptyState>

  const open = q.status === 'COUNTED'
  const different = q.lines.filter((l) => l.difference)
  const partsOf = (l: LiquidationLine) => parts[l.custodyId] ?? [emptyPart(String(Math.abs(l.difference ?? 0)), l.custodyId)]
  const complete = different.every((l) =>
    explained(l, partsOf(l)) === l.difference && partsOf(l).every((p) => p.reason && Number(p.vials) > 0 && p.note.trim()))

  async function onClose() {
    const total = different.length
    if (!window.confirm(total === 0
      ? '¿Cerrar la liquidación? No hay diferencias. El acta no se podrá modificar.'
      : `¿Cerrar la liquidación? Se ajustará la custodia en ${total === 1 ? '1 lote' : `${total} lotes`}. El acta no se podrá modificar.`)) return
    try {
      await close.mutateAsync({
        resource: `liquidations/${encodeURIComponent(id)}/close`,
        body: {
          note: closeNote.trim() || null,
          adjustments: different.flatMap((l) => partsOf(l).map((p) => ({
            custodyId: l.custodyId, reason: p.reason as Reason, signedVials: Math.sign(l.difference!) * Number(p.vials), note: p.note.trim(),
          }))),
        },
      })
    } catch { /* close.error */ }
  }

  async function onCancel() {
    try {
      await cancel.mutateAsync({ resource: `liquidations/${encodeURIComponent(id)}/cancel`, body: { note: (cancelNote ?? '').trim() } })
      setCancelNote(null)
    } catch { /* cancel.error */ }
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Button variant="secondary" onClick={onBack}><ArrowLeft size={16} aria-hidden /> Volver</Button>
        {q.status !== 'CANCELLED' && (
          <Link to={`/liquidaciones/${q.id}/imprimir`} target="_blank" rel="noopener" className="inline-flex items-center gap-1 text-sm font-medium text-primary hover:underline">
            <Printer size={14} aria-hidden /> {open ? 'Imprimir borrador' : 'Imprimir acta'}
          </Link>
        )}
      </div>
      <Card>
        <CardHeader
          title={`Liquidación N.º ${q.number} · ${q.vaccinatorName}`}
          description={<>
            Período: {q.previousCutAt ? `desde ${formatDateTime(q.previousCutAt)}` : 'desde el inicio de la custodia'} hasta {formatDateTime(q.cutAt)}.
            {q.campaignName && ` Jornada: ${q.campaignName}.`} Contó {q.countedByName}{q.countNote && `: «${q.countNote}»`}.
          </>}
          actions={<StatusBadge status={q.status} label={liquidationStatusLabel[q.status]} />}
        />
        {!open && <p className="pt-3 text-sm text-muted">{q.status === 'CLOSED' ? 'Cerró' : 'Anuló'} {q.finishedByName}, {formatDateTime(q.finishedAt)}{q.finishNote && `: «${q.finishNote}»`}.</p>}
        {open && <p className="pt-3 text-sm text-muted">El vacunador puede seguir trabajando: lo posterior al corte queda en el siguiente período.</p>}
        <h3 className="pt-5 text-sm font-semibold text-ink">Frascos cerrados</h3>
        <VialsTable liquidation={q} detail={(l) => (
          <div className="space-y-3">
            <LineNotes line={l} />
            {open && canWrite && Boolean(l.difference) && (
              <Explanation line={l} parts={partsOf(l)} onChange={(next) => setParts((all) => ({ ...all, [l.custodyId]: next }))} />
            )}
          </div>
        )} />
        {q.status !== 'CANCELLED' && (
          <>
            <h3 className="pt-6 text-sm font-semibold text-ink">Dosis aplicadas en el período</h3>
            <DosesTable liquidation={q} />
          </>
        )}
      </Card>

      {open && canWrite && (
        <Card>
          <CardHeader title="Cerrar" description="Al cerrar, la custodia queda igual a lo contado más lo ocurrido después del corte." />
          <div className="space-y-3 pt-3">
            {q.pendingIncidents > 0 && (
              <p className="rounded-lg bg-warning-container px-4 py-3 text-sm text-warning">
                Faltan {q.pendingIncidents} dosis por conciliar anteriores al corte.{' '}
                <Link to="/entregas?tab=conciliacion" className="font-semibold underline">Decidirlas</Link>
              </p>
            )}
            <Field label="Observación del cierre"><Input maxLength={1000} value={closeNote} onChange={(e) => setCloseNote(e.target.value)} /></Field>
            {close.isError && <ErrorBanner message={close.error.message} />}
            {cancel.isError && <ErrorBanner message={cancel.error.message} />}
            <div className="flex flex-wrap justify-end gap-2">
              <Button variant="secondary" onClick={() => setCancelNote((n) => (n === null ? '' : null))}>Anular conteo</Button>
              <Button disabled={!complete || q.pendingIncidents > 0 || close.isPending} onClick={() => void onClose()}>
                {close.isPending ? 'Cerrando…' : 'Cerrar liquidación'}
              </Button>
            </div>
            {cancelNote !== null && (
              <form className="flex flex-wrap items-end gap-2 border-t border-line pt-3" onSubmit={(e) => { e.preventDefault(); void onCancel() }}>
                <div className="flex-1"><Field label="Motivo de la anulación *"><Input required maxLength={1000} value={cancelNote} onChange={(e) => setCancelNote(e.target.value)} placeholder="Por qué el conteo no es válido" /></Field></div>
                <Button type="submit" disabled={!cancelNote.trim() || cancel.isPending}>Confirmar anulación</Button>
              </form>
            )}
          </div>
        </Card>
      )}
    </div>
  )
}

/** Reparte la diferencia de un lote entre motivos; la suma debe ser exacta. */
function Explanation({ line, parts, onChange }: { line: LiquidationLine; parts: Part[]; onChange: (parts: Part[]) => void }) {
  const difference = line.difference ?? 0
  const missing = Math.abs(difference) - parts.reduce((sum, p) => sum + (Number(p.vials) || 0), 0)
  const reasons = Object.entries(liquidationReasonLabel).filter(([value]) => difference < 0 || !shortageOnlyReasons.has(value))
  const set = (key: string, patch: Partial<Part>) => onChange(parts.map((p) => (p.key === key ? { ...p, ...patch } : p)))
  return (
    <fieldset className="space-y-2 rounded-lg border border-line bg-subtle p-3">
      <legend className="px-1 text-xs font-semibold text-ink">Explicar {signed(difference)} de {line.vaccineName}, lote {line.lotNumber}</legend>
      {parts.map((p) => (
        <div key={p.key} className="grid gap-2 sm:grid-cols-[14rem_6rem_1fr_auto] sm:items-end">
          <Field label="Motivo *">
            <Select value={p.reason} onChange={(e) => set(p.key, { reason: e.target.value as Reason })}>
              <option value="">Selecciona…</option>
              {reasons.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
            </Select>
          </Field>
          <Field label="Frascos *"><Input type="number" min={1} max={Math.abs(difference)} value={p.vials} onChange={(e) => set(p.key, { vials: e.target.value })} /></Field>
          <Field label="Nota *"><Input maxLength={1000} value={p.note} onChange={(e) => set(p.key, { note: e.target.value })} /></Field>
          {parts.length > 1 && (
            <Button variant="secondary" aria-label="Quitar motivo" onClick={() => onChange(parts.filter((x) => x.key !== p.key))}><Trash2 size={16} aria-hidden /></Button>
          )}
        </div>
      ))}
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
        <span className={missing === 0 ? 'text-muted' : 'font-semibold text-danger'}>
          {missing === 0 ? 'La diferencia está repartida por completo.' : missing > 0 ? `Faltan ${missing} por explicar.` : `Sobran ${-missing} en la explicación.`}
        </span>
        <Button variant="secondary" className="h-8 px-3 text-xs" onClick={() => onChange([...parts, emptyPart(missing > 0 ? String(missing) : '')])}><Plus size={14} aria-hidden /> Otro motivo</Button>
      </div>
      {parts.some((p) => p.reason === 'UNEXPLAINED') && <p className="text-xs text-muted">«Sin explicar» no es una pérdida: queda en seguimiento hasta que se registre su explicación.</p>}
    </fieldset>
  )
}
