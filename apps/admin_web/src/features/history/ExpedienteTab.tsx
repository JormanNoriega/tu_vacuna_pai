import { useState, type FormEvent } from 'react'
import { useMutation } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { Button } from '../../components/Button'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table } from '../../components/ui'
import { formatDate, formatDateTime } from '../../lib/dates'
import { fetchPatientRecord, useDocumentTypes } from './api'

export function ExpedienteTab() {
  const docTypes = useDocumentTypes()
  const [docType, setDocType] = useState('')
  const [docNumber, setDocNumber] = useState('')
  const search = useMutation({
    mutationFn: (v: { type: string; number: string }) => fetchPatientRecord(v.type, v.number),
  })

  const selectedType = docType || docTypes.data?.[0]?.code || ''

  function onSubmit(e: FormEvent) {
    e.preventDefault()
    if (!docNumber.trim() || !selectedType) return
    search.mutate({ type: selectedType, number: docNumber.trim() })
  }

  const result = search.data
  const doses = (result?.attentions ?? [])
    .flatMap((a) => (a.doses ?? []).map((d) => ({ attention: a, dose: d })))
    .sort((x, y) => (y.dose.applicationDate ?? y.attention.attentionDate ?? '').localeCompare(x.dose.applicationDate ?? x.attention.attentionDate ?? ''))

  return (
    <div className="space-y-4">
      <Card>
        <form onSubmit={onSubmit} className="flex flex-wrap items-end gap-4">
          <Field label="Tipo de documento">
            <Select value={selectedType} onChange={(e) => setDocType(e.target.value)} disabled={!docTypes.data}>
              {docTypes.data?.map((o) => (
                <option key={o.code} value={o.code}>{o.code} - {o.label}</option>
              ))}
            </Select>
          </Field>
          <Field label="Número de documento">
            <Input value={docNumber} onChange={(e) => setDocNumber(e.target.value)} required inputMode="text" autoComplete="off" />
          </Field>
          <Button type="submit" disabled={search.isPending || !selectedType}>
            {search.isPending ? 'Buscando…' : 'Buscar paciente'}
          </Button>
        </form>
        {docTypes.isError && <p className="mt-3 text-sm text-danger">No se pudieron cargar los tipos de documento.</p>}
      </Card>

      {search.isError && <ErrorBanner message={search.error.message} />}
      {result && !result.patient && <Card><EmptyState>No se encontró un paciente con ese documento.</EmptyState></Card>}

      {result?.patient && (
        <>
          <Card>
            <div className="flex items-start justify-between gap-4">
            <h2 className="text-lg font-bold">
              {[result.patient.firstName, result.patient.secondName, result.patient.lastName, result.patient.secondLastName].filter(Boolean).join(' ')}
            </h2>
            <Link to={`/pacientes/${result.patient.id}`} className="text-sm font-medium text-primary hover:underline">Abrir ficha integral</Link>
            </div>
            <dl className="mt-3 grid gap-x-8 gap-y-2 text-sm sm:grid-cols-4">
              <Info label="Documento" value={`${result.patient.documentType ?? ''} ${result.patient.documentNumber ?? ''}`} />
              <Info label="Nacimiento" value={formatDate(result.patient.birthDate)} />
              <Info label="Sexo" value={result.patient.sex} />
              <Info label="Estado" value={result.patient.status} />
            </dl>
          </Card>
          <Card className="p-0">
            <CardHeader title={`Dosis registradas (${doses.length})`} />
            <Table head={['Fecha', 'Biológico', 'Dosis', 'Lote', 'Estado']}>
              {doses.map(({ attention, dose }) => (
                <tr key={dose.id}>
                  <td className="whitespace-nowrap px-3 py-3">{formatDateTime(dose.applicationDate ?? attention.attentionDate)}</td>
                  <td className="px-3 py-3">{dose.vaccineNameSnapshot}</td>
                  <td className="px-3 py-3">{dose.doseLabelSnapshot ?? '—'}</td>
                  <td className="px-3 py-3 font-mono text-[13px]">{dose.lotNumber ?? '—'}</td>
                  <td className="px-3 py-3"><StatusBadge status={dose.status} /></td>
                </tr>
              ))}
            </Table>
            {doses.length === 0 && <EmptyState>El paciente no tiene dosis registradas.</EmptyState>}
          </Card>
        </>
      )}
    </div>
  )
}

function Info({ label, value }: { label: string; value?: string | null }) {
  return (
    <div>
      <dt className="text-xs text-muted">{label}</dt>
      <dd>{value || '—'}</dd>
    </div>
  )
}
