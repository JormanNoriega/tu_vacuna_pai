import type { Schemas } from '../../api/client'
import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Field, Input, Select, Table } from '../../components/ui'
import { useOperationId } from '../../components/useOperationId'
import { formatDate, formatDateTime } from '../../lib/dates'
import { useInvPost, useLots, usePendingClinicalLots } from './api'
import type { PendingClinicalLot } from './types'

export function ClinicalLotsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const pending = usePendingClinicalLots(institutionId)
  const [resolving, setResolving] = useState<PendingClinicalLot | null>(null)
  if (pending.isError) return <ErrorBanner message={`No se pudieron consultar los lotes declarados: ${pending.error.message}`} onRetry={() => void pending.refetch()} />
  return (
    <>
      <Card className="p-0">
        <p className="px-4 pt-4 text-sm text-muted">Lotes declarados desde la app móvil que no coinciden con un lote del inventario. No representan stock ni reserva.</p>
        <Table head={['Declarado', 'Vacuna', 'Lote declarado', 'Laboratorio', 'Vence', '']}>
          {pending.data?.map((p) => (
            <tr key={p.id}>
              <td className="whitespace-nowrap px-3 py-2">{formatDateTime(p.declaredAt)}</td>
              <td className="px-3 py-2">{p.vaccineName}</td>
              <td className="px-3 py-2 font-mono text-[13px] font-medium">{p.lotNumber}</td>
              <td className="px-3 py-2">{p.manufacturer}</td>
              <td className="px-3 py-2">{formatDate(p.expiresOn)}</td>
              <td className="px-3 py-2 text-right">{canWrite && <Button variant="secondary" onClick={() => setResolving(p)}>Asociar a lote</Button>}</td>
            </tr>
          ))}
        </Table>
        {pending.isPending && <EmptyState>Cargando…</EmptyState>}
        {pending.data?.length === 0 && <EmptyState>No hay lotes declarados pendientes.</EmptyState>}
      </Card>
      <Dialog open={resolving !== null} onClose={() => setResolving(null)} title={`Asociar lote declarado ${resolving?.lotNumber ?? ''}`}>
        {resolving && <ResolveForm institutionId={institutionId} declaration={resolving} onClose={() => setResolving(null)} />}
      </Dialog>
    </>
  )
}

function ResolveForm({ institutionId, declaration, onClose }: { institutionId: string; declaration: PendingClinicalLot; onClose: () => void }) {
  const lots = useLots(institutionId)
  const put = useInvPost<Schemas['InvResolveClinicalLotRequest']>(institutionId, 'PUT')
  const operationId = useOperationId()
  const [lotId, setLotId] = useState('')
  const [reason, setReason] = useState('')
  const candidates = (lots.data ?? []).filter((l) => l.vaccineId === declaration.vaccineId)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await put.mutateAsync({
        resource: `clinical-lots/${encodeURIComponent(declaration.id)}/resolution`,
        body: { operationId: operationId.current, lotId, reason: reason.trim() },
      })
      onClose()
    } catch { /* put.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">{declaration.vaccineName} · declarado como “{declaration.lotNumber}” ({declaration.manufacturer}).</p>
      <Field label="Lote del inventario *">
        <Select required value={lotId} onChange={(e) => setLotId(e.target.value)} disabled={lots.isPending}>
          <option value="" disabled>{lots.isPending ? 'Cargando…' : candidates.length ? 'Selecciona…' : 'No hay lotes de esta vacuna'}</option>
          {candidates.map((l) => <option key={l.id} value={l.id}>{l.lotNumber} · {l.manufacturer} · vence {formatDate(l.expiresOn)}</option>)}
        </Select>
      </Field>
      <Field label="Motivo *"><Input required maxLength={1000} value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
      {put.isError && <ErrorBanner message={put.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={put.isPending || !lotId}>Asociar</Button>
      </div>
    </form>
  )
}
