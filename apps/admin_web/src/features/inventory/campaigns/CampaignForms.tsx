import { useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { EmptyState, ErrorBanner, Field, Input } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { useCampaignDetail, useInvPost, usePlaces } from '../api'
import type { CampaignDetail } from '../types'
import { attentionsOutside } from './labels'

/** Crea la jornada, o edita `campaign` mientras siga activa. */
export function CampaignForm({ institutionId, campaign, onClose }: { institutionId: string; campaign?: CampaignDetail; onClose: () => void }) {
  const save = useInvPost<Schemas['InvCampaignPlanRequest']>(institutionId, 'PUT')
  const places = usePlaces(institutionId)
  const newId = useOperationId()
  const original = campaign?.places ?? []
  // El texto derivado de los lugares no se copia: se vuelve a armar si cambian.
  const derived = original.map((p) => p.name).join(', ')
  const [form, setForm] = useState({
    name: campaign?.name ?? '',
    location: campaign && campaign.location !== derived ? campaign.location : '',
    startsOn: campaign?.startsOn ?? '',
    endsOn: campaign?.endsOn ?? '',
    goalPeople: campaign?.goalPeople?.toString() ?? '',
  })
  const [placeIds, setPlaceIds] = useState<string[]>(original.map((p) => p.id))
  const set = (k: keyof typeof form) => (e: { target: { value: string } }) => setForm((f) => ({ ...f, [k]: e.target.value }))
  const invalid = Boolean(form.startsOn && form.endsOn && form.startsOn > form.endsOn)
  const outside = campaign && form.startsOn && form.endsOn && !invalid ? attentionsOutside(campaign.days, form.startsOn, form.endsOn) : 0
  const options = (places.data ?? []).filter((p) => p.active || placeIds.includes(p.id) || original.some((o) => o.id === p.id))
  const needsPlace = placeIds.length === 0 && !form.location.trim()

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    if (invalid || needsPlace) return
    try {
      await save.mutateAsync({
        resource: `campaigns/${encodeURIComponent(campaign?.id ?? newId.current)}`,
        body: {
          name: form.name.trim(), location: form.location.trim() || null, startsOn: form.startsOn, endsOn: form.endsOn,
          goalPeople: form.goalPeople ? Number(form.goalPeople) : null, placeIds,
        },
      })
      onClose()
    } catch { /* save.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <Field label="Nombre *"><Input required maxLength={200} value={form.name} onChange={set('name')} /></Field>
      <Field label="Meta de personas"><Input type="number" min={1} step={1} value={form.goalPeople} onChange={set('goalPeople')} placeholder="Opcional" /></Field>
      <Field label="Inicio *"><Input required type="date" value={form.startsOn} onChange={set('startsOn')} /></Field>
      <Field label="Fin *"><Input required type="date" min={form.startsOn} value={form.endsOn} onChange={set('endsOn')} /></Field>
      <fieldset className="space-y-2 sm:col-span-2">
        <legend className="text-xs font-semibold tracking-[0.2px] text-muted">Lugares</legend>
        {places.isError ? (
          <ErrorBanner message={`No se pudieron consultar los lugares: ${places.error.message}`} onRetry={() => void places.refetch()} />
        ) : places.isPending ? (
          <p className="text-sm text-muted">Cargando…</p>
        ) : options.length === 0 ? (
          <p className="text-sm text-muted">Aún no hay lugares registrados. Puedes describir el lugar abajo y agregarlos después.</p>
        ) : (
          <div className="max-h-48 space-y-1 overflow-y-auto rounded-lg border border-line p-3">
            {options.map((p) => (
              <label key={p.id} className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={placeIds.includes(p.id)}
                  onChange={(e) => setPlaceIds((ids) => (e.target.checked ? [...ids, p.id] : ids.filter((id) => id !== p.id)))}
                />
                {p.name} <span className="text-muted">· {p.municipalityName}{!p.active && ' · desactivado'}</span>
              </label>
            ))}
          </div>
        )}
      </fieldset>
      <div className="sm:col-span-2">
        <Field label="Descripción del lugar"><Input maxLength={200} value={form.location} onChange={set('location')} placeholder={placeIds.length > 0 ? 'Si la dejas vacía se usan los lugares elegidos' : 'Obligatoria si no eliges lugares'} /></Field>
      </div>
      <div className="space-y-2 sm:col-span-2">
        {invalid && <p className="text-sm text-danger">La fecha de inicio debe ser anterior al fin.</p>}
        {outside > 0 && (
          <p className="rounded-lg bg-warning-container px-4 py-3 text-sm text-warning">
            {outside === 1 ? '1 atención ya registrada queda' : `${outside} atenciones ya registradas quedan`} fuera de estas fechas. Siguen en la jornada, con un aviso.
          </p>
        )}
        {save.isError && <ErrorBanner message={save.error.message} />}
      </div>
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={save.isPending || invalid || needsPlace}>{campaign ? 'Guardar' : 'Crear'}</Button>
      </div>
    </form>
  )
}

/** Avisa quién no ha liquidado, sin bloquear: la liquidación abarca toda la custodia, no solo la jornada. */
export function FinishPanel({ institutionId, campaignId, onClose }: { institutionId: string; campaignId: string; onClose: () => void }) {
  const detail = useCampaignDetail(institutionId, campaignId)
  const post = useInvPost<Record<string, never>>(institutionId)
  const missing = (detail.data?.team ?? []).filter((m) => m.accounts === 'PENDING' || m.accounts === 'OUTDATED')

  async function finish() {
    try {
      await post.mutateAsync({ resource: `campaigns/${encodeURIComponent(campaignId)}/finish`, body: {} })
      onClose()
    } catch { /* post.error */ }
  }

  if (detail.isPending) return <EmptyState>Cargando…</EmptyState>
  return (
    <div className="space-y-4 text-sm">
      <p className="text-muted">
        No se puede reabrir ni asociar nuevas entregas. Las atenciones que aún estén en teléfonos sin conexión sí se sumarán al sincronizar.
      </p>
      {detail.isError && <ErrorBanner message="No se pudo comprobar quién ha liquidado su custodia." onRetry={() => void detail.refetch()} />}
      {missing.length > 0 && (
        <p className="rounded-lg bg-warning-container px-4 py-3 text-warning">
          Sin liquidación al día para esta jornada: {missing.map((m) => m.name).join(', ')}. Puedes finalizar y liquidar después.
        </p>
      )}
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button disabled={post.isPending} onClick={() => void finish()}>Finalizar jornada</Button>
      </div>
    </div>
  )
}
