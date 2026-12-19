import { useRef, useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { ErrorBanner, Field, Input, Select } from '../../components/ui'
import { normalizeDocument } from '../../lib/documents'
import { professions, useCreateVaccinator, type CreateVaccinator } from './api'

const empty = {
  email: '', fullName: '', temporaryPassword: '', documentType: 'CC', documentNumber: '',
  phone: '', birthDate: '', gender: '', professionCode: '', registrationNumber: '', registrationType: '',
}

export function CreateVaccinatorDialog({ open, onClose, institutionId }: {
  open: boolean
  onClose: () => void
  institutionId: string
}) {
  const [form, setForm] = useState(empty)
  const create = useCreateVaccinator(institutionId)
  // Reutiliza el operationId en reintentos del mismo correo (idempotencia del backend).
  const pending = useRef<{ email: string; operationId: string } | null>(null)

  const profession = professions.find((p) => p.code === form.professionCode)
  const set = (key: keyof typeof empty) => (e: { target: { value: string } }) =>
    setForm((f) => ({ ...f, [key]: e.target.value }))

  function close() {
    setForm(empty)
    create.reset()
    pending.current = null
    onClose()
  }

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    const email = form.email.trim()
    if (pending.current?.email !== email) pending.current = { email, operationId: crypto.randomUUID() }
    const body: CreateVaccinator = {
      email,
      fullName: form.fullName.trim(),
      temporaryPassword: form.temporaryPassword,
      operationId: pending.current.operationId,
      documentType: form.documentType as CreateVaccinator['documentType'],
      documentNumber: normalizeDocument(form.documentNumber),
      phone: form.phone.trim() || null,
      birthDate: form.birthDate || null,
      gender: (form.gender || null) as CreateVaccinator['gender'],
      professionCode: form.professionCode,
      professionalRegistrationNumber: profession?.requiresRegistration ? normalizeDocument(form.registrationNumber) || null : null,
      professionalRegistrationType: profession?.requiresRegistration ? form.registrationType.trim() || null : null,
    }
    try {
      await create.mutateAsync(body)
      close()
    } catch {
      /* el error se muestra desde create.error */
    }
  }

  return (
    <Dialog open={open} onClose={close} title="Registrar vacunador">
      <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
        <Field label="Nombre completo *"><Input required maxLength={200} value={form.fullName} onChange={set('fullName')} /></Field>
        <Field label="Correo *"><Input required type="email" maxLength={255} value={form.email} onChange={set('email')} autoComplete="off" /></Field>
        <Field label="Tipo de documento *">
          <Select value={form.documentType} onChange={set('documentType')}>
            <option value="CC">CC - Cédula de ciudadanía</option>
            <option value="TI">TI - Tarjeta de identidad</option>
            <option value="CE">CE - Cédula de extranjería</option>
            <option value="PASAPORTE">Pasaporte</option>
          </Select>
        </Field>
        <Field label="Número de documento *"><Input required maxLength={40} value={form.documentNumber} onChange={set('documentNumber')} /></Field>
        <Field label="Teléfono"><Input type="tel" maxLength={20} value={form.phone} onChange={set('phone')} /></Field>
        <Field label="Fecha de nacimiento"><Input type="date" value={form.birthDate} onChange={set('birthDate')} /></Field>
        <Field label="Género">
          <Select value={form.gender} onChange={set('gender')}>
            <option value="">Sin especificar</option>
            <option value="FEMALE">Femenino</option>
            <option value="MALE">Masculino</option>
            <option value="OTHER">Otro</option>
          </Select>
        </Field>
        <Field label="Profesión *">
          <Select required value={form.professionCode} onChange={set('professionCode')}>
            <option value="" disabled>Selecciona…</option>
            {professions.map((p) => <option key={p.code} value={p.code}>{p.label}</option>)}
          </Select>
        </Field>
        {profession?.requiresRegistration && (
          <>
            <Field label="Registro profesional *"><Input required maxLength={60} value={form.registrationNumber} onChange={set('registrationNumber')} /></Field>
            <Field label="Tipo de registro *"><Input required maxLength={60} placeholder="p. ej. RETHUS" value={form.registrationType} onChange={set('registrationType')} /></Field>
          </>
        )}
        <Field label="Contraseña temporal *">
          <Input required type="password" minLength={8} maxLength={128} value={form.temporaryPassword} onChange={set('temporaryPassword')} autoComplete="new-password" />
        </Field>
        <div className="sm:col-span-2">
          {create.isError && <ErrorBanner message={create.error.message} />}
        </div>
        <div className="flex justify-end gap-2 sm:col-span-2">
          <Button variant="secondary" onClick={close}>Cancelar</Button>
          <Button type="submit" disabled={create.isPending}>{create.isPending ? 'Registrando…' : 'Registrar'}</Button>
        </div>
      </form>
    </Dialog>
  )
}
