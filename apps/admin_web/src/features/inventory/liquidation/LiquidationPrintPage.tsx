import { useParams } from 'react-router-dom'
import { Printer } from 'lucide-react'
import { useSignedIn } from '../../../auth/SignedInContext'
import { Button } from '../../../components/Button'
import { EmptyState, ErrorBanner } from '../../../components/ui'
import { formatDateTime } from '../../../lib/dates'
import { useLiquidation } from '../api'
import { DosesTable, LineNotes, VialsTable } from './LiquidationTables'

/** Acta de liquidación imprimible: frascos y dosis por separado, ajustes, avisos y firmas. */
export function LiquidationPrintPage() {
  const { liquidationId = '' } = useParams()
  const { me } = useSignedIn()
  const query = useLiquidation(me.institution?.id ?? '', liquidationId)
  if (query.isError) return <div className="p-8"><ErrorBanner message={`No se pudo cargar el acta: ${query.error.message}`} /></div>
  if (!query.data) return <EmptyState>Cargando acta…</EmptyState>
  const q = query.data
  const closed = q.status === 'CLOSED'
  return (
    <main className="mx-auto max-w-5xl space-y-6 bg-white p-8 text-sm text-ink print:p-0">
      <style>{'@page { size: landscape; margin: 12mm }'}</style>
      <div className="flex justify-end print:hidden">
        <Button onClick={() => window.print()}><Printer size={16} aria-hidden /> Imprimir</Button>
      </div>
      <header className="space-y-1 border-b border-line pb-4">
        <p className="text-xs uppercase tracking-wide text-muted">{me.institution?.name}</p>
        <h1 className="text-xl font-semibold">Acta de liquidación de custodia N.º {q.number}</h1>
        {!closed && <p className="font-semibold">{q.status === 'CANCELLED' ? 'CONTEO ANULADO, SIN VALIDEZ' : 'BORRADOR SIN CERRAR: las cifras pueden cambiar'}</p>}
        <p>Vacunador: <strong>{q.vaccinatorName}</strong>{q.campaignName && ` · Jornada: ${q.campaignName}`}</p>
        <p>Período: {q.previousCutAt ? `desde ${formatDateTime(q.previousCutAt)}` : 'desde el inicio de la custodia'} hasta {formatDateTime(q.cutAt)}</p>
        <p>
          Contó: <strong>{q.countedByName}</strong>{q.countNote && ` (${q.countNote})`}
          {closed && <> · Cerró: <strong>{q.finishedByName}</strong>, {formatDateTime(q.finishedAt)}</>}
        </p>
        {closed && q.finishedBy === q.vaccinatorId && <p className="font-semibold">Quien cierra es la misma persona liquidada.</p>}
      </header>
      <section className="space-y-2">
        <h2 className="font-semibold">Frascos cerrados</h2>
        <VialsTable liquidation={q} detail={(l) => <LineNotes line={l} />} />
      </section>
      <section className="space-y-2">
        <h2 className="font-semibold">Dosis aplicadas en el período</h2>
        <DosesTable liquidation={q} />
        <p className="text-xs text-muted">Las dosis se informan aparte: no se suman con los frascos.</p>
      </section>
      {q.finishNote && <p><span className="text-muted">Observación:</span> {q.finishNote}</p>}
      <p className="text-xs text-muted">Esta acta concilia cantidades hasta el corte. No certifica la aptitud sanitaria de los frascos ni obliga a devolverlos.</p>
      <section className="grid break-inside-avoid grid-cols-2 gap-12 pt-12">
        <div className="border-t border-ink pt-2">Vacunador: {q.vaccinatorName}<br /><span className="text-xs text-muted">Firma y fecha</span></div>
        <div className="border-t border-ink pt-2">Cierra: {q.finishedByName ?? ''}<br /><span className="text-xs text-muted">Firma y fecha</span></div>
      </section>
    </main>
  )
}
