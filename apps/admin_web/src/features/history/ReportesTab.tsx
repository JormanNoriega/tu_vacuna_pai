import { useMemo, useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { Button } from '../../components/Button'
import { Card, ErrorBanner, Field, Input, Select } from '../../components/ui'
import { dayRangeToInstants, daysAgo, toInputDate } from '../../lib/dates'
import { downloadFromApi } from '../../lib/download'
import { useReportSummary, useReportVaccinators } from './api'

const fmt = new Intl.NumberFormat('es-CO')

export function ReportesTab() {
  const today = toInputDate(new Date())
  const [fromDay, setFromDay] = useState(() => daysAgo(30))
  const [toDay, setToDay] = useState(today)
  const [vaccinatorId, setVaccinatorId] = useState('')
  const [format, setFormat] = useState<'xlsx' | 'csv'>('xlsx')

  const invalid = fromDay > toDay
  const range = useMemo(() => dayRangeToInstants(fromDay, toDay), [fromDay, toDay])
  const vaccinators = useReportVaccinators(range)
  const summary = useReportSummary({ ...range, vaccinatorId })

  const exportFile = useMutation({
    mutationFn: () =>
      downloadFromApi('/reports/registro-diario', { ...range, format, vaccinatorId }, `registro-diario-${fromDay}.${format}`),
  })

  return (
    <div className="space-y-4">
      <Card className="space-y-4">
        <div className="flex flex-wrap items-end gap-4">
          <Field label="Desde">
            <Input type="date" value={fromDay} max={toDay} onChange={(e) => setFromDay(e.target.value)} />
          </Field>
          <Field label="Hasta">
            <Input type="date" value={toDay} max={today} onChange={(e) => setToDay(e.target.value)} />
          </Field>
          <Field label="Vacunador (opcional)">
            <Select value={vaccinatorId} onChange={(e) => setVaccinatorId(e.target.value)} disabled={vaccinators.isPending}>
              <option value="">Todos los vacunadores</option>
              {vaccinators.data?.map((v) => <option key={v.id} value={v.id}>{v.name}</option>)}
            </Select>
          </Field>
          <Field label="Formato">
            <Select value={format} onChange={(e) => setFormat(e.target.value as 'xlsx' | 'csv')}>
              <option value="xlsx">Excel (.xlsx)</option>
              <option value="csv">CSV (.csv)</option>
            </Select>
          </Field>
        </div>
        {invalid && <p className="text-sm text-danger">La fecha inicial debe ser anterior a la final.</p>}
        {vaccinators.isError && <p className="text-sm text-danger">No se pudo cargar la lista de vacunadores.</p>}
      </Card>

      <Card>
        <h2 className="mb-3 text-lg font-bold">Resumen del período</h2>
        {summary.isError ? (
          <ErrorBanner message={`No se pudo cargar el resumen: ${summary.error.message}`} onRetry={() => void summary.refetch()} />
        ) : (
          <dl className="grid gap-4 sm:grid-cols-3" aria-busy={summary.isPending}>
            <Stat label="Pacientes" value={summary.data?.patientsCount} />
            <Stat label="Dosis" value={summary.data?.dosesCount} />
            <Stat label="Biológicos distintos" value={summary.data?.vaccineTypesCount} />
          </dl>
        )}
      </Card>

      <div className="flex items-center gap-4">
        <Button onClick={() => exportFile.mutate()} disabled={invalid || exportFile.isPending}>
          {exportFile.isPending ? 'Generando…' : 'Generar y descargar reporte'}
        </Button>
        {exportFile.isSuccess && <span className="text-sm text-secondary">Reporte descargado.</span>}
      </div>
      {exportFile.isError && <ErrorBanner message={exportFile.error.message} />}
    </div>
  )
}

function Stat({ label, value }: { label: string; value: number | undefined }) {
  return (
    <div>
      <dt className="text-sm text-muted">{label}</dt>
      <dd className="text-2xl font-semibold tabular-nums">{value === undefined ? '—' : fmt.format(value)}</dd>
    </div>
  )
}
