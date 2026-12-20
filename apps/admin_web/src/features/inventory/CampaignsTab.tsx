import type { Schemas } from '../../api/client'
import { useState, type FormEvent } from 'react'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table, TableFooter } from '../../components/ui'
import { useOperationId } from '../../components/useOperationId'
import { formatDate } from '../../lib/dates'
import { useCampaigns, useInvPost, useParticipants } from './api'
import type { Campaign } from './types'
import { useVaccinators } from './useVaccinators'

export function CampaignsTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const campaigns = useCampaigns(institutionId)
  const post = useInvPost<Record<string, never>>(institutionId)
  const [creating, setCreating] = useState(false)
  const [team, setTeam] = useState<Campaign | null>(null)

  function finish(c: Campaign) {
    if (window.confirm(`¿Finalizar la jornada "${c.name}"? No se podrán asociar nuevas entregas.`)) {
      post.mutate({ resource: `campaigns/${encodeURIComponent(c.id)}/finish`, body: {} })
    }
  }

  return (
    <div className="space-y-4">
      {post.isError && <ErrorBanner message={post.error.message} />}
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
                  {canWrite && c.status === 'ACTIVE' && <Button variant="secondary" disabled={post.isPending} onClick={() => finish(c)}>Finalizar</Button>}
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
  const { active } = useVaccinators(institutionId)
  const post = useInvPost<Schemas['InvParticipantRequest']>(institutionId)
  const [vaccinatorId, setVaccinatorId] = useState('')
  const inTeam = new Set((participants.data ?? []).map((p) => p.id))

  return (
    <div className="space-y-4">
      {participants.isError && <ErrorBanner message={participants.error.message} onRetry={() => void participants.refetch()} />}
      <ul className="divide-y divide-line rounded-md border border-line">
        {participants.data?.map((p) => <li key={p.id} className="px-3 py-2 text-sm">{p.name}</li>)}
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
