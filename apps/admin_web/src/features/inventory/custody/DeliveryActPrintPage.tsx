import { useParams } from 'react-router-dom'
import { Printer } from 'lucide-react'
import { useSignedIn } from '../../../auth/SignedInContext'
import { Button } from '../../../components/Button'
import { EmptyState, ErrorBanner } from '../../../components/ui'
import { formatDate, formatDateTime } from '../../../lib/dates'
import { useDeliveryAct } from '../api'

/** Vista de impresión del acta de entrega, con espacio para las firmas de quien entrega y quien recibe. */
export function DeliveryActPrintPage() {
  const { actId = '' } = useParams()
  const { me } = useSignedIn()
  const institutionId = me.institution?.id ?? ''
  const act = useDeliveryAct(institutionId, actId)
  if (act.isError) return <div className="p-8"><ErrorBanner message={`No se pudo cargar el acta: ${act.error.message}`} /></div>
  if (!act.data) return <EmptyState>Cargando acta…</EmptyState>
  const a = act.data
  return (
    <main className="mx-auto max-w-3xl space-y-6 bg-white p-8 text-sm text-ink print:p-0">
      <div className="flex justify-end print:hidden">
        <Button onClick={() => window.print()}><Printer size={16} aria-hidden /> Imprimir</Button>
      </div>
      <header className="space-y-1 border-b border-line pb-4">
        <p className="text-xs uppercase tracking-wide text-muted">{me.institution?.name}</p>
        <h1 className="text-xl font-semibold">Acta de entrega de biológicos N.º {a.number}</h1>
        <p>Fecha de entrega: {formatDateTime(a.deliveredAt)}{a.campaignName ? ` · Jornada: ${a.campaignName}` : ''}</p>
        <p>Recibe: <strong>{a.vaccinatorName}</strong> · Entrega: <strong>{a.recordedByName}</strong></p>
      </header>
      <table className="w-full border-collapse text-left">
        <thead>
          <tr className="border-b border-ink">
            <th className="py-2 pr-2">Vacuna</th><th className="py-2 pr-2">Lote</th><th className="py-2 pr-2">Vence</th>
            <th className="py-2 pr-2 text-right">Dosis/frasco</th><th className="py-2 pr-2 text-right">Frascos</th><th className="py-2 text-right">Recibidos</th>
          </tr>
        </thead>
        <tbody>
          {a.lines.map((l) => (
            <tr key={l.assignmentId} className="border-b border-line">
              <td className="py-2 pr-2">{l.vaccineName}</td>
              <td className="py-2 pr-2 font-mono">{l.lotNumber}</td>
              <td className="py-2 pr-2">{formatDate(l.expiresOn)}</td>
              <td className="py-2 pr-2 text-right">{l.dosesPerVial}</td>
              <td className="py-2 pr-2 text-right font-mono">{l.vials}</td>
              <td className="py-2 text-right">______</td>
            </tr>
          ))}
          <tr>
            <td colSpan={4} className="py-2 pr-2 text-right font-semibold">Total</td>
            <td className="py-2 pr-2 text-right font-mono font-semibold">{a.totalVials}</td>
            <td />
          </tr>
        </tbody>
      </table>
      <p><span className="text-muted">Observación:</span> {a.note}</p>
      <p className="text-xs text-muted">
        Quien recibe verifica cantidades, lotes, vencimientos y cadena de frío. Cualquier diferencia se registra en la
        aplicación al confirmar la recepción de cada lote.
      </p>
      <section className="grid grid-cols-2 gap-12 pt-12">
        <div className="border-t border-ink pt-2">Entrega: {a.recordedByName}<br /><span className="text-xs text-muted">Firma y fecha</span></div>
        <div className="border-t border-ink pt-2">Recibe: {a.vaccinatorName}<br /><span className="text-xs text-muted">Firma y fecha</span></div>
      </section>
    </main>
  )
}
