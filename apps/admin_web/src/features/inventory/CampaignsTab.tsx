import type { Schemas } from '../../api/client'
import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table, TableFooter } from '../../components/ui'
import { useOperationId } from '../../components/useOperationId'
import { formatDate } from '../../lib/dates'
import { useCampaigns, useInvPost, useLiquidations, useParticipants } from './api'
import { liquidationStatusLabel, type Campaign } from './types'
import { useVaccinators } from './useVaccinators'

export function CampaignsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const campaigns = useCampaigns(institutionId)
  const [creating, setCreating] = useState(false)
  const [team, setTeam] = useState<Campaign | null>(null)
  const [finishing, setFinishing] = useState<Campaign | null>(null)

  return (
    <div className="space-y-4">
      <Card className="p-0">
        <CardHeader
          title="Jornadas"
          description="Jornadas intramurales y extramurales con su equipo de vacunadores."
          actions={canWrite && <Button onClick={() => setCreating(true)}>Nueva jornada</Button>}
        />
      {campaigns.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudieron consultar las jornadas: ${campaigns.error.message}`} onRetry={() => void campaigns.refetch()} /></div>
      ) : (
        <>
          <Table head={['Jornada', 'Lugar', 'Inicio', 'Fin', 'Estado', '']}>
            {[...(campaigns.data ?? [])].sort((a, b) => b.startsOn.localeCompare(a.startsOn)).map((c) => (
              <tr key={c.id}>
                <td className="px-3 py-2 font-medium">{c.name}</td>
                <td className="px-3 py-2">{c.location}</td>
                <td className="px-3 py-2">{formatDate(c.startsOn)}</td>
                <td className="px-3 py-2">{formatDate(c.endsOn)}</td>
                <td className="px-3 py-2"><StatusBadge status={c.status} /></td>
                <td className="space-x-2 whitespace-nowrap px-3 py-2 text-right">
                  <Button variant="secondary" onClick={() => setTeam(c)}>Equipo</Button>
                  {canWrite && c.status === 'ACTIVE' && <Button variant="secondary" onClick={() => setFinishing(c)}>Finalizar</Button>}
                </td>
              </tr>
            ))}
          </Table>
          {campaigns.isPending && <EmptyState>Cargando…</EmptyState>}
          {campaigns.data?.length === 0 && <EmptyState>No hay jornadas registradas.</EmptyState>}
        </>
      )}
        <TableFooter>{campaigns.data?.length ?? 0} jornadas</TableFooter>
      </Card>
      <Dialog open={creating} onClose={() => setCreating(false)} title="Nueva jornada">
        {creating && <CampaignForm institutionId={institutionId} onClose={() => setCreating(false)} />}
      </Dialog>
      <Dialog open={team !== null} onClose={() => setTeam(null)} title={`Equipo · ${team?.name ?? ''}`}>
        {team && <TeamPanel institutionId={institutionId} campaign={team} canWrite={canWrite} />}
      </Dialog>
      <Dialog open={finishing !== null} onClose={() => setFinishing(null)} title={`Finalizar · ${finishing?.name ?? ''}`}>
        {finishing && <FinishPanel institutionId={institutionId} campaign={finishing} onClose={() => setFinishing(null)} />}
      </Dialog>
    </div>
  )
}

/** Avisa quién no ha liquidado, sin bloquear: la liquidación abarca toda la custodia, no solo la jornada. */
function FinishPanel({ institutionId, campaign, onClose }: { institutionId: string; campaign: Campaign; onClose: () => void }) {
  const participants = useParticipants(institutionId, campaign.id)
  const liquidations = useLiquidations(institutionId, campaign.id)
  const post = useInvPost<Record<string, never>>(institutionId)
  const failed = participants.isError || liquidations.isError
  const settled = new Set((liquidations.data ?? []).filter((q) => q.status === 'CLOSED').map((q) => q.vaccinatorId))
  const missing = (participants.data ?? []).filter((p) => !settled.has(p.id))

  async function finish() {
    try {
      await post.mutateAsync({ resource: `campaigns/${encodeURIComponent(campaign.id)}/finish`, body: {} })
      onClose()
    } catch { /* post.error */ }
  }

  return (
    <div className="space-y-4 text-sm">
      <p className="text-muted">Al finalizar no se podrán asociar nuevas entregas a esta jornada.</p>
      {failed && <ErrorBanner message="No se pudo comprobar quién ha liquidado su custodia." onRetry={() => { void participants.refetch(); void liquidations.refetch() }} />}
      {!failed && participants.data && liquidations.data && missing.length > 0 && (
        <p className="rounded-lg bg-warning-container px-4 py-3 text-warning">
          {missing.map((p) => p.name).join(', ')}: sin liquidación cerrada para esta jornada. Puedes finalizar y liquidar después.
        </p>
      )}
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button disabled={post.isPending || (!failed && (participants.isPending || liquidations.isPending))} onClick={() => void finish()}>Finalizar jornada</Button>
      </div>
    </div>
  )
}

function CampaignForm({ institutionId, onClose }: { institutionId: string; onClose: () => void }) {
  const post = useInvPost<Schemas['InvCreateCampaignRequest']>(institutionId)
  const id = useOperationId()
  const [form, setForm] = useState({ name: '', location: '', startsOn: '', endsOn: '' })
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))
  const invalid = form.startsOn && form.endsOn && form.startsOn > form.endsOn

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    if (invalid) return
    try {
      await post.mutateAsync({ resource: 'campaigns', body: { id: id.current, ...form, name: form.name.trim(), location: form.location.trim() } })
      onClose()
    } catch { /* post.error */ }
  }
  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <Field label="Nombre *"><Input required maxLength={200} value={form.name} onChange={set('name')} /></Field>
      <Field label="Lugar *"><Input required maxLength={200} value={form.location} onChange={set('location')} /></Field>
      <Field label="Inicio *"><Input required type="date" value={form.startsOn} onChange={set('startsOn')} /></Field>
      <Field label="Fin *"><Input required type="date" min={form.startsOn} value={form.endsOn} onChange={set('endsOn')} /></Field>
      <div className="sm:col-span-2">
        {invalid && <p className="text-sm text-danger">La fecha de inicio debe ser anterior al fin.</p>}
        {post.isError && <ErrorBanner message={post.error.message} />}
      </div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>Crear</Button>
      </div>
    </form>
  )
}

function TeamPanel({ institutionId, campaign, canWrite }: { institutionId: string; campaign: Campaign; canWrite: boolean }) {
  const participants = useParticipants(institutionId, campaign.id)
  const liquidations = useLiquidations(institutionId, campaign.id)
  // La lista viene de la más reciente a la más antigua; un conteo anulado no cuenta.
  const statusOf = (id: string) => liquidations.data?.find((q) => q.vaccinatorId === id && q.status !== 'CANCELLED')?.status
  const { active } = useVaccinators(institutionId)
  const post = useInvPost<Schemas['InvParticipantRequest']>(institutionId)
  const [vaccinatorId, setVaccinatorId] = useState('')
  const inTeam = new Set((participants.data ?? []).map((p) => p.id))

  return (
    <div className="space-y-4">
      {participants.isError && <ErrorBanner message={participants.error.message} onRetry={() => void participants.refetch()} />}
      <ul className="divide-y divide-line rounded-md border border-line">
        {participants.data?.map((p) => (
          <li key={p.id} className="flex items-center justify-between gap-2 px-3 py-2 text-sm">
            {p.name}
            {liquidations.data && (statusOf(p.id)
              ? <StatusBadge status={statusOf(p.id)} label={`Liquidación: ${liquidationStatusLabel[statusOf(p.id)!]!.toLowerCase()}`} />
              : <span className="text-xs text-muted">Sin liquidar</span>)}
          </li>
        ))}
        {participants.data?.length === 0 && <li className="px-3 py-2 text-sm text-muted">Sin participantes.</li>}
      </ul>
      {canWrite && campaign.status === 'ACTIVE' && (
        <form
          className="flex gap-2"
          onSubmit={(e) => {
            e.preventDefault()
            post.mutate({ resource: `campaigns/${encodeURIComponent(campaign.id)}/participants`, body: { vaccinatorId } }, { onSuccess: () => setVaccinatorId('') })
          }}
        >
          <Select value={vaccinatorId} onChange={(e) => setVaccinatorId(e.target.value)} className="flex-1" aria-label="Vacunador">
            <option value="">Agregar vacunador…</option>
            {active.filter((v) => !inTeam.has(v.id ?? '')).map((v) => <option key={v.id} value={v.id}>{v.fullName}</option>)}
          </Select>
          <Button type="submit" disabled={!vaccinatorId || post.isPending}>Agregar</Button>
        </form>
      )}
      {post.isError && <ErrorBanner message={post.error.message} />}
    </div>
  )
}
