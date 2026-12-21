import { useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { EmptyState, ErrorBanner, Field, Input, Select, Table } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDateTime } from '../../../lib/dates'
import { useCustodyAdoptions, useCustodyMovements, useInvPost } from '../api'
import { custodyMovementLabel, vialCode, type Custody, type CustodyAdoption } from '../types'

/** Libro de una custodia con su saldo corrido, y las adopciones históricas con su corrección. */
export function CustodyKardex({ institutionId, custody, canWrite }: { institutionId: string; custody: Custody; canWrite: boolean }) {
  const movements = useCustodyMovements(institutionId, custody.id)
  const adoptions = useCustodyAdoptions(institutionId, custody.id)
  const [correcting, setCorrecting] = useState<CustodyAdoption | null>(null)
  if (movements.isError) return <ErrorBanner message={`No se pudo consultar el libro: ${movements.error.message}`} onRetry={() => void movements.refetch()} />
  const rows = movements.data ?? []
  const last = rows.at(-1)
  return (
    <div className="space-y-4">
      <p className="text-sm text-muted">
        {custody.vaccinatorName} · {custody.vaccineName} · lote <span className="font-mono">{custody.lotNumber}</span>
        {!custody.complete && <> · <strong className="text-warning">incompleta</strong> ({custody.unadoptedAssignments} entregas sin adoptar)</>}
      </p>
      {last && last.balanceAfter !== custody.heldVials && (
        <ErrorBanner message="El saldo corrido no coincide con el saldo de la custodia. Actualiza la vista; si persiste, repórtalo." />
      )}
      <Table head={['Registrado', 'Movimiento', 'Frascos', 'Saldo', 'Por', 'Detalle']}>
        {rows.map((m) => (
          <tr key={m.id}>
            <td className="whitespace-nowrap">{formatDateTime(m.recordedAt)}</td>
            <td>{custodyMovementLabel[m.kind] ?? m.kind}{m.liquidationNumber != null && ` N.º ${m.liquidationNumber}`}</td>
            <td className={`font-mono tabular-nums ${m.signedVials < 0 ? 'text-danger' : 'text-primary'}`}>{m.signedVials > 0 ? '+' : '−'}{Math.abs(m.signedVials)}</td>
            <td className="font-mono tabular-nums">{m.balanceAfter}</td>
            <td className="text-muted">{m.recordedByName}</td>
            <td className="text-muted">
              {m.vialNumber != null && <span className="font-mono">{vialCode(m.vialNumber)}</span>}
              {m.vialNumber != null && m.note && ' · '}
              {m.note}
            </td>
          </tr>
        ))}
      </Table>
      {movements.isPending && <EmptyState>Cargando libro…</EmptyState>}
      {!movements.isPending && rows.length === 0 && <EmptyState>La custodia aún no tiene movimientos.</EmptyState>}

      {(adoptions.data ?? []).length > 0 && (
        <section className="space-y-2">
          <h3 className="text-sm font-semibold text-ink">Adopciones de entregas anteriores</h3>
          <Table head={['Adoptada', 'Residuo registrado', 'Adoptado', 'Neto con correcciones', 'Observación', '']}>
            {(adoptions.data ?? []).map((a) => (
              <tr key={a.id}>
                <td className="whitespace-nowrap">{formatDateTime(a.adoptedAt)}</td>
                <td className="font-mono">{a.residueVials}</td>
                <td className="font-mono">{a.adoptedVials}</td>
                <td className="font-mono">{a.netAdoptedVials}</td>
                <td className="text-muted">{a.note ?? '—'}</td>
                <td>{canWrite && <Button variant="secondary" onClick={() => setCorrecting(a)}>Corregir</Button>}</td>
              </tr>
            ))}
          </Table>
          {correcting && <CorrectionForm institutionId={institutionId} adoption={correcting} held={custody.heldVials} onDone={() => setCorrecting(null)} />}
        </section>
      )}
    </div>
  )
}

/** La adopción no se edita: la corrección es un movimiento nuevo con su motivo. */
function CorrectionForm({ institutionId, adoption, held, onDone }: { institutionId: string; adoption: CustodyAdoption; held: number; onDone: () => void }) {
  const post = useInvPost<Schemas['InvAdoptionCorrectionRequest']>(institutionId)
  const id = useOperationId()
  const [direction, setDirection] = useState<'IN' | 'OUT'>('OUT')
  const [vials, setVials] = useState('')
  const [note, setNote] = useState('')
  const max = direction === 'IN' ? adoption.residueVials - adoption.netAdoptedVials : Math.min(adoption.netAdoptedVials, held)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: `custodies/adoptions/${adoption.id}/corrections`,
        body: { id: id.current, direction, vials: Number(vials), note: note.trim() },
      })
      onDone()
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-3 rounded-lg border border-line p-4 sm:grid-cols-2">
      <Field label="Corrección">
        <Select value={direction} onChange={(e) => setDirection(e.target.value as 'IN' | 'OUT')}>
          <option value="OUT">Restar frascos adoptados de más</option>
          <option value="IN">Sumar frascos adoptados de menos</option>
        </Select>
      </Field>
      <Field label={`Frascos (máx. ${Math.max(max, 0)})`}>
        <Input required type="number" min={1} max={Math.max(max, 1)} value={vials} onChange={(e) => setVials(e.target.value)} />
      </Field>
      <div className="sm:col-span-2">
        <Field label="Motivo *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      </div>
      <div className="sm:col-span-2">{post.isError && <ErrorBanner message={post.error.message} />}</div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onDone}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending || max <= 0}>{post.isPending ? 'Registrando…' : 'Registrar corrección'}</Button>
      </div>
    </form>
  )
}
