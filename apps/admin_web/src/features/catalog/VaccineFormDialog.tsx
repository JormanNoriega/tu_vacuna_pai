import { useState, type FormEvent } from 'react'
import { ApiError } from '../../api/client'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { ErrorBanner, Field, Input, Select } from '../../components/ui'
import { PAI_CATEGORY, SPECIAL_CATEGORY, useSaveVaccine, type Vaccine, type VaccineRequest } from './api'

const flags = [
  ['hasLot', 'Lote'],
  ['hasLaboratory', 'Laboratorio'],
  ['hasSyringe', 'Jeringa'],
  ['hasSyringeLot', 'Lote de jeringa'],
  ['hasDiluent', 'Diluyente'],
  ['hasDropper', 'Gotero'],
  ['hasPneumococcalType', 'Tipo neumococo'],
  ['hasVialCount', 'Número de frascos'],
  ['hasObservation', 'Observación'],
] as const

export function VaccineFormDialog({ target, onClose }: { target: Vaccine | 'new' | null; onClose: () => void }) {
  const existing = target && target !== 'new' ? target : undefined
  return (
    <Dialog open={target !== null} onClose={onClose} title={existing ? `Editar ${existing.name}` : 'Nueva vacuna'}>
      {target !== null && <VaccineForm key={existing?.id ?? 'new'} existing={existing} onClose={onClose} />}
    </Dialog>
  )
}

function VaccineForm({ existing, onClose }: { existing?: Vaccine; onClose: () => void }) {
  const save = useSaveVaccine()
  const [form, setForm] = useState<VaccineRequest>(() => ({
    name: existing?.name ?? '',
    code: existing?.code ?? '',
    category: existing?.category === SPECIAL_CATEGORY ? SPECIAL_CATEGORY : PAI_CATEGORY,
    maxDoses: existing?.maxDoses ?? 1,
    minAgeMonths: existing?.minAgeMonths ?? null,
    maxAgeMonths: existing?.maxAgeMonths ?? null,
    ...Object.fromEntries(flags.map(([k]) => [k, existing?.[k] ?? k === 'hasLot'])),
  }))
  const set = <K extends keyof VaccineRequest>(k: K, v: VaccineRequest[K]) => setForm((f) => ({ ...f, [k]: v }))
  const num = (v: string) => (v === '' ? null : Number(v))
  const ageError =
    form.minAgeMonths != null && form.maxAgeMonths != null && form.minAgeMonths > form.maxAgeMonths
      ? 'La edad mínima no puede superar la máxima.'
      : null

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    if (ageError) return
    try {
      await save.mutateAsync({ body: { ...form, name: form.name.trim(), code: form.code.trim() }, existing })
      onClose()
    } catch { /* save.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <Field label="Nombre *"><Input required value={form.name} onChange={(e) => set('name', e.target.value)} /></Field>
      <Field label="Código único *"><Input required value={form.code} disabled={Boolean(existing)} onChange={(e) => set('code', e.target.value)} /></Field>
      <Field label="Categoría">
        <Select value={form.category} onChange={(e) => set('category', e.target.value)}>
          <option value={PAI_CATEGORY}>PAI</option>
          <option value={SPECIAL_CATEGORY}>Especial</option>
        </Select>
      </Field>
      <Field label="Número máximo de dosis *"><Input required type="number" min={1} value={form.maxDoses} onChange={(e) => set('maxDoses', Number(e.target.value))} /></Field>
      <Field label="Edad mínima (meses)"><Input type="number" min={0} value={form.minAgeMonths ?? ''} onChange={(e) => set('minAgeMonths', num(e.target.value))} /></Field>
      <Field label="Edad máxima (meses)"><Input type="number" min={0} value={form.maxAgeMonths ?? ''} onChange={(e) => set('maxAgeMonths', num(e.target.value))} /></Field>
      <fieldset className="sm:col-span-2">
        <legend className="mb-2 text-sm font-medium">Campos que se piden al aplicar</legend>
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
          {flags.map(([k, label]) => (
            <label key={k} className="inline-flex items-center gap-2 text-sm">
              <input type="checkbox" checked={Boolean(form[k])} onChange={(e) => set(k, e.target.checked)} /> {label}
            </label>
          ))}
        </div>
      </fieldset>
      <div className="sm:col-span-2 space-y-2">
        {ageError && <p className="text-sm text-danger">{ageError}</p>}
        {save.isError && <ErrorBanner message={save.error instanceof ApiError && save.error.status === 409 ? 'El catálogo cambió en otra sesión. Recarga e intenta de nuevo.' : save.error.message} />}
      </div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={save.isPending}>{save.isPending ? 'Guardando…' : 'Guardar'}</Button>
      </div>
    </form>
  )
}
