import { useEffect, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import * as maplibregl from 'maplibre-gl'
import 'maplibre-gl/dist/maplibre-gl.css'
import { api, unwrap, type Schemas } from '../../api/client'
import { Button } from '../../components/Button'
import { PageHeader } from '../../components/PageHeader'
import { Card, ErrorBanner, Select, Table } from '../../components/ui'
import { formatDate, formatDateTime } from '../../lib/dates'

type Cell = Schemas['GeographyCell']
type Geography = Schemas['Geography']

const STYLE_URL = import.meta.env.VITE_MAP_STYLE_URL || 'https://tiles.openfreemap.org/styles/liberty'

export function GeographyPage() {
  const [days, setDays] = useState(30)
  const geo = useQuery({
    queryKey: ['geography', days],
    queryFn: () => unwrap<Geography>(api.GET('/geography/attentions', { params: { query: { days: days as 7 | 30 | 90 } } })),
    staleTime: 5 * 60_000,
  })
  const total = geo.data?.cells.reduce((s, c) => s + c.count, 0)

  return (
    <>
      <PageHeader
        title="Visor geográfico"
        description="Atenciones agregadas por zona. Las celdas no identifican pacientes."
        actions={
          <>
            <Select value={days} onChange={(e) => setDays(Number(e.target.value))} aria-label="Período">
              <option value={7}>Últimos 7 días</option>
              <option value={30}>Últimos 30 días</option>
              <option value={90}>Últimos 90 días</option>
            </Select>
            <Button variant="secondary" onClick={() => void geo.refetch()} disabled={geo.isFetching}>Actualizar</Button>
          </>
        }
      />
      {geo.isError ? (
        <ErrorBanner message={`Visor no disponible: ${geo.error.message}`} onRetry={() => void geo.refetch()} />
      ) : (
        <div className="space-y-4">
          <Card className="p-0">
            <GeoMap cells={geo.data?.cells ?? []} />
          </Card>
          {geo.data && (
            <p className="text-xs text-muted">
              {total} atenciones en {geo.data.cells.length} zonas · corte {formatDate(geo.data.referenceDate)} · generado {formatDateTime(geo.data.generatedAt)}
            </p>
          )}
          <details className="rounded-lg border border-line bg-surface">
            <summary className="cursor-pointer px-4 py-3 text-sm font-medium">Ver datos en tabla</summary>
            <Table head={['Latitud', 'Longitud', 'Atenciones']}>
              {[...(geo.data?.cells ?? [])].sort((a, b) => b.count - a.count).map((c, i) => (
                <tr key={i}>
                  <td className="px-3 py-2 tabular-nums">{c.latitude.toFixed(3)}</td>
                  <td className="px-3 py-2 tabular-nums">{c.longitude.toFixed(3)}</td>
                  <td className="px-3 py-2 tabular-nums">{c.count}</td>
                </tr>
              ))}
            </Table>
          </details>
        </div>
      )}
    </>
  )
}

function toGeoJson(cells: Cell[]) {
  return {
    type: 'FeatureCollection' as const,
    features: cells.map((c) => ({
      type: 'Feature' as const,
      properties: { count: c.count },
      geometry: { type: 'Point' as const, coordinates: [c.longitude, c.latitude] },
    })),
  }
}

export function GeoMap({ cells }: { cells: Cell[] }) {
  const container = useRef<HTMLDivElement>(null)
  const map = useRef<maplibregl.Map | null>(null)
  const [loaded, setLoaded] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (!container.current) return
    let m: maplibregl.Map
    try {
      m = new maplibregl.Map({ container: container.current, style: STYLE_URL, center: [-74.1, 4.6], zoom: 4 })
    } catch {
      // La creación de WebGL puede fallar de forma síncrona.
      // eslint-disable-next-line react-hooks/set-state-in-effect
      setError('No se pudo iniciar el mapa. Comprueba la conexión y que el navegador admita WebGL.')
      return
    }
    m.addControl(new maplibregl.NavigationControl(), 'top-right')
    m.on('error', () => setError('Algunos recursos del mapa no se pudieron cargar. Comprueba la conexión e inténtalo de nuevo.'))
    m.on('load', () => {
      m.addSource('cells', { type: 'geojson', data: toGeoJson([]) })
      m.addLayer({ id: 'circles', type: 'circle', source: 'cells', paint: { 'circle-radius': 18, 'circle-color': '#0037b0', 'circle-opacity': 0.75, 'circle-stroke-color': '#ffffff', 'circle-stroke-width': 1 } })
      // Reutilizar una fuente del estilo evita solicitar la fuente predeterminada
      // de MapLibre, que no está disponible en OpenFreeMap.
      const font = m.getStyle().layers.flatMap((layer) =>
        layer.type === 'symbol' && Array.isArray(layer.layout?.['text-font']) ? [layer.layout['text-font']] : [],
      )[0]
      m.addLayer({ id: 'counts', type: 'symbol', source: 'cells', layout: { 'text-field': ['to-string', ['get', 'count']], 'text-font': font ?? ['Noto Sans Regular'], 'text-size': 12 }, paint: { 'text-color': '#ffffff' } })
      setLoaded(true)
    })
    map.current = m
    return () => {
      m.remove()
      map.current = null
      setLoaded(false)
    }
  }, [attempt])

  useEffect(() => {
    const m = map.current
    if (!m || !loaded) return
    ;(m.getSource('cells') as maplibregl.GeoJSONSource | undefined)?.setData(toGeoJson(cells))
    if (cells.length > 0) {
      const bounds = new maplibregl.LngLatBounds()
      cells.forEach((c) => bounds.extend([c.longitude, c.latitude]))
      m.fitBounds(bounds, { padding: 60, maxZoom: 11, duration: 0 })
    }
  }, [cells, loaded])

  return (
    <div className="relative">
      <div ref={container} className="h-[480px] w-full rounded-lg" role="region" aria-label="Mapa de atenciones" />
      {error && (
        <div role="alert" className="absolute left-3 top-3 rounded bg-surface px-3 py-2 text-xs text-danger">
          <p>{error}</p>
          <button type="button" className="mt-1 underline" onClick={() => { setError(null); setAttempt((value) => value + 1) }}>Reintentar mapa</button>
        </div>
      )}
    </div>
  )
}
