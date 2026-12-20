import type { Schemas } from '../../../api/client'
import { useState, type FormEvent } from 'react'
import { ArrowLeft, ClipboardList } from 'lucide-react'
import { Button } from '../../../components/Button'
import { Card, EmptyState, ErrorBanner, Field, Input, Pill, Select, Table, Toolbar } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useInstitutionVaccines } from '../../catalog/api'
import { useCount, useCounts, useInvPost } from '../api'
import { adjustmentReasonLabel, countStatusLabel, type CountLine, type InventoryCount } from '../types'

const statusTone = { OPEN: 'warning', CLOSED: 'good', CANCELLED: 'neutral' } as const

/** Conteos físicos: se registra lo contado por lote y al cerrar se ajustan las diferencias. */
export function CountsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const counts = useCounts(institutionId)
  const [selected, setSelected] = useState<string | null>(null)
  if (selected) return <CountDetail institutionId={institutionId} countId={selected} canWrite={canWrite} onBack={() => setSelected(null)} />
  const open = counts.data?.find((c) => c.status === 'OPEN')

  return (
    <div className="space-y-4">
      {canWrite && !open && <StartCount institutionId={institutionId} onStarted={setSelected} />}
      <Card className="p-0">
        {counts.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudieron consultar los conteos: ${counts.error.message}`} onRetry={() => void counts.refetch()} /></div>
        ) : (
          <Table head={['Iniciado', 'Estado', 'Lotes contados', 'Ajustes', 'Finalizado', '']}>
            {counts.data?.map((c) => (
              <tr key={c.id}>
                <td className="whitespace-nowrap">{formatDateTime(c.startedAt)}</td>
                <td><Pill tone={statusTone[c.status]}>{countStatusLabel[c.status]}</Pill></td>
                <td className="tabular-nums">{c.countedLines} de {c.lineCount}</td>
                <td className="tabular-nums">{c.adjustmentCount}</td>
                <td className="whitespace-nowrap">{formatDateTime(c.finishedAt)}</td>
                <td className="text-right"><Button variant="secondary" onClick={() => setSelected(c.id)}>{c.status === 'OPEN' && canWrite ? 'Continuar' : 'Ver'}</Button></td>
              </tr>
            ))}
          </Table>
        )}
        {counts.isPending && <EmptyState>Cargando conteos…</EmptyState>}
        {counts.data?.length === 0 && <EmptyState>No se han hecho conteos físicos.</EmptyState>}
      </Card>
    </div>
  )
}

function StartCount({ institutionId, onStarted }: { institutionId: string; onStarted: (id: string) => void }) {
  const vaccines = useInstitutionVaccines(institutionId)
  const post = useInvPost<Schemas['InvStartCountRequest']>(institutionId)
  const id = useOperationId()
  const [vaccineId, setVaccineId] = useState('')
  const [note, setNote] = useState('')

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      const count = await post.mutateAsync({ resource: 'depot/counts', body: { id: id.current, vaccineId: vaccineId || null, note: note.trim() || null } }) as InventoryCount
      onStarted(count.id)
    } catch { /* post.error */ }
  }

  return (
    <Card>
      <form onSubmit={onSubmit} className="flex flex-wrap items-end gap-3">
        <div className="min-w-56"><Field label="Vacuna a contar">
          <Select value={vaccineId} onChange={(e) => setVaccineId(e.target.value)}>
            <option value="">Todas</option>
            {(vaccines.data ?? []).filter((v) => v.enabled).map((v) => <option key={v.vaccineId} value={v.vaccineId}>{v.name}</option>)}
          </Select>
        </Field></div>
        <div className="min-w-64 flex-1"><Field label="Observación"><Input maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Ej. conteo de cierre de mes" /></Field></div>
        <Button type="submit" disabled={post.isPending}><ClipboardList size={16} aria-hidden /> Iniciar conteo</Button>
        {post.isError && <div className="w-full"><ErrorBanner message={post.error.message} /></div>}
      </form>
    </Card>
  )
}

const differenceOf = (l: CountLine) =>
  l.countedAvailable == null ? null : { available: l.countedAvailable - l.currentAvailable, quarantined: (l.countedQuarantined ?? 0) - l.currentQuarantined }

function CountDetail({ institutionId, countId, canWrite, onBack }: { institutionId: string; countId: string; canWrite: boolean; onBack: () => void }) {
  const count = useCount(institutionId, countId)
  const close = useInvPost<Schemas['InvCloseCountRequest']>(institutionId)
  const cancel = useInvPost<Record<string, never>>(institutionId)
  const [decisions, setDecisions] = useState<Record<string, { reason: string; note: string }>>({})
  if (count.isError) return <ErrorBanner message={`No se pudo consultar el conteo: ${count.error.message}`} onRetry={() => void count.refetch()} />
  if (!count.data) return <EmptyState>Cargando conteo…</EmptyState>
  const c = count.data
  const editable = canWrite && c.status === 'OPEN'
  const withDifference = c.lines.filter((l) => { const d = differenceOf(l); return d && (d.available !== 0 || d.quarantined !== 0) })
  const counted = c.lines.filter((l) => l.countedAvailable != null).length
  const stale = c.lines.filter((l) => l.stale)

  async function onClose() {
    try {
      await close.mutateAsync({
        resource: `depot/counts/${countId}/close`,
        body: { decisions: withDifference.map((l) => ({ lotId: l.lotId, reason: (decisions[l.lotId]?.reason ?? '') as Schemas['InvCountDecision']['reason'], note: decisions[l.lotId]?.note ?? '' })) },
      })
    } catch { /* close.error */ }
  }

  return (
    <div className="space-y-4">
      <Toolbar>
        <Button variant="secondary" onClick={onBack}><ArrowLeft size={16} aria-hidden /> Conteos</Button>
        <p className="text-sm text-muted">Iniciado {formatDateTime(c.startedAt)} · {counted} de {c.lines.length} lotes contados{c.note ? ` · ${c.note}` : ''}</p>
        <div className="flex-1" />
        <Pill tone={statusTone[c.status]}>{countStatusLabel[c.status]}</Pill>
      </Toolbar>
      {stale.length > 0 && editable && (
        <ErrorBanner message={`Hubo movimientos después de contar: ${stale.map((l) => l.lotNumber).join(', ')}. Vuelve a contarlos antes de cerrar.`} />
      )}
      <Card className="p-0">
        <Table head={['Vacuna / lote', 'Vence', 'Sistema: disp. / cuar.', 'Contado: disp. / cuar.', 'Diferencia', '']}>
          {c.lines.map((l) => <LineRow key={l.lotId} institutionId={institutionId} countId={countId} line={l} editable={editable} />)}
        </Table>
      </Card>
      {editable && withDifference.length > 0 && (
        <Card>
          <h3 className="mb-3 font-semibold">Motivo de cada diferencia</h3>
          <div className="space-y-3">
            {withDifference.map((l) => (
              <div key={l.lotId} className="grid gap-3 sm:grid-cols-[1fr_14rem_2fr]">
                <p className="self-center text-sm">{l.vaccineName} · <span className="font-mono">{l.lotNumber}</span></p>
                <Select aria-label={`Motivo ${l.lotNumber}`} value={decisions[l.lotId]?.reason ?? ''}
                  onChange={(e) => setDecisions((d) => ({ ...d, [l.lotId]: { reason: e.target.value, note: d[l.lotId]?.note ?? '' } }))}>
                  <option value="" disabled>Motivo…</option>
                  {Object.entries(adjustmentReasonLabel).map(([v, label]) => <option key={v} value={v}>{label}</option>)}
                </Select>
                <Input aria-label={`Explicación ${l.lotNumber}`} maxLength={1000} placeholder="Explicación" value={decisions[l.lotId]?.note ?? ''}
                  onChange={(e) => setDecisions((d) => ({ ...d, [l.lotId]: { reason: d[l.lotId]?.reason ?? '', note: e.target.value } }))} />
              </div>
            ))}
          </div>
        </Card>
      )}
      {(close.isError || cancel.isError) && <ErrorBanner message={(close.error ?? cancel.error)!.message} />}
      {editable && (
        <div className="flex justify-end gap-2">
          <Button variant="secondary" disabled={cancel.isPending} onClick={() => void cancel.mutateAsync({ resource: `depot/counts/${countId}/cancel`, body: {} }).catch(() => undefined)}>Cancelar conteo</Button>
          <Button disabled={close.isPending || counted === 0} onClick={() => void onClose()}>
            {close.isPending ? 'Cerrando…' : withDifference.length > 0 ? `Cerrar y ajustar ${withDifference.length} lotes` : 'Cerrar conteo'}
          </Button>
        </div>
      )}
      {c.adjustments.length > 0 && (
        <Card className="p-0">
          <h3 className="px-5 pt-4 font-semibold">Ajustes generados</h3>
          <Table head={['Lote', 'Movimiento', 'Saldo', 'Frascos', 'Motivo', 'Explicación']}>
            {c.adjustments.map((m) => {
              const line = c.lines.find((l) => l.lotId === m.lotId)
              return (
                <tr key={m.id}>
                  <td className="font-mono text-[13px]">{line?.lotNumber ?? '—'}</td>
                  <td>{m.kind === 'ADJUSTMENT_IN' ? 'Ajuste (+)' : 'Ajuste (−)'}</td>
                  <td>{m.balance === 'QUARANTINE' ? 'Cuarentena' : 'Disponible'}</td>
                  <td className="font-mono tabular-nums">{m.vials}</td>
                  <td>{adjustmentReasonLabel[m.reason ?? ''] ?? m.reason}</td>
                  <td className="text-muted">{m.note}</td>
                </tr>
              )
            })}
          </Table>
        </Card>
      )}
    </div>
  )
}

function LineRow({ institutionId, countId, line, editable }: { institutionId: string; countId: string; line: CountLine; editable: boolean }) {
  const put = useInvPost<Schemas['InvCountLineRequest']>(institutionId, 'PUT')
  const [available, setAvailable] = useState(line.countedAvailable?.toString() ?? '')
  const [quarantined, setQuarantined] = useState(line.countedQuarantined?.toString() ?? '0')
  const d = differenceOf(line)
  const changed = available !== (line.countedAvailable?.toString() ?? '') || quarantined !== (line.countedQuarantined?.toString() ?? '0')

  async function save() {
    try {
      await put.mutateAsync({ resource: `depot/counts/${countId}/lines/${line.lotId}`, body: { countedAvailable: Number(available), countedQuarantined: Number(quarantined) } })
    } catch { /* put.error */ }
  }

  return (
    <tr>
      <td><p className="font-semibold">{line.vaccineName}</p><p className="font-mono text-xs text-muted">{line.lotNumber}</p></td>
      <td className="whitespace-nowrap">{formatDate(line.expiresOn)}</td>
      <td className="font-mono tabular-nums">{line.currentAvailable} / {line.currentQuarantined}</td>
      <td>
        {editable ? (
          <div className="flex gap-2">
            <Input aria-label={`Disponibles contados ${line.lotNumber}`} className="w-20" type="number" min={0} value={available} onChange={(e) => setAvailable(e.target.value)} />
            <Input aria-label={`En cuarentena contados ${line.lotNumber}`} className="w-20" type="number" min={0} value={quarantined} onChange={(e) => setQuarantined(e.target.value)} />
          </div>
        ) : (
          <span className="font-mono tabular-nums">{line.countedAvailable ?? '—'} / {line.countedQuarantined ?? '—'}</span>
        )}
        {put.isError && <p className="mt-1 text-xs text-danger">{put.error.message}</p>}
      </td>
      <td className="font-mono tabular-nums">
        {d === null ? <span className="text-muted">Sin contar</span>
          : d.available === 0 && d.quarantined === 0 ? <Pill tone="good">Cuadra</Pill>
          : <span className="text-danger">{signed(d.available)} / {signed(d.quarantined)}</span>}
        {line.stale && <p className="text-xs text-warning">Recontar</p>}
      </td>
      <td className="text-right">
        {editable && <Button variant="secondary" disabled={available === '' || put.isPending || (!changed && !line.stale)} onClick={() => void save()}>{line.countedAvailable == null ? 'Registrar' : 'Actualizar'}</Button>}
      </td>
    </tr>
  )
}

const signed = (n: number) => (n > 0 ? `+${n}` : `${n}`)
