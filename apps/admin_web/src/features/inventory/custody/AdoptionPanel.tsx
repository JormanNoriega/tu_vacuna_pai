import { useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { EmptyState, ErrorBanner, Field, Input, Pill } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useInvPost, usePendingHistorical } from '../api'
import { assignmentStatusLabel, type PendingHistorical } from '../types'

/**
 * Entregas recibidas antes de la custodia consolidada. Cada una se adopta una vez, de forma explícita:
 * el residuo registrado (recibido menos novedades) o una cantidad menor con su explicación. La adopción
 * no se edita; si hay que corregirla se registra un movimiento correctivo desde el libro de custodia.
 */
export function AdoptionPanel({ institutionId, vaccinatorId, canWrite }: {
  institutionId: string
  vaccinatorId: string
  canWrite: boolean
}) {
  const pending = usePendingHistorical(institutionId, vaccinatorId)
  if (pending.isError) return <ErrorBanner message={`No se pudieron consultar las entregas: ${pending.error.message}`} onRetry={() => void pending.refetch()} />
  const rows = pending.data ?? []
  return (
    <div className="space-y-4">
      <p className="text-sm text-muted">
        El residuo es lo registrado (recibido menos devoluciones y novedades), no un conteo físico. Confirma con el
        vacunador cuántos frascos conserva antes de adoptar. La adopción es definitiva y queda a tu nombre.
      </p>
      {rows.map((p) => <PendingRow key={p.assignmentId} institutionId={institutionId} pending={p} canWrite={canWrite} />)}
      {pending.isPending && <EmptyState>Cargando entregas…</EmptyState>}
      {!pending.isPending && rows.length === 0 && <EmptyState>No quedan entregas anteriores por adoptar.</EmptyState>}
    </div>
  )
}

function PendingRow({ institutionId, pending: p, canWrite }: { institutionId: string; pending: PendingHistorical; canWrite: boolean }) {
  const post = useInvPost<Schemas['InvAdoptionRequest']>(institutionId)
  const id = useOperationId()
  const [vials, setVials] = useState(p.residueVials?.toString() ?? '')
  const [note, setNote] = useState('')
  const reviewable = p.residueVials !== null && p.residueVials !== undefined
  const residue = p.residueVials ?? 0
  const less = reviewable && vials !== '' && Number(vials) < residue

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: 'custodies/adoptions',
        body: { id: id.current, assignmentId: p.assignmentId, vials: Number(vials), note: note.trim() || null },
      })
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-3 rounded-lg border border-line p-4">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <p className="font-semibold text-ink">{p.vaccineName} · <span className="font-mono">{p.lotNumber}</span></p>
          <p className="text-xs text-muted">
            Entregada {formatDateTime(p.dispatchedAt)} · vence {formatDate(p.expiresOn)} · {assignmentStatusLabel[p.status] ?? p.status}
          </p>
        </div>
        {reviewable ? <Pill tone="neutral">Residuo registrado: {residue}</Pill> : <Pill tone="critical">Requiere revisión</Pill>}
      </div>
      <dl className="grid grid-cols-3 gap-2 text-sm">
        <div><dt className="text-muted">Despachados</dt><dd className="font-mono">{p.dispatchedVials}</dd></div>
        <div><dt className="text-muted">Recibidos</dt><dd className="font-mono">{p.receivedVials}</dd></div>
        <div><dt className="text-muted">Devoluciones y novedades</dt><dd className="font-mono">{p.declaredVials}</dd></div>
      </dl>
      {!reviewable && (
        <ErrorBanner message={`Los registros de esta entrega no cuadran (${p.reviewReasons.join(', ')}). Resuélvelo desde la conciliación de la entrega antes de adoptarla.`} />
      )}
      {reviewable && canWrite && (
        <div className="grid gap-3 sm:grid-cols-[10rem_1fr_auto] sm:items-end">
          <Field label={`Frascos que conserva (0 a ${residue})`}>
            <Input required type="number" min={0} max={residue} value={vials} onChange={(e) => setVials(e.target.value)} />
          </Field>
          <Field label={less ? 'Explica la diferencia *' : 'Observación'}>
            <Input required={less} maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)}
              placeholder={less ? 'Ej.: conteo con el vacunador el 20/12; 2 frascos usados sin registrar' : ''} />
          </Field>
          <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Adoptando…' : 'Adoptar'}</Button>
        </div>
      )}
      {post.isError && <ErrorBanner message={post.error.message} />}
    </form>
  )
}
