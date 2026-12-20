import { useMemo, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { Plus, Printer, Trash2 } from 'lucide-react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Field, Input, Select, Table, TableFooter, Toolbar } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDate, formatDateTime, toInputDate } from '../../../lib/dates'
import { useCampaigns, useDeliveryActs, useDepotLots, useInvPost } from '../api'
import { useVaccinators } from '../useVaccinators'

/** Actas de entrega: varios lotes a un vacunador en un mismo acto (todo o nada). */
export function DeliveryActsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const acts = useDeliveryActs(institutionId)
  const [creating, setCreating] = useState(false)
  return (
    <div className="space-y-4">
      <Card className="p-0">
        <Toolbar>
          <p className="text-sm text-muted">Cada lote del acta es una entrega: el vacunador la recibe, y reporta sus diferencias, lote por lote.</p>
          <div className="flex-1" />
          {canWrite && <Button onClick={() => setCreating(true)}><Plus size={16} aria-hidden /> Nueva acta</Button>}
        </Toolbar>
        {acts.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudieron consultar las actas: ${acts.error.message}`} onRetry={() => void acts.refetch()} /></div>
        ) : (
          <Table head={['N.º', 'Fecha de entrega', 'Vacunador', 'Jornada', 'Frascos', 'Registró', '']}>
            {(acts.data ?? []).map((a) => (
              <tr key={a.id}>
                <td className="font-mono">{a.number}</td>
                <td className="whitespace-nowrap">{formatDateTime(a.deliveredAt)}</td>
                <td className="font-medium">{a.vaccinatorName}</td>
                <td className="text-muted">{a.campaignName ?? '—'}</td>
                <td className="font-mono">{a.totalVials}</td>
                <td className="text-muted">{a.recordedByName}</td>
                <td className="text-right">
                  <Link to={`/actas/${a.id}/imprimir`} target="_blank" rel="noopener"
                    className="inline-flex items-center gap-1 text-sm font-medium text-primary hover:underline">
                    <Printer size={14} aria-hidden /> Imprimir
                  </Link>
                </td>
              </tr>
            ))}
          </Table>
        )}
        {acts.isPending && <EmptyState>Cargando actas…</EmptyState>}
        {!acts.isPending && !acts.isError && (acts.data ?? []).length === 0 && <EmptyState>Aún no hay actas de entrega.</EmptyState>}
        <TableFooter>Mostrando las {acts.data?.length ?? 0} actas más recientes</TableFooter>
      </Card>
      <Dialog open={creating} onClose={() => setCreating(false)} title="Nueva acta de entrega">
        {creating && <DeliveryActForm institutionId={institutionId} onClose={() => setCreating(false)} />}
      </Dialog>
    </div>
  )
}

type Line = { key: string; lotId: string; vials: string }

function DeliveryActForm({ institutionId, onClose }: { institutionId: string; onClose: () => void }) {
  const lots = useDepotLots(institutionId)
  const campaigns = useCampaigns(institutionId)
  const { active: vaccinators, query: vacQuery } = useVaccinators(institutionId)
  const post = useInvPost<Schemas['InvDeliveryActRequest']>(institutionId)
  const id = useOperationId()
  const today = toInputDate(new Date())
  const [header, setHeader] = useState({ vaccinatorId: '', campaignId: '', deliveredOn: today, note: '' })
  const [lines, setLines] = useState<Line[]>([{ key: crypto.randomUUID(), lotId: '', vials: '' }])
  const [done, setDone] = useState<string | null>(null)

  // Primero vence, primero sale: el orden sugiere el lote que vence antes.
  const available = useMemo(() => (lots.data ?? [])
    .filter((l) => l.availableVials > 0 && l.expiryLevel !== 'EXPIRED')
    .sort((a, b) => a.expiresOn.localeCompare(b.expiresOn) || a.vaccineName.localeCompare(b.vaccineName, 'es')), [lots.data])
  const chosen = new Set(lines.map((l) => l.lotId).filter(Boolean))
  const setLine = (key: string, patch: Partial<Line>) => setLines((ls) => ls.map((l) => (l.key === key ? { ...l, ...patch } : l)))

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      const act = await post.mutateAsync({
        resource: 'delivery-acts',
        body: {
          id: id.current, vaccinatorId: header.vaccinatorId, campaignId: header.campaignId || null,
          deliveredAt: new Date(`${header.deliveredOn}T12:00:00`).toISOString(), note: header.note.trim(),
          lines: lines.map((l) => ({ lotId: l.lotId, vials: Number(l.vials) })),
        },
      }) as { id: string; number: number }
      setDone(act.id)
    } catch { /* post.error */ }
  }

  if (done) {
    return (
      <div className="space-y-4">
        <p className="text-sm">Acta registrada. Los frascos salieron del depósito y quedan en tránsito hasta que el vacunador confirme la recepción de cada lote.</p>
        <div className="flex justify-end gap-2">
          <Link to={`/actas/${done}/imprimir`} target="_blank" rel="noopener"
            className="inline-flex h-10 items-center gap-2 rounded-lg border border-line px-4 text-sm font-medium text-primary hover:bg-subtle">
            <Printer size={16} aria-hidden /> Imprimir acta
          </Link>
          <Button onClick={onClose}>Cerrar</Button>
        </div>
      </div>
    )
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <Field label="Vacunador *">
        <Select required value={header.vaccinatorId} onChange={(e) => setHeader((h) => ({ ...h, vaccinatorId: e.target.value }))} disabled={vacQuery.isPending}>
          <option value="" disabled>Selecciona…</option>
          {vaccinators.map((v) => <option key={v.id} value={v.id}>{v.fullName}</option>)}
        </Select>
      </Field>
      <Field label="Jornada (opcional)">
        <Select value={header.campaignId} onChange={(e) => setHeader((h) => ({ ...h, campaignId: e.target.value }))}>
          <option value="">Sin jornada</option>
          {(campaigns.data ?? []).filter((c) => c.status === 'ACTIVE').map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </Select>
      </Field>
      <Field label="Fecha de entrega *">
        <Input required type="date" max={today} value={header.deliveredOn} onChange={(e) => setHeader((h) => ({ ...h, deliveredOn: e.target.value }))} />
      </Field>
      <Field label="Observación *">
        <Input required maxLength={1000} value={header.note} onChange={(e) => setHeader((h) => ({ ...h, note: e.target.value }))} placeholder="Ej.: salida para jornada rural" />
      </Field>

      <div className="space-y-2 sm:col-span-2">
        <p className="text-sm font-semibold text-ink">Lotes</p>
        {lines.map((line) => {
          const lot = available.find((l) => l.id === line.lotId)
          return (
            <div key={line.key} className="grid gap-2 sm:grid-cols-[1fr_8rem_auto] sm:items-end">
              <Field label="Lote *">
                <Select required value={line.lotId} onChange={(e) => setLine(line.key, { lotId: e.target.value })} disabled={lots.isPending}>
                  <option value="" disabled>{lots.isPending ? 'Cargando…' : 'Selecciona…'}</option>
                  {available.filter((l) => l.id === line.lotId || !chosen.has(l.id)).map((l) => (
                    <option key={l.id} value={l.id}>{l.vaccineName} · {l.lotNumber} · vence {formatDate(l.expiresOn)} · {l.availableVials} frascos</option>
                  ))}
                </Select>
              </Field>
              <Field label={`Frascos *${lot ? ` (máx. ${lot.availableVials})` : ''}`}>
                <Input required type="number" min={1} max={lot?.availableVials} value={line.vials} onChange={(e) => setLine(line.key, { vials: e.target.value })} />
              </Field>
              <Button variant="secondary" aria-label="Quitar lote" disabled={lines.length === 1}
                onClick={() => setLines((ls) => ls.filter((l) => l.key !== line.key))}><Trash2 size={16} aria-hidden /></Button>
            </div>
          )
        })}
        <Button variant="secondary" disabled={lines.length >= 30 || chosen.size >= available.length}
          onClick={() => setLines((ls) => [...ls, { key: crypto.randomUUID(), lotId: '', vials: '' }])}>
          <Plus size={16} aria-hidden /> Agregar lote
        </Button>
      </div>

      <div className="sm:col-span-2">
        {(vacQuery.isError || campaigns.isError || lots.isError) && <p className="text-sm text-danger">No se pudieron cargar vacunadores, jornadas o lotes.</p>}
        {post.isError && <ErrorBanner message={post.error.message} />}
      </div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Registrando…' : 'Registrar acta'}</Button>
      </div>
    </form>
  )
}
