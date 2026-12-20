import { useMemo } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { ArrowRight, CalendarCheck, Syringe, UserCheck, Users } from 'lucide-react'
import { useExpiryAlerts } from '../inventory/api'
import type { DepotLot } from '../inventory/types'
import { api, unwrap, type Schemas } from '../../api/client'
import { useSignedIn } from '../../auth/SignedInContext'
import { isSuperAdmin } from '../../auth/roles'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { StatTile } from '../../components/StatTile'
import { Card, CardHeader, EmptyState, ErrorBanner, Pill, Table } from '../../components/ui'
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

/** Frascos de un lote por ubicación, para explicar dónde está lo que vence. */
function whereText(lot: DepotLot): string {
  const parts = [
    lot.availableVials > 0 && `${lot.availableVials} disponibles`,
    lot.quarantinedVials > 0 && `${lot.quarantinedVials} en cuarentena`,
    lot.inTransitVials > 0 && `${lot.inTransitVials} en tránsito`,
    lot.inCustodyVials > 0 && `${lot.inCustodyVials} con vacunadores`,
  ].filter(Boolean)
  return parts.join(' · ')
}

/**
 * Lotes vencidos o por vencer (umbrales del servidor) que aún tienen frascos en depósito,
 * cuarentena, tránsito o con vacunadores. Si el rol no puede consultar inventario, no se muestra.
 */
function InventoryAlerts({ institutionId }: { institutionId: string }) {
  const alerts = useExpiryAlerts(institutionId)
  if (alerts.isError) return null
  const rows = alerts.data ?? []
  return (
    <Card className="p-0">
      <CardHeader
        title="Vencimientos"
        actions={
          <Link to="/inventario" className="inline-flex items-center gap-1 text-sm font-medium text-primary hover:underline">
            Ver inventario <ArrowRight size={14} aria-hidden />
          </Link>
        }
      />
      {alerts.isPending ? (
        <EmptyState>Cargando…</EmptyState>
      ) : rows.length === 0 ? (
        <EmptyState>Sin lotes vencidos ni por vencer con frascos.</EmptyState>
      ) : (
        <ul className="divide-y divide-line">
          {rows.slice(0, 5).map((lot) => {
            const expired = lot.expiryLevel === 'EXPIRED'
            return (
              <li key={lot.id} className="px-5 py-3">
                <div className="flex items-start justify-between gap-3">
                  <p className="text-sm font-semibold text-ink">{lot.vaccineName}</p>
                  <Pill tone={expired ? 'critical' : lot.daysToExpiry <= 30 ? 'critical' : 'warning'}>
                    {expired ? 'Vencido' : `${lot.daysToExpiry} días`}
                  </Pill>
                </div>
                <p className="mt-0.5 font-mono text-xs text-muted">Lote {lot.lotNumber} · vence {formatDate(lot.expiresOn)}</p>
                <p className="mt-1 text-[13px] text-muted">{whereText(lot)}{expired ? '. Dar de baja o recoger.' : '. Priorizar su uso.'}</p>
              </li>
            )
          })}
        </ul>
      )}
      {rows.length > 5 && <p className="border-t border-line px-5 py-3 text-xs text-muted">{rows.length - 5} lotes más en Inventario.</p>}
    </Card>
  )
}

