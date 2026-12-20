import type { Schemas } from '../../api/client'
import { useState, type FormEvent } from 'react'
import { Link } from 'react-router-dom'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Field, Input, Select, Table } from '../../components/ui'
import { useCustodyEvents, useInvPost } from './api'
import { custodyEventStatusLabel, type CustodyEvent } from './types'

export function CustodyEventsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const events = useCustodyEvents(institutionId)
  const [confirming, setConfirming] = useState<CustodyEvent | null>(null)
  if (events.isError) return <ErrorBanner message={`No se pudieron consultar las novedades: ${events.error.message}`} onRetry={() => void events.refetch()} />
  return (
    <>
      <Card className="p-0">
        <Table head={['Vacuna / lote', 'Frascos', 'Estado', 'Reporte', 'Confirmación', '']}>
          {events.data?.map((e) => (
            <tr key={e.id}>
              <td className="px-3 py-2"><p>{e.vaccineName}</p><p className="font-mono text-xs text-muted">{e.lotNumber}</p></td>
              <td className="px-3 py-2 tabular-nums">{e.vialCount}</td>
              <td className="px-3 py-2">{custodyEventStatusLabel[e.status] ?? e.status}</td>
              <td className="px-3 py-2 text-muted">{e.reportNote ?? '—'}</td>
              <td className="px-3 py-2 text-muted">{e.confirmationNote ?? '—'}</td>
              <td className="space-x-3 whitespace-nowrap px-3 py-2 text-right">
                <Link className="text-sm font-medium text-primary hover:underline" to={`/entregas/${e.assignmentId}`}>Entrega</Link>
                {canWrite && e.status === 'RETURN_PENDING' && <Button variant="secondary" onClick={() => setConfirming(e)}>Confirmar devolución</Button>}
              </td>
            </tr>
          ))}
        </Table>
        {events.isPending && <EmptyState>Cargando…</EmptyState>}
        {events.data?.length === 0 && <EmptyState>No hay devoluciones ni novedades.</EmptyState>}
      </Card>
      <Dialog open={confirming !== null} onClose={() => setConfirming(null)} title="Confirmar devolución">
        {confirming && <ConfirmForm institutionId={institutionId} event={confirming} onClose={() => setConfirming(null)} />}
      </Dialog>
    </>
  )
}

function ConfirmForm({ institutionId, event, onClose }: { institutionId: string; event: CustodyEvent; onClose: () => void }) {
  const post = useInvPost<Schemas['InvConfirmCustodyEventRequest']>(institutionId)
  const [disposition, setDisposition] = useState('AVAILABLE')
  const [note, setNote] = useState('')
  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({ resource: `custody-events/${encodeURIComponent(event.id)}/confirm`, body: { disposition, note: note.trim() } })
      onClose()
    } catch { /* post.error */ }
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">{event.vialCount} frascos de {event.vaccineName} · {event.lotNumber}. Confirma solo tras verificar físicamente.</p>
      <Field label="Destino *">
        <Select value={disposition} onChange={(e) => setDisposition(e.target.value)}>
          <option value="AVAILABLE">Disponible en depósito</option>
          <option value="QUARANTINE">Cuarentena</option>
        </Select>
      </Field>
      <Field label="Nota *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>Confirmar</Button>
      </div>
    </form>
  )
}
