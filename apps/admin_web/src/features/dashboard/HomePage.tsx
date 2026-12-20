import { useMemo } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { ArrowRight, CalendarCheck, Syringe, UserCheck, Users } from 'lucide-react'
import { useLots } from '../inventory/api'
import { summarizeLots, type LotAlertKind } from '../inventory/lotSummary'
import { api, unwrap, type Schemas } from '../../api/client'
import { useSignedIn } from '../../auth/SignedInContext'
import { isSuperAdmin } from '../../auth/roles'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { StatTile } from '../../components/StatTile'
import { Card, CardHeader, EmptyState, ErrorBanner, Pill, Table, type Tone } from '../../components/ui'
import { dayRangeToInstants, formatDate, formatDateTime, toInputDate } from '../../lib/dates'
import { useUsers } from '../users/api'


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

      <section className="mb-4 grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatTile icon={Users} label="Pacientes atendidos" hint="Acumulado" value={summary.data?.patientsAttended} failed={summary.isError} />
        <StatTile icon={Syringe} label="Dosis aplicadas" hint="Acumulado" value={summary.data?.dosesApplied} failed={summary.isError} />
        {!superAdmin && (
          <>
            <StatTile icon={CalendarCheck} label="Dosis de hoy" hint="Según reportes del día" value={todayDoses.data?.dosesCount} failed={todayDoses.isError} />
            <StatTile icon={UserCheck} label="Vacunadores activos" hint="Estado en el directorio" value={activeVaccinators} failed={users.isError} />
          </>
        )}
      </section>

      {summary.isError && (
        <div className="mb-4">
          <ErrorBanner message={`Indicadores no disponibles: ${summary.error.message}`} onRetry={() => void summary.refetch()} />
        </div>
      )}

      {!superAdmin && (
        <div className="grid items-start gap-4 xl:grid-cols-3">
        <Card className="p-0 xl:col-span-2">
          <CardHeader
            title="Últimos registros"
            actions={
              <Link to="/historial" className="inline-flex items-center gap-1 text-sm font-medium text-primary hover:underline">
                Ver historial <ArrowRight size={14} aria-hidden />
              </Link>
            }
          />
          {recent.isError ? (
            <div className="p-4"><ErrorBanner message="No se pudieron cargar los últimos registros." onRetry={() => void recent.refetch()} /></div>
          ) : (
            <>
              <Table head={['Fecha', 'Paciente', 'Biológico']}>
                {recent.data?.map((r) => (
                  <tr key={r.id}>
                    <td className="whitespace-nowrap px-3 py-3">{formatDateTime(r.timestamp)}</td>
                    <td className="px-3 py-3 font-semibold">{r.patientName}</td>
                    <td className="px-3 py-3">{r.vaccineName ?? '—'}</td>
                  </tr>
                ))}
              </Table>
              {recent.isPending && <EmptyState>Cargando…</EmptyState>}
              {recent.data?.length === 0 && <EmptyState>Aún no hay atenciones registradas.</EmptyState>}
            </>
          )}
        </Card>
        {institutionId && <InventoryAlerts institutionId={institutionId} />}
        </div>
      )}
    </>
  )
}

const alertStyle: Record<LotAlertKind, { label: string; tone: Tone; text: (vials: number, date: string) => string }> = {
  expired: { label: 'Vencido', tone: 'critical', text: (v, d) => `${v} frascos en depósito vencieron el ${d}.` },
  expiring: { label: 'Por vencer', tone: 'warning', text: (v, d) => `${v} frascos vencen el ${d}. Priorizar su uso.` },
  empty: { label: 'Sin existencias', tone: 'neutral', text: (_v, d) => `Lote vigente hasta el ${d} sin frascos en depósito.` },
}

/** Alertas de lotes del depósito; si el rol no puede consultar inventario, el panel no se muestra. */
function InventoryAlerts({ institutionId }: { institutionId: string }) {
  const lots = useLots(institutionId)
  const today = toInputDate(new Date())
  const alerts = useMemo(() => (lots.data ? summarizeLots(lots.data, today).alerts : []), [lots.data, today])
  if (lots.isError) return null
  return (
    <Card className="p-0">
      <CardHeader
        title="Alertas de inventario"
        actions={
          <Link to="/inventario" className="inline-flex items-center gap-1 text-sm font-medium text-primary hover:underline">
            Ver todas <ArrowRight size={14} aria-hidden />
          </Link>
        }
      />
      {lots.isPending ? (
        <EmptyState>Cargando…</EmptyState>
      ) : alerts.length === 0 ? (
        <EmptyState>Sin lotes vencidos, por vencer ni agotados.</EmptyState>
      ) : (
        <ul className="divide-y divide-line">
          {alerts.slice(0, 5).map(({ lot, kind }) => {
            const style = alertStyle[kind]
            return (
              <li key={lot.id} className="px-5 py-3">
                <div className="flex items-start justify-between gap-3">
                  <p className="text-sm font-semibold text-ink">{lot.vaccineName}</p>
                  <Pill tone={style.tone}>{style.label}</Pill>
                </div>
                <p className="mt-0.5 font-mono text-xs text-muted">Lote {lot.lotNumber}</p>
                <p className="mt-1 text-[13px] text-muted">{style.text(lot.availableVials, formatDate(lot.expiresOn))}</p>
              </li>
            )
          })}
        </ul>
      )}
      {alerts.length > 5 && <p className="border-t border-line px-5 py-3 text-xs text-muted">{alerts.length - 5} alertas más en Inventario.</p>}
    </Card>
  )
}

