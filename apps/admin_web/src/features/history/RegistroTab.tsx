import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { Button } from '../../components/Button'
import { Card, EmptyState, ErrorBanner, Field, Input, StatusBadge, Table, TableFooter, Toolbar } from '../../components/ui'
import { dayRangeToInstants, daysAgo, formatDateTime, toInputDate } from '../../lib/dates'
import { useAttentionHistory } from './api'
import { filterItems } from './filter'

const MAX_DAYS = 365

export function RegistroTab() {
  const today = toInputDate(new Date())
  const [fromDay, setFromDay] = useState(() => daysAgo(MAX_DAYS))
  const [toDay, setToDay] = useState(today)
  const [page, setPage] = useState(0)
  const [filter, setFilter] = useState('')

  const rangeError = fromDay > toDay ? 'La fecha inicial debe ser anterior a la final.' : null
  const range = useMemo(() => dayRangeToInstants(fromDay, toDay), [fromDay, toDay])
  const history = useAttentionHistory(range, page)

  const items = useMemo(() => filterItems(history.data?.items ?? [], filter), [history.data, filter])

  const changeRange = (setter: (v: string) => void) => (value: string) => {
    setter(value)
    setPage(0)
  }

  return (
    <div className="space-y-4">
      <Card className="p-0">
        <Toolbar className="items-end">
        <Field label="Desde">
          <Input type="date" value={fromDay} max={toDay} onChange={(e) => changeRange(setFromDay)(e.target.value)} />
        </Field>
        <Field label="Hasta">
          <Input type="date" value={toDay} max={today} onChange={(e) => changeRange(setToDay)(e.target.value)} />
        </Field>
        <Field label="Filtrar esta página">
          <Input
            type="search"
            placeholder="Paciente, documento, vacunador o biológico"
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
            className="w-80"
          />
        </Field>
        <div className="flex-1" />
        <Button variant="secondary" onClick={() => void history.refetch()} disabled={history.isFetching}>
          {history.isFetching ? 'Actualizando…' : 'Actualizar'}
        </Button>
        </Toolbar>

      {rangeError ? (
        <div className="p-5"><ErrorBanner message={rangeError} /></div>
      ) : history.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudieron consultar las atenciones: ${history.error.message}`} onRetry={() => void history.refetch()} /></div>
      ) : (
        <>
          <Table head={['Fecha y hora', 'Paciente / documento', 'Biológicos y dosis', 'Vacunador', 'Estado']}>
            {items.map((item) => (
              <tr key={item.id} className="align-top">
                <td className="whitespace-nowrap px-3 py-3">{formatDateTime(item.date)}</td>
                <td className="px-3 py-3">
                  <Link to={`/pacientes/${item.patientId}`} className="font-semibold text-ink hover:text-primary hover:underline">{item.patientName}</Link>
                  <p className="font-mono text-xs text-muted">{item.document || 'Sin documento'}</p>
                </td>
                <td className="px-3 py-3">
                  {item.doses.length === 0 ? (
                    <span className="text-muted">Sin dosis</span>
                  ) : (
                    <ul className="space-y-1">
                      {item.doses.map((d, i) => (
                        <li key={i} className={d.status === 'CANCELLED' ? 'text-muted line-through' : ''}>
                          {d.vaccine}
                          {d.label && ` · ${d.label}`}
                          {d.lot && <span className="font-mono text-xs text-muted"> · {d.lot}</span>}
                        </li>
                      ))}
                    </ul>
                  )}
                </td>
                <td className="px-3 py-3">{item.professionalName}</td>
                <td className="px-3 py-3"><StatusBadge status={item.status} /></td>
              </tr>
            ))}
          </Table>
          {history.isPending && <EmptyState>Cargando atenciones…</EmptyState>}
          {!history.isPending && items.length === 0 && (
            <EmptyState>{filter ? 'Ninguna atención de esta página coincide con el filtro.' : 'No hay atenciones en el período.'}</EmptyState>
          )}
          <TableFooter
            actions={
              <>
              <Button variant="secondary" disabled={page === 0 || history.isFetching} onClick={() => setPage((p) => p - 1)}>
                Anterior
              </Button>
              <Button variant="secondary" disabled={!history.data?.hasNext || history.isFetching} onClick={() => setPage((p) => p + 1)}>
                Siguiente
              </Button>
              </>
            }
          >
            Página {page + 1} · {history.data?.items.length ?? 0} atenciones en esta página
          </TableFooter>
        </>
      )}
      </Card>
    </div>
  )
}
