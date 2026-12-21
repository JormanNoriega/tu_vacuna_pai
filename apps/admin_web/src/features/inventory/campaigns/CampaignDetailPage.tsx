import { lazy, Suspense, useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router-dom'
import type { Schemas } from '../../../api/client'
import { useSignedIn } from '../../../auth/SignedInContext'
import { hasPermission } from '../../../auth/roles'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { PageHeader } from '../../../components/PageHeader'
import { Card, CardHeader, EmptyState, ErrorBanner, Select, StatusBadge, Table } from '../../../components/ui'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useCampaignAttentions, useCampaignDetail, useInvPost } from '../api'
import type { CampaignDetail, CampaignMember } from '../types'
import { useVaccinators } from '../useVaccinators'
import { AttentionCampaignPanel } from './AttentionCampaignPanel'
import { CampaignForm, FinishPanel } from './CampaignForms'
import { accountsTone, campaignAccountsLabel, memberAccountsLabel, noticeLabel, placeKindLabel } from './labels'

const PlaceMap = lazy(() => import('./PlaceMap'))
const linkClass = 'inline-flex h-10 items-center rounded-lg border border-line-strong bg-surface px-4 text-sm font-semibold text-ink transition-colors duration-100 hover:border-primary/40 hover:bg-primary-soft/60'

export function CampaignDetailPage() {
  const { campaignId = '' } = useParams()
  const { me } = useSignedIn()
  const institutionId = me.institution?.id ?? ''
  const canWrite = hasPermission(me, 'INVENTORY_WRITE')
  const canSeeAttentions = hasPermission(me, 'ATTENTION_READ')
  const detail = useCampaignDetail(institutionId, campaignId)
  const [dialog, setDialog] = useState<'edit' | 'finish' | null>(null)
  const [attention, setAttention] = useState<string | null>(null)
  const c = detail.data
  const open = c?.status === 'ACTIVE'
  const inspect = canSeeAttentions ? setAttention : undefined

  return (
    <>
      <PageHeader
        title={c?.name ?? 'Jornada'}
        description={c ? `${c.location} · ${formatDate(c.startsOn)} a ${formatDate(c.endsOn)}` : undefined}
        actions={
          <>
            <Link to="/entregas?tab=jornadas" className={linkClass}>← Volver a jornadas</Link>
            {open && canWrite && <Button variant="secondary" onClick={() => setDialog('edit')}>Editar</Button>}
            {open && canWrite && <Button onClick={() => setDialog('finish')}>Finalizar</Button>}
          </>
        }
      />
      {detail.isError ? (
        <ErrorBanner message={`No se pudo consultar la jornada: ${detail.error.message}`} onRetry={() => void detail.refetch()} />
      ) : !c ? (
        <EmptyState>Cargando…</EmptyState>
      ) : (
        <div className="space-y-4">
          <Summary campaign={c} />
          <Notices campaign={c} onInspect={inspect} />
          <Team key={c.places.map((p) => p.id).join()} institutionId={institutionId} campaign={c} canWrite={canWrite && open === true} />
          <Places campaign={c} />
          <Progress campaign={c} />
          {canSeeAttentions && <Attentions institutionId={institutionId} campaignId={c.id} onInspect={setAttention} />}
        </div>
      )}
      <Dialog open={dialog === 'edit'} onClose={() => setDialog(null)} title="Editar jornada">
        {dialog === 'edit' && c && <CampaignForm institutionId={institutionId} campaign={c} onClose={() => setDialog(null)} />}
      </Dialog>
      <Dialog open={dialog === 'finish'} onClose={() => setDialog(null)} title={`Finalizar · ${c?.name ?? ''}`}>
        {dialog === 'finish' && c && <FinishPanel institutionId={institutionId} campaignId={c.id} onClose={() => setDialog(null)} />}
      </Dialog>
      <Dialog open={attention !== null} onClose={() => setAttention(null)} title="Jornada de la atención">
        {attention && <AttentionCampaignPanel institutionId={institutionId} attentionId={attention} canWrite={canWrite} onClose={() => setAttention(null)} />}
      </Dialog>
    </>
  )
}

function Summary({ campaign: c }: { campaign: CampaignDetail }) {
  const t = c.totals
  return (
    <Card>
      <div className="mb-4 flex flex-wrap items-center gap-2">
        <StatusBadge status={c.status} label={c.status === 'ACTIVE' ? 'Activa' : 'Finalizada'} />
        {c.status !== 'ACTIVE' && <StatusBadge status={accountsTone[c.accounts]} label={campaignAccountsLabel[c.accounts]} />}
        {c.finishedAt && <span className="text-xs text-muted">Finalizó {c.finishedByName ?? '—'}, {formatDateTime(c.finishedAt)}</span>}
      </div>
      <dl className="grid gap-4 sm:grid-cols-3">
        <Figure label="Atenciones" value={t.attentions} />
        <Figure label="Personas" value={t.people} hint={c.goalPeople ? `${Math.round((t.people / c.goalPeople) * 100)} % de la meta de ${c.goalPeople}` : undefined} />
        <Figure label="Dosis aplicadas" value={t.doses} />
      </dl>
      <dl className="mt-4 grid gap-4 border-t border-line pt-4 sm:grid-cols-3">
        <Figure label="Frascos entregados" value={t.deliveredVials} />
        <Figure label="Frascos recibidos" value={t.receivedVials} />
        <Figure label="Frascos consumidos" value={t.consumedVials ?? 'No disponible'} hint={t.consumedVials == null ? 'El consumo aún no está activo' : 'Solo vacunas monodosis'} />
      </dl>
      {(t.pendingIncidents > 0 || t.dosesWithoutEffect > 0 || t.multidosePending > 0) && (
        <p className="mt-4 text-sm text-muted">
          Dosis por conciliar: <strong className="text-ink">{t.pendingIncidents}</strong> · Sin efecto en existencias: <strong className="text-ink">{t.dosesWithoutEffect}</strong> · Multidosis pendientes: <strong className="text-ink">{t.multidosePending}</strong>
          {t.pendingIncidents > 0 && <> · <Link to="/entregas?tab=conciliacion" className="font-medium text-primary hover:underline">Conciliar</Link></>}
        </p>
      )}
      <p className="mt-4 text-xs text-muted">
        {c.lastRecordAt ? `Última atención recibida: ${formatDateTime(c.lastRecordAt)}.` : 'Aún no se reciben atenciones.'} Puede haber teléfonos sin sincronizar.
        {' '}Los frascos entregados pueden usarse fuera de la jornada; el saldo real lo da la liquidación.
      </p>
    </Card>
  )
}

function Figure({ label, value, hint }: { label: string; value: ReactNode; hint?: string }) {
  return (
    <div>
      <dt className="text-xs text-muted">{label}</dt>
      <dd className="text-xl font-bold tabular-nums">{value}</dd>
      {hint && <dd className="text-xs text-muted">{hint}</dd>}
    </div>
  )
}

function Notices({ campaign, onInspect }: { campaign: CampaignDetail; onInspect?: (id: string) => void }) {
  if (campaign.noticeCount === 0) return null
  return (
    <Card className="p-0">
      <CardHeader title={`Avisos (${campaign.noticeCount})`} description="Estas atenciones están guardadas y suman en la jornada. Revisa si pertenecen a ella." />
      <NoticeTable notices={campaign.notices} onInspect={onInspect} />
    </Card>
  )
}

export function NoticeTable({ notices, onInspect }: { notices: CampaignDetail['notices']; onInspect?: (id: string) => void }) {
  return (
    <Table head={['Atención', 'Fecha', 'Vacunador', 'Aviso', '']}>
      {notices.map((n) => (
        <tr key={`${n.attentionId}/${n.kind}`}>
          <td className="px-3 py-2 tabular-nums">{n.consecutive ?? '—'}</td>
          <td className="px-3 py-2">{formatDateTime(n.attentionDate)}</td>
          <td className="px-3 py-2">{n.vaccinatorName}</td>
          <td className="px-3 py-2">{noticeLabel[n.kind]}</td>
          <td className="px-3 py-2 text-right">{onInspect && <Button variant="secondary" onClick={() => onInspect(n.attentionId)}>Revisar</Button>}</td>
        </tr>
      ))}
    </Table>
  )
}

function Team({ institutionId, campaign, canWrite }: { institutionId: string; campaign: CampaignDetail; canWrite: boolean }) {
  const { active } = useVaccinators(institutionId)
  const add = useInvPost<Schemas['InvCampaignCoverageRequest']>(institutionId, 'PUT')
  const remove = useInvPost<undefined>(institutionId, 'DELETE')
  const [vaccinatorId, setVaccinatorId] = useState('')
  const [covering, setCovering] = useState<CampaignMember | null>(null)
  const inTeam = new Set(campaign.team.filter((m) => m.inTeam).map((m) => m.vaccinatorId))
  const placeName = new Map(campaign.places.map((p) => [p.id, p.name]))
  const path = (id: string) => `campaigns/${encodeURIComponent(campaign.id)}/participants/${encodeURIComponent(id)}`

  return (
    <Card className="p-0">
      <CardHeader
        title="Equipo"
        description="Lugares a cargo, lo registrado y el estado de sus cuentas."
        actions={canWrite && (
          <form
            className="flex gap-2"
            onSubmit={(e) => {
              e.preventDefault()
              add.mutate({ resource: path(vaccinatorId), body: { placeIds: [] } }, { onSuccess: () => setVaccinatorId('') })
            }}
          >
            <Select value={vaccinatorId} onChange={(e) => setVaccinatorId(e.target.value)} aria-label="Vacunador">
              <option value="">Agregar vacunador…</option>
              {active.filter((v) => !inTeam.has(v.id ?? '')).map((v) => <option key={v.id} value={v.id}>{v.fullName}</option>)}
            </Select>
            <Button type="submit" disabled={!vaccinatorId || add.isPending}>Agregar</Button>
          </form>
        )}
      />
      {(add.isError || remove.isError) && <div className="p-4"><ErrorBanner message={(add.error ?? remove.error)!.message} /></div>}
      <Table head={['Vacunador', 'Lugares', 'Atenciones', 'Personas', 'Dosis', 'Frascos recibidos', 'Cuentas', '']}>
        {campaign.team.map((m) => (
          <tr key={m.vaccinatorId}>
            <td className="px-3 py-2 font-medium">{m.name}{!m.inTeam && <span className="block text-xs font-normal text-muted">No está en el equipo</span>}</td>
            <td className="px-3 py-2">{m.placeIds.map((id) => placeName.get(id)).filter(Boolean).join(', ') || '—'}</td>
            <td className="px-3 py-2 tabular-nums">{m.attentions}</td>
            <td className="px-3 py-2 tabular-nums">{m.people}</td>
            <td className="px-3 py-2 tabular-nums">{m.doses}</td>
            <td className="px-3 py-2 tabular-nums">{m.receivedVials} de {m.deliveredVials}{m.pendingReceipt && <span className="block text-xs text-warning">Falta confirmar recepción</span>}</td>
            <td className="px-3 py-2">
              {m.accounts === 'NOT_NEEDED' ? <span className="text-xs text-muted">{memberAccountsLabel.NOT_NEEDED}</span> : <StatusBadge status={accountsTone[m.accounts]} label={memberAccountsLabel[m.accounts]} />}
            </td>
            <td className="space-x-2 whitespace-nowrap px-3 py-2 text-right">
              {canWrite && m.inTeam && campaign.places.length > 0 && <Button variant="secondary" aria-label={`Lugares de ${m.name}`} onClick={() => setCovering(m)}>Lugares</Button>}
              {canWrite && m.removable && (
                <Button
                  variant="secondary"
                  aria-label={`Retirar a ${m.name}`}
                  disabled={remove.isPending}
                  onClick={() => { if (window.confirm(`¿Retirar a ${m.name} de la jornada?`)) remove.mutate({ resource: path(m.vaccinatorId), body: undefined }) }}
                >
                  Retirar
                </Button>
              )}
            </td>
          </tr>
        ))}
      </Table>
      {campaign.team.length === 0 && <EmptyState>Sin participantes.</EmptyState>}
      <Dialog open={covering !== null} onClose={() => setCovering(null)} title={`Lugares · ${covering?.name ?? ''}`}>
        {covering && <CoverageForm institutionId={institutionId} campaign={campaign} member={covering} resource={path(covering.vaccinatorId)} onClose={() => setCovering(null)} />}
      </Dialog>
    </Card>
  )
}

function CoverageForm({ institutionId, campaign, member, resource, onClose }: {
  institutionId: string
  campaign: CampaignDetail
  member: CampaignMember
  resource: string
  onClose: () => void
}) {
  const save = useInvPost<Schemas['InvCampaignCoverageRequest']>(institutionId, 'PUT')
  const [ids, setIds] = useState(member.placeIds)
  return (
    <form
      className="space-y-4"
      onSubmit={(e) => {
        e.preventDefault()
        save.mutate({ resource, body: { placeIds: ids } }, { onSuccess: onClose })
      }}
    >
      <p className="text-sm text-muted">Orienta al vacunador y propone el lugar en su teléfono. Puede atender también en los demás.</p>
      <div className="space-y-1">
        {campaign.places.map((p) => (
          <label key={p.id} className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={ids.includes(p.id)} onChange={(e) => setIds((all) => (e.target.checked ? [...all, p.id] : all.filter((id) => id !== p.id)))} />
            {p.name}
          </label>
        ))}
      </div>
      {save.isError && <ErrorBanner message={save.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={save.isPending}>Guardar</Button>
      </div>
    </form>
  )
}

function Places({ campaign }: { campaign: CampaignDetail }) {
  const nameOf = new Map(campaign.team.map((m) => [m.vaccinatorId, m.name]))
  const points = campaign.places.flatMap((p) =>
    p.latitude == null || p.longitude == null ? [] : [{ id: p.id, label: `${p.name} · ${p.attentions}`, latitude: p.latitude, longitude: p.longitude, active: p.attentions > 0 }])
  const placed = campaign.places.reduce((sum, p) => sum + p.attentions, 0)
  const unplaced = campaign.totals.attentions - placed
  return (
    <Card className="p-0">
      <CardHeader title="Lugares" description="El mapa muestra el punto de referencia de cada lugar y sus atenciones, nunca la ubicación de un paciente." />
      {campaign.places.length === 0 ? (
        <EmptyState>La jornada no tiene lugares asignados.</EmptyState>
      ) : (
        <>
          {points.length > 0 && <div className="p-4"><Suspense fallback={<EmptyState>Cargando mapa…</EmptyState>}><PlaceMap points={points} /></Suspense></div>}
          <Table head={['Lugar', 'Municipio', 'A cargo de', 'Atenciones', 'Personas', 'Dosis']}>
            {campaign.places.map((p) => (
              <tr key={p.id}>
                <td className="px-3 py-2 font-medium">{p.name} <span className="font-normal text-muted">· {placeKindLabel[p.kind]}{p.latitude == null && ' · sin punto en el mapa'}</span></td>
                <td className="px-3 py-2">{p.municipalityName}, {p.departmentName}</td>
                <td className="px-3 py-2">{p.vaccinatorIds.map((id) => nameOf.get(id)).filter(Boolean).join(', ') || 'Sin asignar'}</td>
                <td className="px-3 py-2 tabular-nums">{p.attentions}</td>
                <td className="px-3 py-2 tabular-nums">{p.people}</td>
                <td className="px-3 py-2 tabular-nums">{p.doses}</td>
              </tr>
            ))}
          </Table>
          {unplaced > 0 && <p className="border-t border-line px-5 py-3 text-[13px] text-muted">{unplaced} {unplaced === 1 ? 'atención' : 'atenciones'} en otro lugar o sin indicar.</p>}
        </>
      )}
    </Card>
  )
}

function Progress({ campaign: c }: { campaign: CampaignDetail }) {
  if (c.days.length === 0) return null
  return (
    <div className="grid gap-4 lg:grid-cols-2">
      <Card className="p-0">
        <CardHeader title="Por día" />
        <Table head={['Día', 'Atenciones', 'Dosis']}>
          {c.days.map((d) => (
            <tr key={d.day}>
              <td className="px-3 py-2">{formatDate(d.day)}</td>
              <td className="px-3 py-2 tabular-nums">{d.attentions}</td>
              <td className="px-3 py-2 tabular-nums">{d.doses}</td>
            </tr>
          ))}
        </Table>
      </Card>
      <Card className="p-0">
        <CardHeader title="Dosis por vacuna" />
        <Table head={['Vacuna', 'Dosis']}>
          {c.vaccines.map((v) => (
            <tr key={v.vaccineName}>
              <td className="px-3 py-2">{v.vaccineName}</td>
              <td className="px-3 py-2 tabular-nums">{v.doses}</td>
            </tr>
          ))}
        </Table>
      </Card>
    </div>
  )
}

function Attentions({ institutionId, campaignId, onInspect }: { institutionId: string; campaignId: string; onInspect: (id: string) => void }) {
  const rows = useCampaignAttentions(institutionId, campaignId)
  return (
    <Card className="p-0">
      <CardHeader title="Atenciones" description="Hasta las 500 más recientes, incluidas las anuladas, que no suman en las cifras." />
      {rows.isError ? (
        <div className="p-4"><ErrorBanner message={rows.error.message} onRetry={() => void rows.refetch()} /></div>
      ) : (
        <>
          <Table head={['Atención', 'Fecha', 'Vacunador', 'Lugar', 'Dosis', 'Estado', '']}>
            {rows.data?.map((a) => (
              <tr key={a.id}>
                <td className="px-3 py-2 tabular-nums">{a.consecutive ?? '—'}</td>
                <td className="px-3 py-2">{formatDateTime(a.attentionDate)}</td>
                <td className="px-3 py-2">{a.vaccinatorName}</td>
                <td className="px-3 py-2">{a.placeName ?? 'Sin indicar'}</td>
                <td className="px-3 py-2 tabular-nums">{a.doses}</td>
                <td className="px-3 py-2"><StatusBadge status={a.status} /></td>
                <td className="px-3 py-2 text-right"><Button variant="secondary" onClick={() => onInspect(a.id)}>Jornada</Button></td>
              </tr>
            ))}
          </Table>
          {rows.isPending && <EmptyState>Cargando…</EmptyState>}
          {rows.data?.length === 0 && <EmptyState>Aún no hay atenciones en esta jornada.</EmptyState>}
        </>
      )}
    </Card>
  )
}
