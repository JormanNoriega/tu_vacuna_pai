import type { Schemas } from '../../api/client'
import { useMemo, useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Field, Input, Select, Table } from '../../components/ui'
import { useOperationId } from '../../components/useOperationId'
import { formatDate, toInputDate } from '../../lib/dates'
import { useInstitutionVaccines } from '../catalog/api'
import { useInvPost, useLots } from './api'
import type { Lot } from './types'

export function LotsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const lots = useLots(institutionId)
  const [text, setText] = useState('')
  const [entry, setEntry] = useState<Lot | 'new' | null>(null)
  const today = toInputDate(new Date())

  const rows = useMemo(() => {
    const q = text.trim().toLowerCase()
    return (lots.data ?? [])
      .filter((l) => !q || `${l.vaccineName} ${l.lotNumber} ${l.manufacturer}`.toLowerCase().includes(q))
      .sort((a, b) => a.vaccineName.localeCompare(b.vaccineName, 'es') || a.expiresOn.localeCompare(b.expiresOn))
  }, [lots.data, text])

  return (
    <div className="space-y-4">
      <Card className="flex flex-wrap items-center gap-3">
        <Input type="search" placeholder="Vacuna, lote o laboratorio" value={text} onChange={(e) => setText(e.target.value)} className="w-80" aria-label="Buscar lote" />
        <span className="text-sm text-muted">{rows.length} lotes</span>
        <div className="flex-1" />
        {canWrite && <Button onClick={() => setEntry('new')}>Registrar lote nuevo</Button>}
      </Card>
      {lots.isError ? (
        <ErrorBanner message={`No se pudo consultar el inventario: ${lots.error.message}`} onRetry={() => void lots.refetch()} />
      ) : (
        <Card className="p-0">
          <Table head={['Vacuna', 'Lote', 'Laboratorio', 'Vence', 'Dosis/frasco', 'Frascos en depósito', '']}>
            {rows.map((l) => (
              <tr key={l.id}>
                <td className="px-3 py-2 font-medium">{l.vaccineName}</td>
                <td className="px-3 py-2">{l.lotNumber}</td>
                <td className="px-3 py-2">{l.manufacturer}</td>
                <td className={`px-3 py-2 ${l.expiresOn < today ? 'text-danger' : ''}`}>{formatDate(l.expiresOn)}{l.expiresOn < today && ' (vencido)'}</td>
                <td className="px-3 py-2 tabular-nums">{l.dosesPerVial}</td>
                <td className="px-3 py-2 tabular-nums">{l.availableVials}</td>
                <td className="px-3 py-2 text-right">{canWrite && <Button variant="secondary" onClick={() => setEntry(l)}>Registrar entrada</Button>}</td>
              </tr>
            ))}
          </Table>
          {lots.isPending && <EmptyState>Cargando lotes…</EmptyState>}
          {!lots.isPending && rows.length === 0 && <EmptyState>No hay lotes registrados.</EmptyState>}
        </Card>
      )}
      <Dialog open={entry !== null} onClose={() => setEntry(null)} title={entryTitle(entry)}>
        {entry !== null && <EntryForm institutionId={institutionId} lot={entry === 'new' ? undefined : entry} onClose={() => setEntry(null)} />}
      </Dialog>
    </div>
  )
}

function entryTitle(entry: Lot | 'new' | null): string {
  if (entry === 'new') return 'Registrar lote nuevo con entrada'
  return entry ? `Entrada · ${entry.vaccineName} ${entry.lotNumber}` : ''
}

function EntryForm({ institutionId, lot, onClose }: { institutionId: string; lot?: Lot; onClose: () => void }) {
  const vaccines = useInstitutionVaccines(lot ? undefined : institutionId)
  const post = useInvPost<Schemas['InvEntryRequest'] | Schemas['InvCreateLotWithEntryRequest']>(institutionId)
  const lotId = useOperationId()
  const movementId = useOperationId()
  const [form, setForm] = useState({
    vaccineId: '', manufacturer: '', lotNumber: '', expiresOn: '', dosesPerVial: '1',
    vials: '', occurredAt: toInputDate(new Date()), note: '',
  })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))
  const enabled = (vaccines.data ?? []).filter((v) => v.enabled)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const occurredAt = new Date(`${form.occurredAt}T12:00:00`).toISOString()
    const entry = { movementId: movementId.current, vials: Number(form.vials), occurredAt, note: form.note.trim() }
    try {
      if (lot) {
        await post.mutateAsync({ resource: 'entries', body: { ...entry, lotId: lot.id } })
      } else {
        await post.mutateAsync({
          resource: 'lots-with-entry',
          body: {
            ...entry, id: lotId.current, vaccineId: form.vaccineId, manufacturer: form.manufacturer.trim(),
            lotNumber: form.lotNumber.trim(), expiresOn: form.expiresOn, dosesPerVial: Number(form.dosesPerVial),
          },
        })
      }
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      {!lot && (
        <>
          <Field label="Vacuna *">
            <Select required value={form.vaccineId} onChange={set('vaccineId')} disabled={vaccines.isPending}>
              <option value="" disabled>{vaccines.isPending ? 'Cargando…' : 'Selecciona…'}</option>
              {enabled.map((v) => <option key={v.vaccineId} value={v.vaccineId}>{v.name}</option>)}
            </Select>
          </Field>
          <Field label="Laboratorio *"><Input required maxLength={200} value={form.manufacturer} onChange={set('manufacturer')} /></Field>
          <Field label="Número de lote *"><Input required maxLength={200} value={form.lotNumber} onChange={set('lotNumber')} /></Field>
          <Field label="Fecha de vencimiento *"><Input required type="date" value={form.expiresOn} onChange={set('expiresOn')} /></Field>
          <Field label="Dosis por frasco *"><Input required type="number" min={1} value={form.dosesPerVial} onChange={set('dosesPerVial')} /></Field>
        </>
      )}
      <Field label="Frascos recibidos *"><Input required type="number" min={1} value={form.vials} onChange={set('vials')} /></Field>
      <Field label="Fecha de entrada *"><Input required type="date" max={toInputDate(new Date())} value={form.occurredAt} onChange={set('occurredAt')} /></Field>
      <div className="sm:col-span-2">
        <Field label="Nota / soporte *"><Input required maxLength={1000} value={form.note} onChange={set('note')} placeholder="Remisión, proveedor u observación" /></Field>
      </div>
      <div className="sm:col-span-2">{post.isError && <ErrorBanner message={post.error.message} />}</div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>{post.isPending ? 'Registrando…' : 'Registrar'}</Button>
      </div>
    </form>
  )
}
