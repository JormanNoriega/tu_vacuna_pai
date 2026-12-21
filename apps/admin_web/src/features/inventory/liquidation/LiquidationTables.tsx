import type { ReactNode } from 'react'
import { formatDate } from '../../../lib/dates'
import { liquidationReasonLabel, signed, type Liquidation, type LiquidationLine } from '../types'

const cell = 'px-2 py-2 text-right font-mono tabular-nums'

/** Frascos cerrados por lote: inicial + entradas − salidas = esperado, frente a lo contado. */
export function VialsTable({ liquidation, detail }: { liquidation: Liquidation; detail?: (line: LiquidationLine) => ReactNode }) {
  // Un conteo anulado solo conserva el saldo del corte: no hay desglose del período.
  const breakdown = liquidation.status !== 'CANCELLED'
  const heads = ['Inicial', 'Recibidos', 'Adoptados', 'Devueltos', 'Novedades', 'Consumidos', 'Revertidos']
  const span = 4 + (breakdown ? heads.length : 0)
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-left text-sm">
        <caption className="sr-only">Frascos cerrados por lote</caption>
        <thead>
          <tr className="border-b border-line-strong text-xs text-muted">
            <th scope="col" className="py-2 pr-2 font-semibold">Vacuna y lote</th>
            {breakdown && heads.map((h) => <th key={h} scope="col" className="px-2 py-2 text-right font-semibold">{h}</th>)}
            <th scope="col" className="px-2 py-2 text-right font-semibold">Esperado</th>
            <th scope="col" className="px-2 py-2 text-right font-semibold">Contado</th>
            <th scope="col" className="px-2 py-2 text-right font-semibold">Diferencia</th>
          </tr>
        </thead>
        {liquidation.lines.map((l) => {
          const extra = detail?.(l)
          return (
            <tbody key={l.custodyId} className="break-inside-avoid border-b border-line">
              <tr>
                <td className="py-2 pr-2">
                  {l.vaccineName}
                  <div className="font-mono text-xs text-muted">{l.lotNumber} · vence {formatDate(l.expiresOn)}</div>
                </td>
                {breakdown && (
                  <>
                    <td className={cell}>{l.opening}</td>
                    <td className={cell}>{signed(l.received)}</td>
                    <td className={cell}>{signed(l.adopted)}</td>
                    <td className={cell}>{signed(-l.returned)}</td>
                    <td className={cell}>{signed(-l.incidents)}</td>
                    <td className={cell}>{l.multidose ? '—' : signed(-l.consumed)}</td>
                    <td className={cell}>{l.multidose ? '—' : signed(l.reversed)}</td>
                  </>
                )}
                <td className={`${cell} font-semibold`}>{l.expected}</td>
                <td className={`${cell} font-semibold`}>{l.counted}</td>
                <td className={`${cell} font-semibold ${l.difference ? 'text-danger' : ''}`}>{l.difference == null ? 'No conciliable' : signed(l.difference)}</td>
              </tr>
              {extra && <tr><td colSpan={span} className="pb-3">{extra}</td></tr>}
            </tbody>
          )
        })}
      </table>
    </div>
  )
}

/** Explicaciones registradas, evidencia multidosis y avisos que no bloquean el cierre. */
export function LineNotes({ line: l }: { line: LiquidationLine }) {
  const notices = [
    l.multidose && `Multidosis pendiente: el conteo es evidencia, sin diferencia ni ajuste. Abiertos ${l.openVials}, agotados ${l.exhaustedVials}, descartados ${l.discardedVials}; dosis descartadas ${l.discardedDoses}.`,
    l.returnsInTransit > 0 && `${l.returnsInTransit} frascos devueltos sin confirmar en el depósito al momento del corte.`,
    l.toReceive > 0 && `${l.toReceive} frascos entregados que faltaba recibir al momento del corte.`,
    l.expired && l.counted > 0 && 'Lote vencido que seguía en custodia: debe devolverse.',
    l.lateMovements > 0 && `Incluye ${l.lateMovements} movimientos de dosis anteriores al corte que llegaron después del conteo.`,
    l.priorCorrections > 0 && `Incluye ${l.priorCorrections} movimientos que corrigen un corte anterior.`,
    l.lateDoses > 0 && `${l.lateDoses} dosis anteriores al corte llegaron con la liquidación ya cerrada y no descontaron.`,
  ].filter((n): n is string => Boolean(n))
  if (notices.length === 0 && l.adjustments.length === 0) return null
  return (
    <ul className="space-y-1 text-xs text-muted">
      {l.adjustments.map((a) => (
        <li key={a.id}>
          <strong className="text-ink">{signed(a.signedVials)} · {liquidationReasonLabel[a.reason] ?? a.reason}</strong>: {a.note}
          {a.explanationReason && <> — Explicado después por {a.explainedByName}: {liquidationReasonLabel[a.explanationReason] ?? a.explanationReason}, {a.explanationNote}</>}
        </li>
      ))}
      {notices.map((n) => <li key={n}>{n}</li>)}
    </ul>
  )
}

/** Dosis del período. Sección aparte: nunca se suman con los frascos. */
export function DosesTable({ liquidation }: { liquidation: Liquidation }) {
  if (liquidation.doses.length === 0) return <p className="text-sm text-muted">Sin dosis registradas en el período.</p>
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-left text-sm">
        <caption className="sr-only">Dosis por vacuna y lote</caption>
        <thead>
          <tr className="border-b border-line-strong text-xs text-muted">
            <th scope="col" className="py-2 pr-2 font-semibold">Vacuna y lote</th>
            {['Con consumo', 'Documentadas', 'Multidosis pendiente', 'Anuladas'].map((h) => <th key={h} scope="col" className="px-2 py-2 text-right font-semibold">{h}</th>)}
          </tr>
        </thead>
        <tbody>
          {liquidation.doses.map((d) => (
            <tr key={`${d.vaccineName}-${d.lotNumber}`} className="border-b border-line">
              <td className="py-2 pr-2">{d.vaccineName} <span className="font-mono text-xs text-muted">{d.lotNumber ?? 'lote sin identificar'}</span></td>
              <td className={cell}>{d.consumed}</td>
              <td className={cell}>{d.documented}</td>
              <td className={cell}>{d.multidosePending}</td>
              <td className={cell}>{d.cancelled}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
