import type { Schemas } from '../../../api/client'
import { useState, type FormEvent, type ReactNode } from 'react'
import { Button } from '../../../components/Button'
import { ErrorBanner, Field, Input, Select } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { toInputDate } from '../../../lib/dates'
import { useInvPost } from '../api'
import { quarantineReasonLabel, writeOffReasonLabel, type DepotLot } from '../types'

/** Fecha local elegida → instante a mediodía, para no cambiar de día por la zona horaria. */
const atNoon = (day: string) => new Date(`${day}T12:00:00`).toISOString()

function Actions({ pending, onClose, label }: { pending: boolean; onClose: () => void; label: string }) {
  return (
    <div className="flex justify-end gap-2 sm:col-span-2">
      <Button variant="secondary" onClick={onClose}>Cancelar</Button>
      <Button type="submit" disabled={pending}>{pending ? 'Registrando…' : label}</Button>
    </div>
  )
}

function LotHeader({ lot }: { lot: DepotLot }) {
  return (
    <p className="text-sm text-muted sm:col-span-2">
      {lot.vaccineName} · lote <span className="font-mono">{lot.lotNumber}</span> · disponibles{' '}
      <strong className="text-ink">{lot.availableVials}</strong> · en cuarentena{' '}
      <strong className="text-ink">{lot.quarantinedVials}</strong>
    </p>
  )
}

function Form({ onSubmit, children }: { onSubmit: (e: FormEvent) => void; children: ReactNode }) {
  return <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">{children}</form>
}

/** Baja del depósito, desde el saldo disponible o desde cuarentena. */
export function WriteOffForm({ institutionId, lot, onClose }: { institutionId: string; lot: DepotLot; onClose: () => void }) {
  const post = useInvPost<Schemas['InvWriteOffRequest']>(institutionId)
  const id = useOperationId()
  const expired = lot.expiryLevel === 'EXPIRED'
  const [form, setForm] = useState({
    balance: lot.availableVials > 0 ? 'AVAILABLE' : 'QUARANTINE',
    vials: '', reason: expired ? 'EXPIRED' : 'BROKEN', note: '', evidence: '', day: toInputDate(new Date()),
  })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))
  const max = form.balance === 'AVAILABLE' ? lot.availableVials : lot.quarantinedVials

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: 'depot/write-offs',
        body: {
          id: id.current, lotId: lot.id, balance: form.balance as 'AVAILABLE' | 'QUARANTINE',
          vials: Number(form.vials), reason: form.reason as Schemas['InvWriteOffRequest']['reason'],
          note: form.note.trim(), evidence: form.evidence.trim() || null, occurredAt: atNoon(form.day),
        },
      })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <Form onSubmit={onSubmit}>
      <LotHeader lot={lot} />
      <Field label="Saldo del que sale *">
        <Select value={form.balance} onChange={set('balance')}>
          <option value="AVAILABLE" disabled={lot.availableVials === 0}>Disponible</option>
          <option value="QUARANTINE" disabled={lot.quarantinedVials === 0}>Cuarentena</option>
        </Select>
      </Field>
      <Field label={`Frascos * (máx. ${max})`}><Input required type="number" min={1} max={max} value={form.vials} onChange={set('vials')} /></Field>
      <Field label="Motivo *">
        <Select value={form.reason} onChange={set('reason')}>
          {Object.entries(writeOffReasonLabel).map(([v, l]) => (
            <option key={v} value={v} disabled={v === 'EXPIRED' && !expired}>{l}{v === 'EXPIRED' && !expired ? ' (el lote no ha vencido)' : ''}</option>
          ))}
        </Select>
      </Field>
      <Field label="Fecha *"><Input required type="date" max={toInputDate(new Date())} value={form.day} onChange={set('day')} /></Field>
      <div className="sm:col-span-2"><Field label="Observación *"><Input required maxLength={1000} value={form.note} onChange={set('note')} placeholder="Qué pasó y quién lo verificó" /></Field></div>
      <div className="sm:col-span-2"><Field label="Acta o soporte"><Input maxLength={500} value={form.evidence} onChange={set('evidence')} placeholder="Número de acta de baja (opcional)" /></Field></div>
      <div className="sm:col-span-2">{post.isError && <ErrorBanner message={post.error.message} />}</div>
      <Actions pending={post.isPending} onClose={onClose} label="Dar de baja" />
    </Form>
  )
}

/** Retiene frascos disponibles: no se pueden entregar hasta liberarlos o darlos de baja. */
export function QuarantineForm({ institutionId, lot, onClose }: { institutionId: string; lot: DepotLot; onClose: () => void }) {
  const post = useInvPost<Schemas['InvQuarantineRequest']>(institutionId)
  const id = useOperationId()
  const [form, setForm] = useState({ vials: '', reason: 'COLD_CHAIN', note: '', day: toInputDate(new Date()) })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: 'depot/quarantines',
        body: {
          id: id.current, lotId: lot.id, vials: Number(form.vials),
          reason: form.reason as Schemas['InvQuarantineRequest']['reason'], note: form.note.trim(), occurredAt: atNoon(form.day),
        },
      })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <Form onSubmit={onSubmit}>
      <LotHeader lot={lot} />
      <Field label={`Frascos * (máx. ${lot.availableVials})`}><Input required type="number" min={1} max={lot.availableVials} value={form.vials} onChange={set('vials')} /></Field>
      <Field label="Motivo *">
        <Select value={form.reason} onChange={set('reason')}>
          {Object.entries(quarantineReasonLabel).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
        </Select>
      </Field>
      <Field label="Fecha *"><Input required type="date" max={toInputDate(new Date())} value={form.day} onChange={set('day')} /></Field>
      <div className="sm:col-span-2"><Field label="Observación *"><Input required maxLength={1000} value={form.note} onChange={set('note')} placeholder="Qué se observó" /></Field></div>
      <div className="sm:col-span-2">{post.isError && <ErrorBanner message={post.error.message} />}</div>
      <Actions pending={post.isPending} onClose={onClose} label="Pasar a cuarentena" />
    </Form>
  )
}

/** Devuelve frascos de cuarentena al saldo disponible con su soporte técnico. */
export function ReleaseForm({ institutionId, lot, onClose }: { institutionId: string; lot: DepotLot; onClose: () => void }) {
  const post = useInvPost<Schemas['InvReleaseRequest']>(institutionId)
  const id = useOperationId()
  const [form, setForm] = useState({ vials: '', evidence: '', note: '', day: toInputDate(new Date()) })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({
        resource: 'depot/quarantine-releases',
        body: { id: id.current, lotId: lot.id, vials: Number(form.vials), evidence: form.evidence.trim(), note: form.note.trim(), occurredAt: atNoon(form.day) },
      })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <Form onSubmit={onSubmit}>
      <LotHeader lot={lot} />
      <Field label={`Frascos * (máx. ${lot.quarantinedVials})`}><Input required type="number" min={1} max={lot.quarantinedVials} value={form.vials} onChange={set('vials')} /></Field>
      <Field label="Fecha *"><Input required type="date" max={toInputDate(new Date())} value={form.day} onChange={set('day')} /></Field>
      <div className="sm:col-span-2"><Field label="Soporte *"><Input required maxLength={500} value={form.evidence} onChange={set('evidence')} placeholder="Concepto técnico, oficio o registro de temperatura" /></Field></div>
      <div className="sm:col-span-2"><Field label="Observación *"><Input required maxLength={1000} value={form.note} onChange={set('note')} /></Field></div>
      <div className="sm:col-span-2">{post.isError && <ErrorBanner message={post.error.message} />}</div>
      <Actions pending={post.isPending} onClose={onClose} label="Liberar" />
    </Form>
  )
}
