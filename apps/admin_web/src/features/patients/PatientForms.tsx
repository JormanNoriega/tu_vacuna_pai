import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { ErrorBanner, Field, Input, Select } from '../../components/ui'
import { genderLabel, normalizeGender, type GenderCode } from './gender'
import {
  currentAddresses, currentContacts, useCountries, useDepartments, useMunicipalities, usePatientMutations,
  type MedicalHistory, type Patient,
} from './api'

function Actions({ onClose, busy }: { onClose: () => void; busy: boolean }) {
  return (
    <div className="flex justify-end gap-2">
      <Button variant="secondary" onClick={onClose}>Cancelar</Button>
      <Button type="submit" disabled={busy}>{busy ? 'Guardando…' : 'Guardar'}</Button>
    </div>
  )
}

const run = async (fn: () => Promise<unknown>, onClose: () => void) => {
  try { await fn(); onClose() } catch { /* el error queda en la mutación */ }
}

export function DemographicsForm({ patient, onClose }: { patient: Patient; onClose: () => void }) {
  const { demographics } = usePatientMutations(patient.id!)
  const d = patient.demographics
  const [gender, setGender] = useState<GenderCode | ''>(normalizeGender(d?.gender))
  const [ethnicity, setEthnicity] = useState(d?.ethnicity ?? '')
  const [educationLevel, setEducation] = useState(d?.educationLevel ?? '')
  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    void run(() => demographics.mutateAsync({ gender: gender || null, ethnicity: ethnicity.trim() || null, educationLevel: educationLevel.trim() || null }), onClose)
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Género">
        <Select value={gender} onChange={(e) => setGender(e.target.value as GenderCode | '')}>
          <option value="">Sin especificar</option>
          {Object.entries(genderLabel).map(([code, label]) => <option key={code} value={code}>{label}</option>)}
        </Select>
      </Field>
      <Field label="Etnia"><Input maxLength={80} value={ethnicity} onChange={(e) => setEthnicity(e.target.value)} /></Field>
      <Field label="Escolaridad"><Input maxLength={120} value={educationLevel} onChange={(e) => setEducation(e.target.value)} /></Field>
      {demographics.isError && <ErrorBanner message={demographics.error.message} />}
      <Actions onClose={onClose} busy={demographics.isPending} />
    </form>
  )
}

export function ContactForm({ patient, onClose }: { patient: Patient; onClose: () => void }) {
  const { contact } = usePatientMutations(patient.id!)
  const first = (type: string) => patient.contacts?.find((c) => c.type === type)?.value ?? ''
  const [phone, setPhone] = useState(first('PHONE'))
  const [email, setEmail] = useState(first('EMAIL'))
  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    // Igual que Flutter: teléfono principal + correo; se conservan las direcciones.
    const contacts = [
      ...(phone.trim() ? [{ type: 'PHONE' as const, value: phone.trim(), primary: true }] : []),
      ...(email.trim() ? [{ type: 'EMAIL' as const, value: email.trim(), primary: false }] : []),
    ]
    void run(() => contact.mutateAsync({ contacts, addresses: currentAddresses(patient) }), onClose)
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Teléfono"><Input type="tel" maxLength={120} value={phone} onChange={(e) => setPhone(e.target.value)} /></Field>
      <Field label="Correo"><Input type="email" maxLength={120} value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
      {contact.isError && <ErrorBanner message={contact.error.message} />}
      <Actions onClose={onClose} busy={contact.isPending} />
    </form>
  )
}

export function AddressForm({ patient, onClose }: { patient: Patient; onClose: () => void }) {
  const { contact } = usePatientMutations(patient.id!)
  const current = patient.addresses?.[0]
  const countries = useCountries()
  const departments = useDepartments(true)
  const [departmentId, setDepartment] = useState(current?.departmentId ?? '')
  const [municipalityId, setMunicipality] = useState(current?.municipalityId ?? '')
  const [street, setStreet] = useState(current?.street ?? '')
  const municipalities = useMunicipalities(departmentId)
  const colombia = countries.data?.find((c) => c.name?.toLowerCase() === 'colombia' || c.code?.toLowerCase() === 'co' || c.code === '170')

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    const address = {
      street: street.trim() || null, departmentId: departmentId || null, municipalityId: municipalityId || null,
      countryId: current?.countryId ?? colombia?.id ?? null, locality: current?.locality ?? null, area: current?.area ?? null, primary: true,
    }
    void run(() => contact.mutateAsync({ contacts: currentContacts(patient), addresses: [address] }), onClose)
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Departamento">
        <Select value={departmentId} onChange={(e) => { setDepartment(e.target.value); setMunicipality('') }}>
          <option value="">Selecciona…</option>
          {departments.data?.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
        </Select>
      </Field>
      <Field label="Municipio">
        <Select value={municipalityId} onChange={(e) => setMunicipality(e.target.value)} disabled={!departmentId}>
          <option value="">Selecciona…</option>
          {municipalities.data?.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
        </Select>
      </Field>
      <Field label="Dirección"><Input maxLength={200} value={street} onChange={(e) => setStreet(e.target.value)} /></Field>
      {contact.isError && <ErrorBanner message={contact.error.message} />}
      <Actions onClose={onClose} busy={contact.isPending} />
    </form>
  )
}

type Draft = { condition: string; diagnosedAt: string; notes: string; hasContraindication: boolean; contraindicationDetails: string; hasPreviousReaction: boolean; reactionDetails: string; historyType: string; specialObservations: string }

const toDraft = (h: MedicalHistory): Draft => ({
  condition: h.condition ?? '', diagnosedAt: h.diagnosedAt ?? '', notes: h.notes ?? '',
  hasContraindication: h.hasContraindication ?? false, contraindicationDetails: h.contraindicationDetails ?? '',
  hasPreviousReaction: h.hasPreviousReaction ?? false, reactionDetails: h.reactionDetails ?? '',
  historyType: h.historyType ?? '', specialObservations: h.specialObservations ?? '',
})
const emptyDraft = toDraft({ condition: '' })
const orNull = (v: string) => v.trim() || null

export function HistoriesForm({ patient, onClose }: { patient: Patient; onClose: () => void }) {
  const { histories } = usePatientMutations(patient.id!)
  const [items, setItems] = useState<Draft[]>(() => (patient.medicalHistories ?? []).map(toDraft))
  const update = (i: number, patch: Partial<Draft>) => setItems((xs) => xs.map((x, j) => (j === i ? { ...x, ...patch } : x)))

  const onSubmit = (e: FormEvent) => {
    e.preventDefault()
    const medicalHistories = items.filter((h) => h.condition.trim()).map((h) => ({
      condition: h.condition.trim(), diagnosedAt: orNull(h.diagnosedAt), notes: orNull(h.notes),
      hasContraindication: h.hasContraindication, contraindicationDetails: h.hasContraindication ? orNull(h.contraindicationDetails) : null,
      hasPreviousReaction: h.hasPreviousReaction, reactionDetails: h.hasPreviousReaction ? orNull(h.reactionDetails) : null,
      historyType: orNull(h.historyType), specialObservations: orNull(h.specialObservations),
    }))
    void run(() => histories.mutateAsync({ medicalHistories }), onClose)
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">Se reemplaza la lista completa de antecedentes.</p>
      {items.map((h, i) => (
        <fieldset key={i} className="space-y-3 rounded-md border border-line p-3">
          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Condición *"><Input required maxLength={200} value={h.condition} onChange={(e) => update(i, { condition: e.target.value })} /></Field>
            <Field label="Fecha de diagnóstico"><Input type="date" value={h.diagnosedAt} onChange={(e) => update(i, { diagnosedAt: e.target.value })} /></Field>
          </div>
          <Field label="Notas"><Input value={h.notes} onChange={(e) => update(i, { notes: e.target.value })} /></Field>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={h.hasContraindication} onChange={(e) => update(i, { hasContraindication: e.target.checked })} /> Contraindica la vacunación</label>
          {h.hasContraindication && <Input placeholder="Detalle de la contraindicación" value={h.contraindicationDetails} onChange={(e) => update(i, { contraindicationDetails: e.target.value })} aria-label="Detalle de la contraindicación" />}
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={h.hasPreviousReaction} onChange={(e) => update(i, { hasPreviousReaction: e.target.checked })} /> Reacción moderada/severa previa</label>
          {h.hasPreviousReaction && <Input placeholder="Detalle de la reacción" value={h.reactionDetails} onChange={(e) => update(i, { reactionDetails: e.target.value })} aria-label="Detalle de la reacción" />}
          <div className="text-right"><Button variant="secondary" onClick={() => setItems((xs) => xs.filter((_, j) => j !== i))}>Quitar</Button></div>
        </fieldset>
      ))}
      <Button variant="secondary" onClick={() => setItems((xs) => [...xs, { ...emptyDraft }])}>Agregar antecedente</Button>
      {histories.isError && <ErrorBanner message={histories.error.message} />}
      <Actions onClose={onClose} busy={histories.isPending} />
    </form>
  )
}
