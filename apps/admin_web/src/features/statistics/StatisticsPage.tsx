import { useMemo, useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, unwrap, type Schemas } from '../../api/client'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { Card, EmptyState, ErrorBanner, Select, Table } from '../../components/ui'
import { formatDateTime } from '../../lib/dates'
import { periodRange, periods, seriesLabel, type Granularity, type Period } from './periods'

type Dashboard = Schemas['StatisticsDashboard']
const fmt = new Intl.NumberFormat('es-CO')
const pct = new Intl.NumberFormat('es-CO', { maximumFractionDigits: 1 })

export function StatisticsPage() {
  const [period, setPeriod] = useState<Period>('Mes actual')
  const [granularity, setGranularity] = useState<Granularity>('day')
  const range = useMemo(() => periodRange(period), [period])

  const query = useQuery({
    queryKey: ['statistics', range.from, range.to, granularity],
    queryFn: () =>
      unwrap<Dashboard>(api.GET('/metrics/statistics/dashboard', { params: { query: { ...range, granularity } } })),
    placeholderData: keepPreviousData,
  })
  const data = query.data

  return (
    <>
      <PageHeader
        title="Estadísticas"
        description="Indicadores institucionales del período seleccionado."
        actions={
          <>
            <Select value={period} onChange={(e) => setPeriod(e.target.value as Period)} aria-label="Período">
              {periods.map((p) => <option key={p}>{p}</option>)}
            </Select>
            <Select value={granularity} onChange={(e) => setGranularity(e.target.value as Granularity)} aria-label="Agrupar por">
              <option value="day">Días</option>
              <option value="week">Semanas</option>
              <option value="month">Meses</option>
            </Select>
            <Button variant="secondary" onClick={() => void query.refetch()} disabled={query.isFetching}>
              {query.isFetching ? 'Actualizando…' : 'Actualizar'}
            </Button>
          </>
        }
      />

      {query.isError ? (
        <ErrorBanner message={`Estadísticas no disponibles: ${query.error.message}`} onRetry={() => void query.refetch()} />
      ) : (
        <div className="space-y-4" aria-busy={query.isPending}>
          <section className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <Kpi label="Dosis aplicadas" value={data?.kpis.dosesApplied} />
            <Kpi label="Pacientes únicos" value={data?.kpis.uniquePatients} />
            <Kpi label="Dosis por paciente" value={data?.kpis.dosesPerPatient} />
            <Kpi label="Vacunadores con actividad" value={data?.kpis.activeVaccinators} />
          </section>

          <Card>
            <h2 className="font-semibold">Evolución de dosis aplicadas</h2>
            <p className="mb-4 text-sm text-muted">Dosis registradas por período</p>
            {data && data.doseSeries.length > 0 ? (
              <div className="h-72">
                <ResponsiveContainer>
                  <BarChart data={data.doseSeries.map((p) => ({ ...p, short: seriesLabel(p.label, data.period.granularity) }))}>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} />
                    <XAxis dataKey="short" />
                    <YAxis allowDecimals={false} />
                    <Tooltip labelFormatter={(_, payload) => payload?.[0]?.payload?.label ?? ''} />
                    <Bar dataKey="doses" name="Dosis" fill="var(--color-primary)" />
                    <Bar dataKey="uniquePatients" name="Pacientes" fill="var(--color-secondary)" />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            ) : (
              <EmptyState>{query.isPending ? 'Cargando…' : 'Sin serie temporal en el período.'}</EmptyState>
            )}
          </Card>

          <div className="grid gap-4 lg:grid-cols-2">
            <Card className="p-0">
              <h2 className="px-4 pt-4 font-semibold">Distribución por biológico</h2>
              <Table head={['Biológico', 'Dosis', '%']}>
                {data?.vaccineDistribution.map((v) => (
                  <tr key={v.code ?? v.name}>
                    <td className="px-3 py-2">{v.name}</td>
                    <td className="px-3 py-2 tabular-nums">{fmt.format(v.doses)}</td>
                    <td className="px-3 py-2 tabular-nums">{pct.format(v.percentage)}%</td>
                  </tr>
                ))}
              </Table>
              {data && data.vaccineDistribution.length === 0 && <EmptyState>Sin distribución disponible.</EmptyState>}
            </Card>
            <Card className="p-0">
              <h2 className="px-4 pt-4 font-semibold">Productividad por vacunador</h2>
              <Table head={['Vacunador', 'Dosis', 'Pacientes']}>
                {data?.vaccinatorProductivity.map((v) => (
                  <tr key={v.vaccinatorId}>
                    <td className="px-3 py-2">{v.name}</td>
                    <td className="px-3 py-2 tabular-nums">{fmt.format(v.doses)}</td>
                    <td className="px-3 py-2 tabular-nums">{fmt.format(v.uniquePatients)}</td>
                  </tr>
                ))}
              </Table>
              {data && data.vaccinatorProductivity.length === 0 && <EmptyState>Sin actividad registrada.</EmptyState>}
            </Card>
          </div>
          {data?.status.generatedAt && (
            <p className="text-xs text-muted">Consulta institucional generada {formatDateTime(data.status.generatedAt)}.</p>
          )}
        </div>
      )}
    </>
  )
}

/** `undefined` = sin consulta; nunca se pinta como cero. */
function Kpi({ label, value }: { label: string; value: number | undefined }) {
  return (
    <div className="rounded-lg border border-line bg-surface p-4">
      <p className="text-sm text-muted">{label}</p>
      <p className="mt-1 text-2xl font-semibold tabular-nums">{value === undefined ? '—' : fmt.format(value)}</p>
    </div>
  )
}
