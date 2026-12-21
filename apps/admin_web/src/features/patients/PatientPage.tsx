import { useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { PageHeader } from '../../components/PageHeader'
import { Card, CardHeader, EmptyState, ErrorBanner, StatusBadge, Table } from '../../components/ui'
import { formatDate, formatDateTime } from '../../lib/dates'
import { AttentionCampaignPanel } from '../inventory/campaigns/AttentionCampaignPanel'
import { useDepartments, useMunicipalities, usePatient, usePatientAttentions, type Patient } from './api'
import { genderLabel, normalizeGender } from './gender'
import { AddressForm, ContactForm, DemographicsForm, HistoriesForm } from './PatientForms'

type Editing = 'demographics' | 'contact' | 'address' | 'histories' | null

const sexLabel: Record<string, string> = { MALE: 'Masculino', FEMALE: 'Femenino', INDETERMINATE: 'Indeterminado', OTHER: 'Otro' }
const relationLabel: Record<string, string> = { MOTHER: 'Madre', FATHER: 'Padre', CAREGIVER: 'Cuidador', OTHER: 'Otro' }
const yesNo = (v?: boolean | null) => (v == null ? '—' : v ? 'Sí' : 'No')

export function PatientPage() {
  const { patientId = '' } = useParams()
  const { me } = useSignedIn()
  const canWrite = hasPermission(me, 'PATIENT_WRITE')
  const patient = usePatient(patientId)
  const attentions = usePatientAttentions(patientId)
  const [editing, setEditing] = useState<Editing>(null)
  // Jornada de una atención: también permite corregir las que quedaron sin jornada.
  const [campaignOf, setCampaignOf] = useState<string | null>(null)
  const institutionId = me.institution?.id
  const canSeeCampaign = Boolean(institutionId) && hasPermission(me, 'INVENTORY_READ') && hasPermission(me, 'ATTENTION_READ')
  const p = patient.data

  const fullName = p ? [p.firstName, p.secondName, p.lastName, p.secondLastName].filter(Boolean).join(' ') : 'Paciente'

  return (
    <>
      <PageHeader
        title={fullName}
        description={p ? `${p.documentType} ${p.documentNumber}` : undefined}
        actions={<Link to="/historial?tab=expediente" className="inline-flex h-10 items-center rounded-lg border border-line-strong bg-surface px-4 text-sm font-semibold text-ink transition-colors duration-100 hover:border-primary/40 hover:bg-primary-soft/60">← Volver al expediente</Link>}
      />
      {patient.isError ? (
        <ErrorBanner message={`No se pudo cargar la ficha: ${patient.error.message}`} onRetry={() => void patient.refetch()} />
      ) : !p ? (
        <EmptyState>Cargando ficha…</EmptyState>
      ) : (
        <div className="grid gap-4 lg:grid-cols-2">
          <Section title="Identificación">
            <Info label="Documento" value={`${p.documentType} ${p.documentNumber}`} />
            <Info label="Nacimiento" value={formatDate(p.birthDate)} />
            <Info label="Sexo" value={sexLabel[p.sex ?? ''] ?? p.sex} />
            <Info label="Lugar de nacimiento" value={p.birthPlace} />
            <Info label="Estado migratorio" value={p.migrationStatus} />
            <Info label="Edad gestacional al nacer" value={p.gestationalAgeAtBirth?.toString()} />
            <Info label="Tipo de carné" value={p.vaccinationCardType} />
            <Info label="Estado" value={<StatusBadge status={p.status} />} />
          </Section>

          <Section title="Datos complementarios" onEdit={canWrite ? () => setEditing('demographics') : undefined}>
            <Info label="Género" value={(() => { const g = normalizeGender(p.demographics?.gender); return g ? genderLabel[g] : p.demographics?.gender })()} />
            <Info label="Etnia" value={p.demographics?.ethnicity} />
            <Info label="Escolaridad" value={p.demographics?.educationLevel} />
            <Info label="Orientación sexual" value={p.demographics?.sexualOrientation} />
          </Section>

          <Section title="Contacto" onEdit={canWrite ? () => setEditing('contact') : undefined}>
            {(p.contacts ?? []).length === 0 && <p className="text-sm text-muted">Sin contactos.</p>}
            {p.contacts?.map((c) => <Info key={c.id ?? c.value} label={c.type === 'EMAIL' ? 'Correo' : c.type === 'PHONE' ? 'Teléfono' : c.type} value={`${c.value}${c.primary ? ' (principal)' : ''}`} />)}
            <Info label="Autoriza llamadas" value={yesNo(p.authorizeCalls)} />
            <Info label="Autoriza correo" value={yesNo(p.authorizeEmail)} />
          </Section>

          <Section title="Residencia" onEdit={canWrite ? () => setEditing('address') : undefined}>
            <AddressView patient={p} />
          </Section>

          <Section title="Afiliación en salud">
            <Info label="Régimen" value={p.affiliation?.affiliationRegime} />
            <Info label="Aseguradora" value={p.affiliation?.insurer} />
            <Info label="Código" value={p.affiliation?.insurerCode} />
          </Section>

          <Section title="Condiciones especiales">
            <Info label="Desplazado" value={yesNo(p.specialConditions?.displaced)} />
            <Info label="Discapacidad" value={yesNo(p.specialConditions?.disabled)} />
            <Info label="Fallecido" value={yesNo(p.specialConditions?.deceased)} />
            <Info label="Víctima del conflicto" value={yesNo(p.specialConditions?.armedConflictVictim)} />
            <Info label="Estudia actualmente" value={yesNo(p.specialConditions?.currentlyStudying)} />
          </Section>

          {p.userCondition?.userCondition && (
            <Section title="Condición de la usuaria">
              <Info label="Condición" value={p.userCondition.userCondition} />
              <Info label="Última menstruación" value={formatDate(p.userCondition.lastMenstrualDate)} />
              <Info label="Semanas de gestación" value={p.userCondition.gestationWeeks?.toString()} />
              <Info label="Fecha probable de parto" value={formatDate(p.userCondition.probableDeliveryDate)} />
              <Info label="Embarazos previos" value={p.userCondition.previousPregnancies?.toString()} />
            </Section>
          )}

          <Section title="Madre / cuidador">
            {(p.guardians ?? []).length === 0 && <p className="text-sm text-muted">Sin registro.</p>}
            {p.guardians?.map((g) => (
              <Info
                key={g.id ?? g.fullName}
                label={relationLabel[g.relationship ?? ''] ?? g.relationship ?? 'Acudiente'}
                value={[g.fullName, g.documentType && `${g.documentType} ${g.documentNumber ?? ''}`, g.cellphone ?? g.phone].filter(Boolean).join(' · ')}
              />
            ))}
          </Section>

          <div className="lg:col-span-2">
            <Section title="Antecedentes médicos" onEdit={canWrite ? () => setEditing('histories') : undefined}>
              {(p.medicalHistories ?? []).length === 0 && <p className="text-sm text-muted">Sin antecedentes registrados.</p>}
              {p.medicalHistories?.map((h) => (
                <div key={h.id ?? h.condition} className="col-span-full border-b border-line pb-2 text-sm last:border-0">
                  <p className="font-medium">{h.condition}{h.diagnosedAt && <span className="font-normal text-muted"> · {formatDate(h.diagnosedAt)}</span>}</p>
                  {h.notes && <p className="text-muted">{h.notes}</p>}
                  {h.hasContraindication && <p className="text-danger">Contraindica la vacunación{h.contraindicationDetails && `: ${h.contraindicationDetails}`}</p>}
                  {h.hasPreviousReaction && <p className="text-danger">Reacción previa{h.reactionDetails && `: ${h.reactionDetails}`}</p>}
                </div>
              ))}
            </Section>
          </div>

          <div className="lg:col-span-2">
            <Card className="p-0">
              <CardHeader title="Vacunación" />
              {attentions.isError ? (
                <div className="p-4"><ErrorBanner message="No se pudieron cargar las atenciones." onRetry={() => void attentions.refetch()} /></div>
              ) : (
                <>
                  <Table head={['Fecha', 'Biológico', 'Dosis', 'Lote', 'Atención', 'Dosis', ...(canSeeCampaign ? [''] : [])]}>
                    {(attentions.data ?? []).flatMap((a) =>
                      (a.doses ?? []).map((d) => (
                        <tr key={d.id}>
                          <td className="whitespace-nowrap px-3 py-2">{formatDateTime(d.applicationDate ?? a.attentionDate)}</td>
                          <td className="px-3 py-2">{d.vaccineNameSnapshot}</td>
                          <td className="px-3 py-2">{d.doseLabelSnapshot ?? '—'}</td>
                          <td className="px-3 py-2 font-mono text-[13px]">{d.lotNumber ?? '—'}</td>
                          <td className="px-3 py-2"><StatusBadge status={a.status} /></td>
                          <td className="px-3 py-2"><StatusBadge status={d.status} /></td>
                          {canSeeCampaign && <td className="px-3 py-2 text-right"><Button variant="secondary" onClick={() => setCampaignOf(a.id ?? null)}>Jornada</Button></td>}
                        </tr>
                      )),
                    )}
                  </Table>
                  {attentions.isPending && <EmptyState>Cargando…</EmptyState>}
                  {attentions.data && attentions.data.every((a) => !a.doses?.length) && <EmptyState>Sin dosis registradas.</EmptyState>}
                </>
              )}
            </Card>
          </div>
        </div>
      )}
      <Dialog open={campaignOf !== null} onClose={() => setCampaignOf(null)} title="Jornada de la atención">
        {campaignOf && institutionId && (
          <AttentionCampaignPanel institutionId={institutionId} attentionId={campaignOf} canWrite={hasPermission(me, 'INVENTORY_WRITE')} onClose={() => setCampaignOf(null)} />
        )}
      </Dialog>

      {p && (
        <Dialog open={editing !== null} onClose={() => setEditing(null)} title={dialogTitle(editing)}>
          {editing === 'demographics' && <DemographicsForm patient={p} onClose={() => setEditing(null)} />}
          {editing === 'contact' && <ContactForm patient={p} onClose={() => setEditing(null)} />}
          {editing === 'address' && <AddressForm patient={p} onClose={() => setEditing(null)} />}
          {editing === 'histories' && <HistoriesForm patient={p} onClose={() => setEditing(null)} />}
        </Dialog>
      )}
    </>
  )
}

function dialogTitle(e: Editing): string {
  return { demographics: 'Datos complementarios', contact: 'Contacto', address: 'Residencia', histories: 'Antecedentes médicos' }[e ?? 'contact'] ?? ''
}

function AddressView({ patient }: { patient: Patient }) {
  const a = patient.addresses?.[0]
  const departments = useDepartments(Boolean(a))
  const municipalities = useMunicipalities(a?.departmentId ?? '')
  if (!a) return <p className="text-sm text-muted">Sin dirección registrada.</p>
  return (
    <>
      <Info label="Dirección" value={a.street} />
      <Info label="Departamento" value={departments.data?.find((d) => d.id === a.departmentId)?.name} />
      <Info label="Municipio" value={municipalities.data?.find((m) => m.id === a.municipalityId)?.name} />
      <Info label="Localidad / comuna" value={a.locality} />
      <Info label="Área" value={a.area} />
    </>
  )
}

function Section({ title, onEdit, children }: { title: string; onEdit?: () => void; children: ReactNode }) {
  return (
    <Card>
      <div className="mb-3 flex items-center justify-between">
        <h2 className="text-lg font-bold">{title}</h2>
        {onEdit && <Button variant="secondary" onClick={onEdit}>Editar</Button>}
      </div>
      <dl className="grid gap-x-6 gap-y-2 sm:grid-cols-2">{children}</dl>
    </Card>
  )
}

function Info({ label, value }: { label: string; value?: ReactNode }) {
  return (
    <div>
      <dt className="text-xs font-semibold text-muted">{label}</dt>
      <dd className="text-sm">{value || '—'}</dd>
    </div>
  )
}
