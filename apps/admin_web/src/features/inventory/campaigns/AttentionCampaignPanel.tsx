import { useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { EmptyState, ErrorBanner, Field, Input, Select } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { formatDateTime } from '../../../lib/dates'
import { useAttentionCampaign, useCampaignDetail, useCampaigns, useInvPost } from '../api'
import type { AttentionCampaign } from '../types'

/** Jornada de una atención, su historial y, con permiso, la corrección. No toca la atención clínica ni las existencias. */
export function AttentionCampaignPanel({ institutionId, attentionId, canWrite, onClose }: {
  institutionId: string
  attentionId: string
  canWrite: boolean
  onClose: () => void
}) {
  const link = useAttentionCampaign(institutionId, attentionId)
  if (link.isError) return <ErrorBanner message={`No se pudo consultar la jornada: ${link.error.message}`} onRetry={() => void link.refetch()} />
  if (!link.data) return <EmptyState>Cargando…</EmptyState>
  const a = link.data
  return (
    <div className="space-y-5 text-sm">
      <p>
        <span className="text-muted">Jornada actual: </span>
        <strong>{describe(a.campaignName, a.placeName)}</strong>
      </p>
      {a.changes.length > 0 && (
        <section>
          <h3 className="mb-2 font-semibold">Historial</h3>
          <ul className="divide-y divide-line rounded-md border border-line">
            {a.changes.map((c) => (
              <li key={c.id} className="space-y-0.5 px-3 py-2">
                {c.kind === 'UNRESOLVED'
                  ? <p>{c.note}</p>
                  : <p>{describe(c.previousCampaignName, c.previousPlaceName)} → {describe(c.campaignName, c.placeName)}: «{c.note}»</p>}
                <p className="text-xs text-muted">{c.kind === 'UNRESOLVED' ? 'Al recibirla' : c.recordedByName} · {formatDateTime(c.recordedAt)}</p>
              </li>
            ))}
          </ul>
        </section>
      )}
      {canWrite
        ? <CorrectionForm key={`${a.campaignId ?? ''}/${a.placeId ?? ''}`} institutionId={institutionId} link={a} onClose={onClose} />
        : <div className="flex justify-end"><Button variant="secondary" onClick={onClose}>Cerrar</Button></div>}
    </div>
  )
}

const describe = (campaign?: string | null, place?: string | null) => (campaign ? [campaign, place].filter(Boolean).join(' · ') : 'Sin jornada')

function CorrectionForm({ institutionId, link, onClose }: { institutionId: string; link: AttentionCampaign; onClose: () => void }) {
  const campaigns = useCampaigns(institutionId)
  const save = useInvPost<Schemas['InvAttentionCampaignRequest']>(institutionId, 'PUT')
  const id = useOperationId()
  const [campaignId, setCampaign] = useState(link.campaignId ?? '')
  const [placeId, setPlace] = useState(link.placeId ?? '')
  const [note, setNote] = useState('')
  const same = campaignId === (link.campaignId ?? '') && placeId === (link.placeId ?? '')

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await save.mutateAsync({
        resource: `attention-campaigns/${encodeURIComponent(link.attentionId)}`,
        body: { id: id.current, campaignId: campaignId || null, placeId: placeId || null, note: note.trim() },
      })
      onClose()
    } catch { /* save.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="space-y-4 border-t border-line pt-4">
      <h3 className="font-semibold">Corregir</h3>
      <Field label="Jornada">
        <Select value={campaignId} onChange={(e) => { setCampaign(e.target.value); setPlace('') }}>
          <option value="">Sin jornada</option>
          {campaigns.data?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
        </Select>
      </Field>
      {campaigns.isError && <ErrorBanner message={campaigns.error.message} onRetry={() => void campaigns.refetch()} />}
      {campaignId && <PlaceSelect institutionId={institutionId} campaignId={campaignId} value={placeId} onChange={setPlace} />}
      <Field label="Motivo *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      <p className="text-xs text-muted">Solo cambia a qué jornada se suma. No modifica la atención, sus dosis ni las existencias.</p>
      {save.isError && <ErrorBanner message={save.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={same || !note.trim() || save.isPending}>Guardar corrección</Button>
      </div>
    </form>
  )
}

function PlaceSelect({ institutionId, campaignId, value, onChange }: { institutionId: string; campaignId: string; value: string; onChange: (id: string) => void }) {
  const detail = useCampaignDetail(institutionId, campaignId)
  if (detail.isError) return <ErrorBanner message={`No se pudieron consultar los lugares: ${detail.error.message}`} onRetry={() => void detail.refetch()} />
  return (
    <Field label="Lugar">
      <Select value={detail.data ? value : ''} disabled={!detail.data} onChange={(e) => onChange(e.target.value)}>
        <option value="">{detail.data ? 'Sin indicar' : 'Cargando…'}</option>
        {detail.data?.places.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
      </Select>
    </Field>
  )
}
