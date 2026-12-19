import { useMemo } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { api, unwrap, type Schemas } from '../../api/client'
import { useSignedIn } from '../../auth/SignedInContext'
import { isSuperAdmin } from '../../auth/roles'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { Card, EmptyState, ErrorBanner, Table } from '../../components/ui'
import { dayRangeToInstants, formatDateTime, toInputDate } from '../../lib/dates'
import { useUsers } from '../users/api'

const fmt = new Intl.NumberFormat('es-CO')

export function HomePage() {
  const { me } = useSignedIn()
  const institutionId = me.institution?.id
  const superAdmin = isSuperAdmin(me)

  const summary = useQuery({
    queryKey: ['metrics', 'summary', institutionId],
    queryFn: () => unwrap<Schemas['MetricsSummary']>(api.GET('/metrics/summary')),
  })
  const today = useMemo(() => {
    const day = toInputDate(new Date())
    return dayRangeToInstants(day, day)
  }, [])
  const todayDoses = useQuery({
    queryKey: ['reports', 'summary', today.from, today.to, ''],
    queryFn: () =>
      unwrap<Schemas['RegistroDiarioSummary']>(api.GET('/reports/registro-diario/summary', { params: { query: today } })),
    enabled: !superAdmin,
  })
  const recent = useQuery({
    queryKey: ['metrics', 'recent', institutionId],
    queryFn: () => unwrap<Schemas['RecentRecord'][]>(api.GET('/metrics/recent')),
    enabled: !superAdmin,
  })
  const users = useUsers(superAdmin ? undefined : institutionId)
  const activeVaccinators = users.data?.filter((u) => u.status === 'ACTIVE' && u.roles?.includes('VACCINATOR')).length

  const refreshAll = () => {
    void summary.refetch()
    if (!superAdmin) {
      void todayDoses.refetch()
      void recent.refetch()
      void users.refetch()
    }
  }

  return (
    <>
      <PageHeader
        title={`Hola, ${me.fullName ?? ''}`.trim()}
        description={me.institution?.name}
        actions={<Button variant="secondary" onClick={refreshAll}>Actualizar</Button>}
      />

      <section className="mb-4 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <StatTile label="Pacientes atendidos" hint="Acumulado" value={summary.data?.patientsAttended} failed={summary.isError} />
        <StatTile label="Dosis aplicadas" hint="Acumulado" value={summary.data?.dosesApplied} failed={summary.isError} />
        {!superAdmin && (
          <>
            <StatTile label="Dosis de hoy" hint="Según reportes del día" value={todayDoses.data?.dosesCount} failed={todayDoses.isError} />
            <StatTile label="Vacunadores activos" hint="Estado en el directorio" value={activeVaccinators} failed={users.isError} />
          </>
        )}
      </section>

      {summary.isError && (
        <div className="mb-4">
          <ErrorBanner message={`Indicadores no disponibles: ${summary.error.message}`} onRetry={() => void summary.refetch()} />
        </div>
      )}

      {!superAdmin && (
        <Card className="p-0">
          <div className="flex items-center justify-between px-4 pt-4">
            <h2 className="font-semibold">Últimos registros</h2>
            <Link to="/historial" className="text-sm font-medium text-primary hover:underline">Ver historial</Link>
          </div>
          {recent.isError ? (
            <div className="p-4"><ErrorBanner message="No se pudieron cargar los últimos registros." onRetry={() => void recent.refetch()} /></div>
          ) : (
            <>
              <Table head={['Fecha', 'Paciente', 'Biológico']}>
                {recent.data?.map((r) => (
                  <tr key={r.id}>
                    <td className="whitespace-nowrap px-3 py-2">{formatDateTime(r.timestamp)}</td>
                    <td className="px-3 py-2">{r.patientName}</td>
                    <td className="px-3 py-2">{r.vaccineName ?? '—'}</td>
                  </tr>
                ))}
              </Table>
              {recent.isPending && <EmptyState>Cargando…</EmptyState>}
              {recent.data?.length === 0 && <EmptyState>Aún no hay atenciones registradas.</EmptyState>}
            </>
          )}
        </Card>
      )}
    </>
  )
}

/** `undefined` = cargando o sin dato; un fallo se muestra como "No disponible", nunca como cero. */
function StatTile({ label, hint, value, failed }: { label: string; hint: string; value: number | undefined; failed?: boolean }) {
  return (
    <div className="rounded-lg border border-line bg-surface p-5">
      <p className="text-sm text-muted">{label}</p>
      <p className="mt-2 text-3xl font-semibold tabular-nums text-ink">
        {failed ? <span className="text-base font-medium text-muted">No disponible</span> : value === undefined ? '—' : fmt.format(value)}
      </p>
      <p className="mt-1 text-xs text-muted">{hint}</p>
    </div>
  )
}
