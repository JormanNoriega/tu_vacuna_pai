import type { Schemas } from '../../../api/client'
import { useMemo, useState, type FormEvent } from 'react'
import { Plus, Trash2 } from 'lucide-react'
import { Button } from '../../../components/Button'
import { ErrorBanner, Field, Input, Select } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { toInputDate } from '../../../lib/dates'
import { storageText, useInstitutionVaccines, useStorageConditions } from '../../catalog/api'
import { useInvPost } from '../api'
import { intakeSourceLabel, type DepotLot, type Intake } from '../types'

interface Line {
  key: string
  movementId: string
  lotChoice: string // id de lote existente o 'new'
  newLotId: string
  vaccineId: string
  manufacturer: string
  lotNumber: string
  expiresOn: string
  dosesPerVial: string
  vials: string
}

const emptyLine = (): Line => ({
  key: crypto.randomUUID(), movementId: crypto.randomUUID(), lotChoice: '', newLotId: crypto.randomUUID(),
  vaccineId: '', manufacturer: '', lotNumber: '', expiresOn: '', dosesPerVial: '1', vials: '',
})

/**
 * Ingreso documentado: un documento con procedencia y varias líneas que se confirma
 * completo o no se confirma. Los UUID se fijan al abrir el formulario para que un
 * reintento no duplique el ingreso.
 */
export function IntakeForm({ institutionId, lots, onDone, onClose }: {
  institutionId: string
  lots: DepotLot[]
  onDone: (intake: Intake) => void
  onClose: () => void
}) {
  const vaccines = useInstitutionVaccines(institutionId)
  const storage = useStorageConditions()
  const post = useInvPost<Schemas['InvIntakeRequest']>(institutionId)
  const intakeId = useOperationId()
  const [header, setHeader] = useState({
    source: 'SECRETARIA_SALUD', supplier: '', documentNumber: '', day: toInputDate(new Date()),
    time: new Date().toTimeString().slice(0, 5), temperature: '', decision: '', note: '',
  })
  const [lines, setLines] = useState<Line[]>(() => [emptyLine()])
  const enabledVaccines = (vaccines.data ?? []).filter((v) => v.enabled)
  const today = toInputDate(new Date())
  const usableLots = useMemo(() => lots.filter((l) => l.expiresOn >= today)
    .sort((a, b) => a.vaccineName.localeCompare(b.vaccineName, 'es') || a.expiresOn.localeCompare(b.expiresOn)), [lots, today])

  const setH = (k: keyof typeof header) => (e: { target: { value: string } }) => setHeader((h) => ({ ...h, [k]: e.target.value }))
  const setL = (key: string, k: keyof Line) => (e: { target: { value: string } }) =>
    setLines((ls) => ls.map((l) => (l.key === key ? { ...l, [k]: e.target.value } : l)))

  // Rango de conservación común a los biológicos del ingreso (el servidor vuelve a validarlo).
  const conditions = useMemo(() => {
    const ids = new Set(lines.map((l) => (l.lotChoice === 'new' ? l.vaccineId : lots.find((x) => x.id === l.lotChoice)?.vaccineId)).filter(Boolean))
    return [...ids].map((id) => storage.data?.vaccines.find((c) => c.vaccineId === id)).filter((c) => c !== undefined)
  }, [lines, lots, storage.data])
  const undefinedSpecial = conditions.filter((c) => !c.defined)
  const ranges = new Set(conditions.filter((c) => c.defined).map((c) => `${c.minCelsius}|${c.maxCelsius}`))
  const mixed = ranges.size > 1
  const range = !mixed && conditions.length > 0 && conditions[0]!.defined
    ? { min: conditions[0]!.minCelsius!, max: conditions[0]!.maxCelsius! }
    : { min: storage.data?.defaultMinCelsius ?? 2, max: storage.data?.defaultMaxCelsius ?? 8 }
  const temperature = header.temperature.trim() === '' ? null : Number(header.temperature)
  const outOfRange = temperature !== null && !Number.isNaN(temperature) && (temperature < range.min || temperature > range.max)
  const totalVials = lines.reduce((sum, l) => sum + (Number(l.vials) || 0), 0)

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const body: Schemas['InvIntakeRequest'] = {
      id: intakeId.current,
      source: header.source as Schemas['InvIntakeRequest']['source'],
      supplier: header.supplier.trim(),
      documentNumber: header.documentNumber.trim() || null,
      receivedAt: new Date(`${header.day}T${header.time || '12:00'}:00`).toISOString(),
      arrivalTemperature: temperature,
      temperatureDecision: outOfRange ? (header.decision as 'ACCEPTED' | 'QUARANTINED') : null,
      note: header.note.trim() || null,
      lines: lines.map((l) => l.lotChoice === 'new'
        ? {
            movementId: l.movementId, vials: Number(l.vials),
            newLot: {
              id: l.newLotId, vaccineId: l.vaccineId, manufacturer: l.manufacturer.trim(), lotNumber: l.lotNumber.trim(),
              expiresOn: l.expiresOn, dosesPerVial: Number(l.dosesPerVial),
            },
          }
        : { movementId: l.movementId, lotId: l.lotChoice, vials: Number(l.vials) }),
    }
    try {
      const intake = await post.mutateAsync({ resource: 'depot/intakes', body }) as Intake
      onDone(intake)
    } catch { /* post.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-6">
      <fieldset className="grid gap-4 sm:grid-cols-2">
        <legend className="mb-2 text-sm font-semibold text-ink">Documento</legend>
        <Field label="Procedencia *">
          <Select value={header.source} onChange={setH('source')}>
            {Object.entries(intakeSourceLabel).map(([v, l]) => <option key={v} value={v}>{l}</option>)}
          </Select>
        </Field>
        <Field label="Entidad que entrega *"><Input required maxLength={200} value={header.supplier} onChange={setH('supplier')} placeholder="Ej. Secretaría Departamental de Salud" /></Field>
        <Field label="Remisión o acta"><Input maxLength={100} value={header.documentNumber} onChange={setH('documentNumber')} /></Field>
        <div className="grid grid-cols-2 gap-2">
          <Field label="Fecha de recepción *"><Input required type="date" max={today} value={header.day} onChange={setH('day')} /></Field>
          <Field label="Hora *"><Input required type="time" value={header.time} onChange={setH('time')} /></Field>
        </div>
        <Field label={`Temperatura de llegada (°C, rango ${range.min} a ${range.max})`}>
          <Input type="number" step="0.1" min={-100} max={60} value={header.temperature} onChange={setH('temperature')} />
        </Field>
        {outOfRange && (
          <Field label="Temperatura fuera de rango: decisión *">
            <Select required value={header.decision} onChange={setH('decision')}>
              <option value="" disabled>Selecciona…</option>
              <option value="QUARANTINED">Ingresar todo a cuarentena</option>
              <option value="ACCEPTED">Aceptar (justificar en observaciones)</option>
            </Select>
          </Field>
        )}
        <div className="sm:col-span-2">
          <Field label={outOfRange && header.decision === 'ACCEPTED' ? 'Observaciones * (justificación)' : 'Observaciones'}>
            <Input maxLength={1000} required={outOfRange && header.decision === 'ACCEPTED'} value={header.note} onChange={setH('note')} />
          </Field>
        </div>
      </fieldset>

      <fieldset className="space-y-3">
        <legend className="mb-2 text-sm font-semibold text-ink">Lotes recibidos</legend>
        {lines.map((l, index) => (
          <div key={l.key} className="grid gap-3 rounded-lg border border-line p-3 sm:grid-cols-2">
            <div className="flex items-end gap-2 sm:col-span-2">
              <div className="flex-1">
                <Field label={`Lote ${index + 1} *`}>
                  <Select required value={l.lotChoice} onChange={setL(l.key, 'lotChoice')}>
                    <option value="" disabled>Selecciona un lote existente o registra uno nuevo…</option>
                    <option value="new">+ Lote nuevo</option>
                    {usableLots.map((lot) => (
                      <option key={lot.id} value={lot.id}>{lot.vaccineName} · {lot.lotNumber} · vence {lot.expiresOn}</option>
                    ))}
                  </Select>
                </Field>
              </div>
              {lines.length > 1 && (
                <Button variant="secondary" aria-label={`Quitar lote ${index + 1}`} onClick={() => setLines((ls) => ls.filter((x) => x.key !== l.key))}>
                  <Trash2 size={16} aria-hidden />
                </Button>
              )}
            </div>
            {l.lotChoice === 'new' && (
              <>
                <Field label="Vacuna *">
                  <Select required value={l.vaccineId} onChange={setL(l.key, 'vaccineId')} disabled={vaccines.isPending}>
                    <option value="" disabled>{vaccines.isPending ? 'Cargando…' : 'Selecciona…'}</option>
                    {enabledVaccines.map((v) => <option key={v.vaccineId} value={v.vaccineId}>{v.name}</option>)}
                  </Select>
                </Field>
                <Field label="Laboratorio *"><Input required maxLength={200} value={l.manufacturer} onChange={setL(l.key, 'manufacturer')} /></Field>
                <Field label="Número de lote *"><Input required maxLength={200} value={l.lotNumber} onChange={setL(l.key, 'lotNumber')} /></Field>
                <Field label="Vencimiento *"><Input required type="date" min={today} value={l.expiresOn} onChange={setL(l.key, 'expiresOn')} /></Field>
                <Field label="Dosis por frasco *"><Input required type="number" min={1} value={l.dosesPerVial} onChange={setL(l.key, 'dosesPerVial')} /></Field>
              </>
            )}
            <Field label="Frascos recibidos *"><Input required type="number" min={1} value={l.vials} onChange={setL(l.key, 'vials')} /></Field>
          </div>
        ))}
        <Button variant="secondary" onClick={() => setLines((ls) => [...ls, emptyLine()])}><Plus size={16} aria-hidden /> Agregar lote</Button>
      </fieldset>

      {undefinedSpecial.length > 0 && (
        <ErrorBanner message={`${undefinedSpecial.map((c) => c.vaccineName).join(', ')}: biológico especial sin condición de conservación definida. El superadministrador debe registrarla en el catálogo antes del ingreso.`} />
      )}
      {mixed && (
        <ErrorBanner message={`Los lotes tienen condiciones de conservación distintas (${conditions.map(storageText).join(', ')}). Regístralos en ingresos separados.`} />
      )}
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex items-center justify-between gap-2">
        <p className="text-sm text-muted">{lines.length} {lines.length === 1 ? 'lote' : 'lotes'} · {totalVials} frascos{outOfRange && header.decision === 'QUARANTINED' ? ' · ingresan a cuarentena' : ''}</p>
        <div className="flex gap-2">
          <Button variant="secondary" onClick={onClose}>Cancelar</Button>
          <Button type="submit" disabled={post.isPending || mixed || undefinedSpecial.length > 0}>{post.isPending ? 'Registrando…' : 'Registrar ingreso'}</Button>
        </div>
      </div>
    </form>
  )
}
