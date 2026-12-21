import type { Schemas } from '../../../api/client'
import { useState, type FormEvent } from 'react'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, CardHeader, ErrorBanner, Field, Input, Table } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useInvPost, useQuarantinedReturns } from '../api'
import type { QuarantinedReturn } from '../types'

/**
 * Devoluciones confirmadas en cuarentena y frascos que un vacunador reportó en cuarentena en campo,
 * que aún no suman al saldo en cuarentena del depósito. Se incorporan una a una, de forma explícita (no hay migración por suposición).
 */
export function QuarantinedReturns({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const items = useQuarantinedReturns(institutionId)
  const [selected, setSelected] = useState<QuarantinedReturn | null>(null)
  if (items.isError) return <ErrorBanner message={`No se pudieron consultar los frascos en cuarentena: ${items.error.message}`} onRetry={() => void items.refetch()} />
  if (!items.data || items.data.length === 0) return null
  return (
    <Card className="p-0">
      <CardHeader title="En cuarentena, sin recibir en el depósito"
        description="Devoluciones no aptas y frascos que un vacunador puso en cuarentena. Todavía no figuran en el saldo en cuarentena del depósito." />
      <Table head={['Registrada', 'Origen', 'Vacuna / lote', 'Vence', 'Frascos', 'Nota', '']}>
        {items.data.map((r) => (
          <tr key={r.eventId}>
            <td className="whitespace-nowrap">{formatDateTime(r.confirmedAt)}</td>
            <td>{r.origin === 'FIELD' ? 'Reportada en campo' : 'Devolución'}</td>
            <td><p>{r.vaccineName}</p><p className="font-mono text-xs text-muted">{r.lotNumber}</p></td>
            <td className="whitespace-nowrap">{formatDate(r.expiresOn)}</td>
            <td className="font-mono tabular-nums">{r.vials}</td>
            <td className="text-muted">{r.confirmationNote}</td>
            <td className="text-right">{canWrite && <Button variant="secondary" onClick={() => setSelected(r)}>Recibir</Button>}</td>
          </tr>
        ))}
      </Table>
      <Dialog open={selected !== null} onClose={() => setSelected(null)} title="Recibir en cuarentena">
        {selected && <IncorporateForm institutionId={institutionId} item={selected} onClose={() => setSelected(null)} />}
      </Dialog>
    </Card>
  )
}

function IncorporateForm({ institutionId, item, onClose }: { institutionId: string; item: QuarantinedReturn; onClose: () => void }) {
  const post = useInvPost<Schemas['InvQuarantinedReturnRequest']>(institutionId)
  const id = useOperationId()
  const [note, setNote] = useState('')

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({ resource: 'depot/quarantined-returns', body: { id: id.current, custodyEventId: item.eventId, note: note.trim() } })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">
        {item.vials} frascos de {item.vaccineName} (lote <span className="font-mono">{item.lotNumber}</span>) pasan al saldo en cuarentena.
        Desde allí se liberan con soporte o se dan de baja.
      </p>
      <Field label="Observación *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} placeholder="Dónde quedan almacenados y quién los recibe" /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Registrando…' : 'Recibir'}</Button>
      </div>
    </form>
  )
}
