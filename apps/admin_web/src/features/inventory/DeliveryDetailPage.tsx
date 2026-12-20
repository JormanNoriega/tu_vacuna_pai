import type { Schemas } from '../../api/client'
import { useState, type FormEvent, type ReactNode } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission } from '../../auth/roles'
import { Button } from '../../components/Button'
import { Dialog } from '../../components/Dialog'
import { PageHeader } from '../../components/PageHeader'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table } from '../../components/ui'
import { useOperationId } from '../../components/useOperationId'
import { formatDateTime } from '../../lib/dates'
import { useConciliation, useCustodyWorkflow, useDepotRegularizations, useDifferenceResolutions, useInvPost } from './api'
import { assignmentStatusLabel, custodyStateLabel, resolutionKindLabel, type DifferenceResolution } from './types'
import { useVaccinators } from './useVaccinators'

const reasonLabel: Record<string, string> = {
  NEGATIVE_PENDING_DIFFERENCE: 'Las cantidades registradas superan lo despachado.',
  RECEIPT_TOTAL_MISMATCH: 'La suma de recepciones no coincide con lo recibido registrado.',
  RESOLUTION_TOTAL_MISMATCH: 'La suma de resoluciones no coincide con lo resuelto registrado.',
  UNKNOWN_RESOLUTION_KIND: 'Hay un tipo de resolución no reconocido.',
  REGULARIZATION_EXCEEDS_RESOLUTION: 'Una regularización supera los frascos de su resolución.',
  STATUS_PENDING_MISMATCH: 'El estado de la entrega no coincide con la diferencia pendiente.',
}

export function DeliveryDetailPage() {
  const { assignmentId = '' } = useParams()
  const { me } = useSignedIn()
  const institutionId = me.institution?.id ?? ''
  const canWrite = hasPermission(me, 'INVENTORY_WRITE')
  const conciliation = useConciliation(institutionId, assignmentId)
  const { nameOf } = useVaccinators(institutionId)
  const c = conciliation.data

  return (
    <>
      <PageHeader
        title={c ? `Entrega · ${c.vaccineName} ${c.lotNumber}` : 'Entrega'}
        description={c ? `Custodio: ${nameOf(c.custodianId)} · ${assignmentStatusLabel[c.status] ?? c.status}` : undefined}
        actions={<Link to="/entregas" className="inline-flex h-10 items-center rounded-lg border border-line-strong bg-surface px-4 text-sm font-semibold text-ink transition-colors duration-100 hover:border-primary/40 hover:bg-primary-soft/60">← Volver a entregas</Link>}
      />
      {conciliation.isError ? (
        <ErrorBanner message={`No se pudo consultar la entrega: ${conciliation.error.message}`} onRetry={() => void conciliation.refetch()} />
      ) : !c ? (
        <EmptyState>Cargando…</EmptyState>
      ) : (
        <div className="space-y-4">
          <Card>
            <h2 className="mb-1 text-lg font-bold">Conciliación administrativa</h2>
            <p className="mb-4 text-xs text-muted">Estado registrado. No es saldo físico, disponibilidad sanitaria ni certificación de custodia.</p>
            <dl className="grid gap-3 text-sm sm:grid-cols-3 lg:grid-cols-5">
              <Num label="Despachados" v={c.dispatchedVials} />
              <Num label="Recibidos" v={c.receivedVials} />
              <Num label="Resueltos" v={c.resolvedVials} />
              <Num label="Diferencia pendiente" v={c.pendingDifferenceVials} strong />
              <Num label="Perdidos" v={c.lostVials} />
              <Num label="Corregidos en despacho" v={c.dispatchCorrectedVials} />
              <Num label="Regularizados" v={c.regularizedVials} />
              <Num label="Por verificar" v={c.pendingVerificationVials} />
              <Num label="Devoluciones pendientes" v={c.pendingReturnVials} />
              <Num label="Recepciones" v={c.receiptCount} />
            </dl>
            {c.assignmentOnlyReceiptEvidence && <p className="mt-3 text-xs text-muted">La recepción solo consta en la entrega (registro histórico sin detalle de recepciones).</p>}
            {c.reviewReasons.length > 0 && (
              <ul className="mt-4 list-disc space-y-1 pl-5 text-sm text-danger">
                {c.reviewReasons.map((r) => <li key={r}>{reasonLabel[r] ?? `Motivo no reconocido: ${r}`}</li>)}
              </ul>
            )}
          </Card>
          <Resolutions institutionId={institutionId} assignmentId={assignmentId} canWrite={canWrite && c.status === 'PARTIALLY_RECEIVED'} canWriteDepot={canWrite} pending={c.pendingDifferenceVials} />
          <Custody institutionId={institutionId} assignmentId={assignmentId} canWrite={canWrite} />
        </div>
      )}
    </>
  )
}

function Num({ label, v, strong }: { label: string; v: number; strong?: boolean }) {
  return (
    <div className={`rounded-lg border px-3 py-2.5 ${strong && v > 0 ? 'border-warning/30 bg-warning-container/50' : 'border-line bg-subtle'}`}>
      <dt className="text-xs font-semibold text-muted">{label}</dt>
      <dd className={`mt-0.5 font-display text-xl font-bold tabular-nums ${strong && v > 0 ? 'text-warning' : 'text-ink'}`}>{v}</dd>
    </div>
  )
}

function Section({ title, action, children }: { title: string; action?: ReactNode; children: ReactNode }) {
  return (
    <Card className="p-0">
      <CardHeader title={title} actions={action} />
      {children}
    </Card>
  )
}

// ---------------- Diferencias
function Resolutions({ institutionId, assignmentId, canWrite, canWriteDepot, pending }: { institutionId: string; assignmentId: string; canWrite: boolean; canWriteDepot: boolean; pending: number }) {
  const list = useDifferenceResolutions(institutionId, assignmentId)
  const [creating, setCreating] = useState(false)
  const [depot, setDepot] = useState<DifferenceResolution | null>(null)
  return (
    <Section title="Resolución de diferencias" action={canWrite && pending > 0 && <Button onClick={() => setCreating(true)}>Registrar resolución</Button>}>
      {list.isError ? (
        <div className="p-4"><ErrorBanner message={list.error.message} onRetry={() => void list.refetch()} /></div>
      ) : (
        <>
          <Table head={['Registrada', 'Tipo', 'Frascos', 'Regularizados', 'Nota', '']}>
            {list.data?.map((r) => (
              <tr key={r.id}>
                <td className="whitespace-nowrap px-3 py-2">{formatDateTime(r.recordedAt)}</td>
                <td className="px-3 py-2">{resolutionKindLabel[r.kind] ?? r.kind}</td>
                <td className="px-3 py-2 tabular-nums">{r.vialCount}</td>
                <td className="px-3 py-2 tabular-nums">{r.regularizedVials}</td>
                <td className="px-3 py-2 text-muted">{r.note}</td>
                <td className="px-3 py-2 text-right">
                  {r.kind === 'DISPATCH_CORRECTION' && <Button variant="secondary" onClick={() => setDepot(r)}>Permanencia en depósito</Button>}
                </td>
              </tr>
            ))}
          </Table>
          {list.data?.length === 0 && <EmptyState>Sin resoluciones registradas.</EmptyState>}
        </>
      )}
      <Dialog open={creating} onClose={() => setCreating(false)} title="Registrar resolución de diferencia">
        {creating && <ResolutionForm institutionId={institutionId} assignmentId={assignmentId} max={pending} onClose={() => setCreating(false)} />}
      </Dialog>
      <Dialog open={depot !== null} onClose={() => setDepot(null)} title="Permanencia en depósito">
        {depot && <DepotPanel institutionId={institutionId} resolution={depot} canWrite={canWriteDepot} />}
      </Dialog>
    </Section>
  )
}

function ResolutionForm({ institutionId, assignmentId, max, onClose }: { institutionId: string; assignmentId: string; max: number; onClose: () => void }) {
  const post = useInvPost<Schemas['InvResolveDifferenceRequest']>(institutionId)
  const id = useOperationId()
  const [kind, setKind] = useState('LOST')
  const [vials, setVials] = useState('')
  const [note, setNote] = useState('')
  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({ resource: `assignments/${encodeURIComponent(assignmentId)}/difference-resolutions`, body: { id: id.current, kind, vials: Number(vials), note: note.trim() } })
      onClose()
    } catch { /* post.error */ }
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <Field label="Tipo *">
        <Select value={kind} onChange={(e) => setKind(e.target.value)}>
          <option value="LOST">Pérdida en traslado</option>
          <option value="DISPATCH_CORRECTION">Corrección de despacho (no salieron del depósito)</option>
        </Select>
      </Field>
      <Field label={`Frascos * (pendientes: ${max})`}><Input required type="number" min={1} max={max} value={vials} onChange={(e) => setVials(e.target.value)} /></Field>
      <Field label="Nota / soporte *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>Registrar</Button>
      </div>
    </form>
  )
}

function DepotPanel({ institutionId, resolution, canWrite }: { institutionId: string; resolution: DifferenceResolution; canWrite: boolean }) {
  const list = useDepotRegularizations(institutionId, resolution.id)
  const post = useInvPost<Schemas['InvRegularizeDepotRequest']>(institutionId)
  const id = useOperationId()
  const [vials, setVials] = useState('')
  const [note, setNote] = useState('')
  const [suitable, setSuitable] = useState(false)
  const remaining = resolution.vialCount - resolution.regularizedVials

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    if (!window.confirm('Confirma el conteo y la aptitud antes de continuar.')) return
    try {
      await post.mutateAsync({ resource: `difference-resolutions/${encodeURIComponent(resolution.id)}/depot-regularizations`, body: { id: id.current, vials: Number(vials), note: note.trim(), physicalAndSuitable: suitable } })
      id.renew()
      setVials(''); setNote(''); setSuitable(false)
    } catch { /* post.error */ }
  }

  return (
    <div className="space-y-4">
      {list.isError && <ErrorBanner message={list.error.message} onRetry={() => void list.refetch()} />}
      <ul className="divide-y divide-line rounded-md border border-line text-sm">
        {list.data?.map((r) => <li key={r.id} className="px-3 py-2">{r.vialCount} frascos · {formatDateTime(r.recordedAt)} · <span className="text-muted">{r.note}</span></li>)}
        {list.data?.length === 0 && <li className="px-3 py-2 text-muted">No hay regularizaciones registradas.</li>}
      </ul>
      {canWrite && remaining > 0 && (
        <form onSubmit={onSubmit} className="space-y-3">
          <Field label={`Frascos * (por regularizar: ${remaining})`}><Input required type="number" min={1} max={remaining} value={vials} onChange={(e) => setVials(e.target.value)} /></Field>
          <Field label="Nota *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
          <label className="inline-flex items-center gap-2 text-sm">
            <input type="checkbox" checked={suitable} onChange={(e) => setSuitable(e.target.checked)} required /> Verifiqué físicamente los frascos y son aptos
          </label>
          {post.isError && <ErrorBanner message={post.error.message} />}
          <div className="flex justify-end"><Button type="submit" disabled={post.isPending || !suitable}>Registrar</Button></div>
        </form>
      )}
    </div>
  )
}

// ---------------- Custodia
function Custody({ institutionId, assignmentId, canWrite }: { institutionId: string; assignmentId: string; canWrite: boolean }) {
  const wf = useCustodyWorkflow(institutionId, assignmentId)
  const [action, setAction] = useState<null | { resource: string; title: string; help: string; fixed: Record<string, unknown> }>(null)
  const d = wf.data
  const latest = d?.counts.length ? [...d.counts].sort((a, b) => b.recordedAt.localeCompare(a.recordedAt))[0] : undefined
  const base = `assignments/${encodeURIComponent(assignmentId)}`

  const canFinalize = canWrite && d && !d.finalization && (d.transferStatus === 'RECEIVED' || d.transferStatus === 'CLOSED_WITH_DIFFERENCE')
  const canReview = canWrite && d && latest && d.finalization && d.custodyState === 'REVIEW_REQUIRED' && d.unaccountedVials === 0 && d.cancelledLinkedDoses === 0

  return (
    <Section
      title="Custodia y cierre de jornada"
      action={
        <div className="flex gap-2">
          {canFinalize && (
            <Button variant="secondary" onClick={() => setAction({ resource: `${base}/transfer-finalizations`, title: 'Finalizar transferencia', help: 'Confirma la revisión del traslado. Las diferencias deben estar resueltas; las devoluciones y la custodia siguen abiertas. No es un cierre sanitario ni acredita depósito.', fixed: {} })}>
              Finalizar transferencia
            </Button>
          )}
          {canReview && (
            <Button onClick={() => setAction({ resource: `${base}/custody-reviews`, title: 'Registrar revisión administrativa', help: 'Acepta solo la evidencia de este conteo. Los frascos que continúan en custodia y las devoluciones pendientes seguirán visibles.', fixed: { countId: latest!.id, basis: d!.basis } })}>
              Registrar revisión
            </Button>
          )}
        </div>
      }
    >
      {wf.isError ? (
        <div className="p-4"><ErrorBanner message={wf.error.message} onRetry={() => void wf.refetch()} /></div>
      ) : !d ? (
        <EmptyState>Cargando…</EmptyState>
      ) : (
        <div className="space-y-4 p-4">
          <p className="text-sm"><strong>{custodyStateLabel[d.custodyState] ?? 'Estado por verificar'}</strong>{d.unaccountedVials != null && ` · Frascos sin explicar: ${d.unaccountedVials}`}</p>
          <dl className="grid gap-4 text-sm sm:grid-cols-3 lg:grid-cols-5">
            <Num label="Recibidos" v={d.receivedVials} />
            <Num label="En novedades" v={d.declaredEventVials} />
            <Num label="Devoluciones pendientes" v={d.pendingReturnVials} />
            <Num label="Dosis vinculadas" v={d.registeredLinkedDoses} />
            <Num label="Vinculadas anuladas" v={d.cancelledLinkedDoses} />
          </dl>
          {d.finalization && <p className="text-xs text-muted">Transferencia finalizada {formatDateTime(d.finalization.recordedAt)}: {d.finalization.note}</p>}
          {d.review && <p className="text-xs text-muted">Revisión registrada {formatDateTime(d.review.recordedAt)}: {d.review.note}</p>}

          <h3 className="text-sm font-semibold">Conteos del vacunador</h3>
          <Table head={['Registrado', 'Cerrados', 'Abiertos', 'Agotados', 'Descartados', 'Dosis descartadas', 'Nota']}>
            {d.counts.map((k) => (
              <tr key={k.id}>
                <td className="whitespace-nowrap px-3 py-2">{formatDateTime(k.recordedAt)}</td>
                <td className="px-3 py-2 tabular-nums">{k.closedVials}</td>
                <td className="px-3 py-2 tabular-nums">{k.openVials}</td>
                <td className="px-3 py-2 tabular-nums">{k.exhaustedVials}</td>
                <td className="px-3 py-2 tabular-nums">{k.discardedVials}</td>
                <td className="px-3 py-2 tabular-nums">{k.discardedDoses}</td>
                <td className="px-3 py-2 text-muted">{k.note}</td>
              </tr>
            ))}
          </Table>
          {d.counts.length === 0 && <EmptyState>Sin conteos registrados.</EmptyState>}

          <h3 className="text-sm font-semibold">Aplicaciones clínicas del lote</h3>
          <Table head={['Aplicada', 'Dosis', 'Atención', 'Vinculada', '']}>
            {d.clinicalDoses.map((dose) => (
              <tr key={dose.id}>
                <td className="whitespace-nowrap px-3 py-2">{formatDateTime(dose.applicationDate)}</td>
                <td className="px-3 py-2"><StatusBadge status={dose.status} /></td>
                <td className="px-3 py-2"><StatusBadge status={dose.attentionStatus} /></td>
                <td className="px-3 py-2">{dose.linked ? 'Sí' : 'No'}</td>
                <td className="px-3 py-2 text-right">
                  {canWrite && !dose.linked && dose.status === 'REGISTERED' && dose.attentionStatus !== 'CANCELLED' && (
                    <Button variant="secondary" onClick={() => setAction({ resource: `${base}/clinical-links`, title: 'Vincular aplicación', help: 'Confirma con evidencia que esta aplicación procede de la entrega. No se modifica el registro clínico ni se descuenta inventario.', fixed: { doseId: dose.id } })}>
                      Vincular
                    </Button>
                  )}
                </td>
              </tr>
            ))}
          </Table>
          {d.clinicalDoses.length === 0 && <EmptyState>No hay aplicaciones con este lote.</EmptyState>}
        </div>
      )}
      <Dialog open={action !== null} onClose={() => setAction(null)} title={action?.title ?? ''}>
        {action && <EvidenceForm institutionId={institutionId} {...action} onClose={() => setAction(null)} />}
      </Dialog>
    </Section>
  )
}

function EvidenceForm({ institutionId, resource, help, fixed, onClose }: { institutionId: string; resource: string; help: string; fixed: Record<string, unknown>; onClose: () => void }) {
  const post = useInvPost<Schemas['InvEvidenceRequest'] | Schemas['InvCustodyReviewRequest'] | Schemas['InvClinicalLinkRequest']>(institutionId)
  const id = useOperationId()
  const [note, setNote] = useState('')
  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    try {
      await post.mutateAsync({ resource, body: { id: id.current, ...fixed, note: note.trim() } })
      onClose()
    } catch { /* post.error */ }
  }
  return (
    <form onSubmit={onSubmit} className="space-y-4">
      <p className="text-sm text-muted">{help}</p>
      <Field label="Nota / evidencia *"><Input required maxLength={1000} value={note} onChange={(e) => setNote(e.target.value)} /></Field>
      {post.isError && <ErrorBanner message={post.error.message} />}
      <div className="flex justify-end gap-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={post.isPending}>Registrar</Button>
      </div>
    </form>
  )
}
