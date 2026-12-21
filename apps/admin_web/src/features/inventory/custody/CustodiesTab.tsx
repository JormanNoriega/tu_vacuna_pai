import { useMemo, useState } from 'react'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, EmptyState, ErrorBanner, Input, Pill, Table, TableFooter, Toolbar } from '../../../components/ui'
import { formatDate } from '../../../lib/dates'
import { useCustodies } from '../api'
import type { Custody } from '../types'
import { AdoptionPanel } from './AdoptionPanel'
import { CustodyKardex } from './CustodyKardex'

type Group = { vaccinatorId: string; vaccinatorName: string; rows: Custody[]; held: number; unadopted: number }

/**
 * Custodia por vacunador y lote. «En custodia» es el saldo del libro (frascos cerrados registrados);
 * desde la activación del consumo descuenta los frascos monodosis abiertos por dosis aplicadas. Si hay entregas anteriores sin adoptar, la custodia se marca
 * incompleta: lo no adoptado no se suma ni se presenta como cero.
 */
export function CustodiesTab({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const custodies = useCustodies(institutionId)
  const [text, setText] = useState('')
  const [kardex, setKardex] = useState<Custody | null>(null)
  const [adopting, setAdopting] = useState<Group | null>(null)

  const groups = useMemo(() => {
    const q = text.trim().toLowerCase()
    const byVaccinator = new Map<string, Group>()
    for (const c of custodies.data ?? []) {
      if (q && !`${c.vaccinatorName} ${c.vaccineName} ${c.lotNumber}`.toLowerCase().includes(q)) continue
      const g = byVaccinator.get(c.vaccinatorId) ?? { vaccinatorId: c.vaccinatorId, vaccinatorName: c.vaccinatorName, rows: [], held: 0, unadopted: 0 }
      g.rows.push(c)
      g.held += c.heldVials
      g.unadopted += c.unadoptedAssignments
      byVaccinator.set(c.vaccinatorId, g)
    }
    return [...byVaccinator.values()].sort((a, b) => a.vaccinatorName.localeCompare(b.vaccinatorName, 'es'))
  }, [custodies.data, text])

  const incomplete = groups.filter((g) => g.unadopted > 0).length

  return (
    <div className="space-y-4">
      {incomplete > 0 && (
        <div role="status" className="rounded-lg border border-warning/40 bg-warning-container px-4 py-3 text-sm text-warning">
          {incomplete === 1 ? '1 vacunador tiene' : `${incomplete} vacunadores tienen`} entregas anteriores a la custodia
          consolidada sin adoptar. Su saldo es <strong>incompleto</strong>, no cero: revisa cada entrega y adopta lo que
          el vacunador conserva.
        </div>
      )}
      <Card className="p-0">
        <Toolbar>
          <Input type="search" placeholder="Buscar por vacunador, vacuna o lote" value={text} onChange={(e) => setText(e.target.value)}
            className="w-full max-w-sm" aria-label="Buscar custodia" />
        </Toolbar>
        {custodies.isError ? (
          <div className="p-5"><ErrorBanner message={`No se pudo consultar la custodia: ${custodies.error.message}`} onRetry={() => void custodies.refetch()} /></div>
        ) : (
          <Table head={['Vacunador', 'Vacuna / lote', 'Vencimiento', 'En custodia', 'Devoluciones en camino', 'Por recibir', 'Estado', '']}>
            {groups.flatMap((g) => g.rows.map((c, i) => (
              <tr key={c.id}>
                <td>
                  {i === 0 && (
                    <>
                      <p className="font-semibold text-ink">{g.vaccinatorName}</p>
                      <p className="text-xs text-muted">{g.unadopted > 0 ? `${g.held} frascos conocidos · incompleta` : `${g.held} frascos en custodia`}</p>
                    </>
                  )}
                </td>
                <td>
                  <p className="font-medium">{c.vaccineName}</p>
                  <p className="font-mono text-xs text-muted">{c.lotNumber} · {c.dosesPerVial} dosis/frasco</p>
                </td>
                <td className="whitespace-nowrap font-mono text-[13px]">{formatDate(c.expiresOn)}</td>
                <td className={`font-mono text-[13px] font-semibold ${c.heldVials > 0 ? 'text-primary' : 'text-muted'}`}>{c.heldVials}</td>
                <td className="font-mono text-[13px] text-muted" title="Declaradas por el vacunador; vuelven al depósito cuando se confirman">{c.returnsInTransitVials}</td>
                <td className="font-mono text-[13px] text-muted" title="Despachados y aún no recibidos">{c.inTransitToVaccinatorVials}</td>
                <td>
                  {c.complete
                    ? <Pill tone="good">Saldo conocido</Pill>
                    : <Pill tone="warning">Incompleta · {c.unadoptedAssignments} sin adoptar</Pill>}
                </td>
                <td>
                  <div className="flex justify-end gap-1">
                    <Button variant="secondary" onClick={() => setKardex(c)}>Libro</Button>
                    {i === 0 && g.unadopted > 0 && (
                      <Button variant="secondary" onClick={() => setAdopting(g)}>{canWrite ? 'Adoptar historia' : 'Ver historia'}</Button>
                    )}
                  </div>
                </td>
              </tr>
            )))}
          </Table>
        )}
        {custodies.isPending && <EmptyState>Cargando custodias…</EmptyState>}
        {!custodies.isPending && !custodies.isError && groups.length === 0 && <EmptyState>Ningún vacunador tiene frascos ni entregas pendientes.</EmptyState>}
        <TableFooter>
          «En custodia» son frascos cerrados registrados en el libro de cada vacunador; aún no descuenta dosis aplicadas.
        </TableFooter>
      </Card>

      <Dialog open={kardex !== null} onClose={() => setKardex(null)} title="Libro de custodia">
        {kardex && <CustodyKardex institutionId={institutionId} custody={kardex} canWrite={canWrite} />}
      </Dialog>
      <Dialog open={adopting !== null} onClose={() => setAdopting(null)} title={adopting ? `Entregas anteriores · ${adopting.vaccinatorName}` : ''}>
        {adopting && <AdoptionPanel institutionId={institutionId} vaccinatorId={adopting.vaccinatorId} canWrite={canWrite} />}
      </Dialog>
    </div>
  )
}
