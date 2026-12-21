import { useEffect, useRef, useState } from 'react'
import * as maplibregl from 'maplibre-gl'
import 'maplibre-gl/dist/maplibre-gl.css'

const STYLE_URL = import.meta.env.VITE_MAP_STYLE_URL || 'https://tiles.openfreemap.org/styles/liberty'

export type MapPoint = { id: string; label: string; latitude: number; longitude: number; active: boolean }

/**
 * Puntos de referencia de los lugares. Nunca recibe coordenadas de atenciones.
 * Con `onPick`, tocar el mapa elige un punto.
 */
export default function PlaceMap({ points, onPick }: { points: MapPoint[]; onPick?: (latitude: number, longitude: number) => void }) {
  const container = useRef<HTMLDivElement>(null)
  const map = useRef<maplibregl.Map | null>(null)
  const pick = useRef(onPick)
  const [error, setError] = useState<string | null>(null)
  useEffect(() => { pick.current = onPick }, [onPick])

  useEffect(() => {
    if (!container.current) return
    let m: maplibregl.Map
    try {
      m = new maplibregl.Map({ container: container.current, style: STYLE_URL, center: [-74.1, 4.6], zoom: 4 })
    } catch {
      // eslint-disable-next-line react-hooks/set-state-in-effect
      setError('No se pudo iniciar el mapa. Los lugares siguen en la lista.')
      return
    }
    m.addControl(new maplibregl.NavigationControl(), 'top-right')
    m.on('error', () => setError('Algunos recursos del mapa no se pudieron cargar.'))
    m.on('click', (e) => pick.current?.(Number(e.lngLat.lat.toFixed(6)), Number(e.lngLat.lng.toFixed(6))))
    map.current = m
    return () => {
      m.remove()
      map.current = null
    }
  }, [])

  // Cambia solo si cambian los puntos, no en cada render del formulario.
  const signature = JSON.stringify(points)
  useEffect(() => {
    const m = map.current
    if (!m) return
    const current = JSON.parse(signature) as MapPoint[]
    const markers = current.map((p) => {
      const el = document.createElement('div')
      el.className = `rounded-full border-2 border-white px-2 py-0.5 text-xs font-semibold shadow ${p.active ? 'bg-primary text-white' : 'bg-white text-ink'}`
      el.textContent = p.label
      return new maplibregl.Marker({ element: el }).setLngLat([p.longitude, p.latitude]).addTo(m)
    })
    if (current.length > 0 && !pick.current) {
      const bounds = new maplibregl.LngLatBounds()
      current.forEach((p) => bounds.extend([p.longitude, p.latitude]))
      m.fitBounds(bounds, { padding: 60, maxZoom: 12, duration: 0 })
    } else if (current.length > 0 && m.getZoom() < 8) {
      m.jumpTo({ center: [current[0]!.longitude, current[0]!.latitude], zoom: 11 })
    }
    return () => markers.forEach((marker) => marker.remove())
  }, [signature])

  return (
    <div className="relative">
      <div ref={container} className={`w-full rounded-lg ${onPick ? 'h-64' : 'h-96'}`} role="region" aria-label="Mapa de lugares" />
      {error && <p role="alert" className="absolute top-3 left-3 rounded bg-surface px-3 py-2 text-xs text-danger">{error}</p>}
    </div>
  )
}
