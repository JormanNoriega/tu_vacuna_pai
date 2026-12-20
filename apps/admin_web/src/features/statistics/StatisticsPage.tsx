import { useMemo, useState } from 'react'
import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Gauge, Syringe, UserCheck, Users } from 'lucide-react'
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, unwrap, type Schemas } from '../../api/client'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { StatTile } from '../../components/StatTile'
import { Card, CardHeader, EmptyState, ErrorBanner, Select, Table } from '../../components/ui'
import { formatDateTime } from '../../lib/dates'
import { periodRange, periods, seriesLabel, seriesTitle, type Granularity, type Period } from './periods'

type Dashboard = Schemas['StatisticsDashboard']
const fmt = new Intl.NumberFormat('es-CO')
const pct = new Intl.NumberFormat('es-CO', { maximumFractionDigits: 1 })
// Hex y no variables CSS: los atributos de presentación SVG (fill/stroke) no las resuelven.
// Mismos valores que --color-series-* / --color-grid en index.css (validados para CVD y contraste).
const chart = { series1: '#1757ac', series2: '#00a888', grid: '#e7e7e7', axis: '#c2c2c2', tick: '#545768', cursor: '#f7f9fd' }
const series = [
  { key: 'doses', name: 'Dosis', color: chart.series1 },
  { key: 'uniquePatients', name: 'Pacientes únicos', color: chart.series2 },
] as const
const granularityNoun: Record<Granularity, string> = { day: 'día', week: 'semana', month: 'mes' }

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
  const chartData = useMemo(
    () => data?.doseSeries.map((p) => ({ ...p, short: seriesLabel(p.label, data.period.granularity), title: seriesTitle(p.label, data.period.granularity) })) ?? [],
    [data],
  )
  const maxDoses = Math.max(1, ...(data?.vaccineDistribution.map((v) => v.doses) ?? []))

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
          <section className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <StatTile icon={Syringe} label="Dosis aplicadas" value={data?.kpis.dosesApplied} />
            <StatTile icon={Users} label="Pacientes únicos" value={data?.kpis.uniquePatients} />
            <StatTile icon={Gauge} label="Dosis por paciente" value={data?.kpis.dosesPerPatient} />
            <StatTile icon={UserCheck} label="Vacunadores con actividad" value={data?.kpis.activeVaccinators} />
          </section>

          <Card>
            <div className="mb-4 flex flex-wrap items-start justify-between gap-3">
              <div>
                <h2 className="text-lg font-bold">Evolución de dosis aplicadas</h2>
                <p className="text-sm text-muted">Dosis y pacientes únicos por {granularityNoun[granularity]}</p>
              </div>
              <ul className="flex gap-4 text-sm text-muted" aria-label="Leyenda">
                {series.map((s) => (
                  <li key={s.key} className="flex items-center gap-2">
                    <span className="size-2.5 rounded-sm" style={{ background: s.color }} aria-hidden />
                    {s.name}
                  </li>
                ))}
              </ul>
            </div>
            {data && data.doseSeries.length > 0 ? (
              <>
                <div className="h-72">
                  <ResponsiveContainer>
                    <BarChart data={chartData} barGap={2} barCategoryGap="20%" margin={{ top: 4, right: 4, bottom: 0, left: -12 }}>
                      <CartesianGrid vertical={false} stroke={chart.grid} />
                      <XAxis dataKey="short" tickLine={false} axisLine={{ stroke: chart.axis }} tick={{ fill: chart.tick, fontSize: 12 }} />
                      <YAxis allowDecimals={false} tickLine={false} axisLine={false} tick={{ fill: chart.tick, fontSize: 12 }} />
                      <Tooltip cursor={{ fill: chart.cursor }} content={(p) => <SeriesTooltip active={p.active} payload={p.payload} />} />
                      {series.map((s) => (
                        <Bar key={s.key} dataKey={s.key} name={s.name} fill={s.color} maxBarSize={24} radius={[4, 4, 0, 0]} />
                      ))}
                    </BarChart>
                  </ResponsiveContainer>
                </div>
                <details className="mt-3 text-sm">
                  <summary className="cursor-pointer font-medium text-primary">Ver datos en tabla</summary>
                  <div className="mt-2">
                    <Table head={['Período', 'Dosis', 'Pacientes únicos']}>
                      {data.doseSeries.map((p) => (
                        <tr key={p.label}>
                          <td className="px-3 py-2">{p.label}</td>
                          <td className="px-3 py-2 tabular-nums">{fmt.format(p.doses)}</td>
                          <td className="px-3 py-2 tabular-nums">{fmt.format(p.uniquePatients)}</td>
                        </tr>
                      ))}
                    </Table>
                  </div>
                </details>
              </>
            ) : (
              <EmptyState>{query.isPending ? 'Cargando…' : 'Sin dosis registradas en el período.'}</EmptyState>
            )}
          </Card>

          <div className="grid gap-4 lg:grid-cols-2">
            <Card className="p-0">
              <CardHeader title="Distribución por biológico" description="Dosis aplicadas en el período" />
              {data && data.vaccineDistribution.length > 0 ? (
                <ul className="space-y-4 px-5 py-5">
                  {[...data.vaccineDistribution].sort((a, b) => b.doses - a.doses).map((v) => (
                    <li key={v.code ?? v.name} title={`${v.name}: ${fmt.format(v.doses)} dosis (${pct.format(v.percentage)}%)`}>
                      <div className="mb-1.5 flex items-baseline justify-between gap-3 text-[13px]">
                        <span className="truncate font-semibold text-ink">{v.name}</span>
                        <span className="shrink-0 font-mono text-xs text-muted">
                          {fmt.format(v.doses)} · {pct.format(v.percentage)}%
                        </span>
                      </div>
                      <div className="h-2 overflow-hidden rounded-full bg-canvas" aria-hidden>
                        <div className="h-full rounded-full bg-series-1" style={{ width: `${Math.max(1, (v.doses / maxDoses) * 100)}%` }} />
                      </div>
                      <span className="sr-only">{fmt.format(v.doses)} dosis, {pct.format(v.percentage)}%</span>
                    </li>
                  ))}
                </ul>
              ) : (
                <EmptyState>{query.isPending ? 'Cargando…' : 'Sin distribución disponible.'}</EmptyState>
              )}
            </Card>
            <Card className="p-0">
              <CardHeader title="Productividad por vacunador" description="Dosis y pacientes atendidos en el período" />
              {data && data.vaccinatorProductivity.length > 0 ? (
                <Table head={['Vacunador', 'Dosis', 'Pacientes']}>
                  {data.vaccinatorProductivity.map((v) => (
                    <tr key={v.vaccinatorId}>
                      <td className="px-3 py-2.5 font-medium">{v.name}</td>
                      <td className="px-3 py-2.5 tabular-nums">{fmt.format(v.doses)}</td>
                      <td className="px-3 py-2.5 tabular-nums">{fmt.format(v.uniquePatients)}</td>
                    </tr>
                  ))}
                </Table>
              ) : (
                <EmptyState>{query.isPending ? 'Cargando…' : 'Sin actividad registrada.'}</EmptyState>
              )}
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

interface TooltipEntry { dataKey?: unknown; name?: unknown; value?: unknown; color?: string; payload?: unknown }

function SeriesTooltip({ active, payload }: { active?: boolean; payload?: readonly TooltipEntry[] }) {
  if (!active || !payload?.length) return null
  const point = payload[0]?.payload as { title: string } | undefined
  return (
    <div className="rounded-lg border border-line bg-surface px-3 py-2 text-sm shadow-lg">
      <p className="mb-1 font-medium">{point?.title}</p>
      {payload.map((entry) => (
        <p key={String(entry.dataKey)} className="flex items-center gap-2 text-muted">
          <span className="size-2.5 rounded-sm" style={{ background: entry.color }} aria-hidden />
          {String(entry.name)}: <span className="font-medium text-ink tabular-nums">{fmt.format(Number(entry.value))}</span>
        </p>
      ))}
    </div>
  )
}
