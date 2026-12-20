import type { Schemas } from '../../api/client'
import { useMemo, useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table, TableFooter, Toolbar } from '../../components/ui'
import { useOperationId } from '../../components/useOperationId'
import { formatDate, formatDateTime, toInputDate } from '../../lib/dates'
import { useAssignments, useCampaigns, useInvPost, useLots } from './api'
import { assignmentStatusLabel } from './types'
import { useVaccinators } from './useVaccinators'

export function AssignmentsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const assignments = useAssignments(institutionId)
  const { nameOf } = useVaccinators(institutionId)
  const [status, setStatus] = useState('')
  const [creating, setCreating] = useState(false)

  const rows = useMemo(
    () => [...(assignments.data ?? [])].filter((a) => !status || a.status === status).sort((a, b) => b.dispatchedAt.localeCompare(a.dispatchedAt)),
    [assignments.data, status],
  )

  return (
    <div className="space-y-4">
      <Card className="p-0">
        <Toolbar>
          <Select value={status} onChange={(e) => setStatus(e.target.value)} aria-label="Estado">
            <option value="">Todos los estados</option>
            {Object.entries(assignmentStatusLabel).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </Select>
          <div className="flex-1" />
          {canWrite && <Button onClick={() => setCreating(true)}>Nueva entrega</Button>}
        </Toolbar>
      {assignments.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudieron consultar las entregas: ${assignments.error.message}`} onRetry={() => void assignments.refetch()} /></div>
      ) : (
        <>
          <Table head={['Despachada', 'Vacunador', 'Vacuna / lote', 'Jornada', 'Enviados', 'Recibidos', 'Resueltos', 'Estado', '']}>
            {rows.map((a) => (
              <tr key={a.id}>
                <td className="whitespace-nowrap px-3 py-2">{formatDateTime(a.dispatchedAt)}</td>
                <td className="px-3 py-2 font-semibold">{nameOf(a.vaccinatorId)}</td>
                <td className="px-3 py-2">
                  <p>{a.vaccineName}</p>
                  <p className="font-mono text-xs text-muted">{a.lotNumber}</p>
                </td>
                <td className="px-3 py-2">{a.campaignName ?? '—'}</td>
                <td className="px-3 py-2 tabular-nums">{a.vialCount}</td>
                <td className="px-3 py-2 tabular-nums">{a.receivedVials}</td>
                <td className="px-3 py-2 tabular-nums">{a.resolvedVials}</td>
                <td className="px-3 py-2"><StatusBadge status={a.status} label={assignmentStatusLabel[a.status]} /></td>
                <td className="px-3 py-2 text-right"><Link className="text-sm font-medium text-primary hover:underline" to={`/entregas/${a.id}`}>Detalle</Link></td>
              </tr>
            ))}
          </Table>
          {assignments.isPending && <EmptyState>Cargando entregas…</EmptyState>}
          {!assignments.isPending && rows.length === 0 && <EmptyState>No hay entregas.</EmptyState>}
        </>
      )}
        <TableFooter>Mostrando {rows.length} de {assignments.data?.length ?? 0} entregas</TableFooter>
      </Card>
      <Dialog open={creating} onClose={() => setCreating(false)} title="Nueva entrega a vacunador">
        {creating && <DispatchForm institutionId={institutionId} onClose={() => setCreating(false)} />}
      </Dialog>
    </div>
  )
}

function DispatchForm({ institutionId, onClose }: { institutionId: string; onClose: () => void }) {
  const lots = useLots(institutionId)
  const campaigns = useCampaigns(institutionId)
  const { active: vaccinators, query: vacQuery } = useVaccinators(institutionId)
  const post = useInvPost<Schemas['InvDispatchRequest']>(institutionId)
  const assignmentId = useOperationId()
  const movementId = useOperationId()
  const today = toInputDate(new Date())
  const [form, setForm] = useState({ lotId: '', vaccinatorId: '', campaignId: '', vials: '', occurredAt: today, note: '' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))
  const available = (lots.data ?? []).filter((l) => l.availableVials > 0 && l.expiresOn >= today)
  const lot = available.find((l) => l.id === form.lotId)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: 'assignments',
        body: {
          movementId: movementId.current, assignmentId: assignmentId.current, lotId: form.lotId,
          vaccinatorId: form.vaccinatorId, vials: Number(form.vials),
          occurredAt: new Date(`${form.occurredAt}T12:00:00`).toISOString(), note: form.note.trim(),
          campaignId: form.campaignId || null,
        },
      })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <div className="sm:col-span-2">
        <Field label="Lote *">
          <Select required value={form.lotId} onChange={set('lotId')} disabled={lots.isPending}>
            <option value="" disabled>{lots.isPending ? 'Cargando…' : available.length ? 'Selecciona…' : 'No hay lotes vigentes con frascos'}</option>
            {available.map((l) => <option key={l.id} value={l.id}>{l.vaccineName} · {l.lotNumber} · vence {formatDate(l.expiresOn)} · {l.availableVials} frascos</option>)}
          </Select>
        </Field>
      </div>
      <Field label="Vacunador *">
        <Select required value={form.vaccinatorId} onChange={set('vaccinatorId')} disabled={vacQuery.isPending}>
          <option value="" disabled>Selecciona…</option>
          {vaccinators.map((v) => <option key={v.id} value={v.id}>{v.fullName}</option>)}
        </Select>
      </Field>
      <Field label="Jornada (opcional)">
        <Select value={form.campaignId} onChange={set('campaignId')}>
          <option value="">Sin jornada</option>
          {(campaigns.data ?? []).filter((c) => c.status === 'ACTIVE').map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </Select>
      </Field>
      <Field label={`Frascos *${lot ? ` (máx. ${lot.availableVials})` : ''}`}>
        <Input required type="number" min={1} max={lot?.availableVials} value={form.vials} onChange={set('vials')} />
      </Field>
      <Field label="Fecha *"><Input required type="date" max={today} value={form.occurredAt} onChange={set('occurredAt')} /></Field>
      <div className="sm:col-span-2"><Field label="Nota *"><Input required maxLength={1000} value={form.note} onChange={set('note')} /></Field></div>
      <div className="sm:col-span-2">
        {(vacQuery.isError || campaigns.isError) && <p className="text-sm text-danger">No se pudieron cargar vacunadores o jornadas.</p>}
        {post.isError && <ErrorBanner message={post.error.message} />}
      </div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Registrando…' : 'Registrar entrega'}</Button>
      </div>
    </form>
  )
}
