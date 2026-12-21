import { lazy, Suspense, useState, type FormEvent } from 'react'
import type { Schemas } from '../../../api/client'
import { Button } from '../../../components/Button'
import { Dialog } from '../../../components/Dialog'
import { Card, CardHeader, EmptyState, ErrorBanner, Field, Input, Select, StatusBadge, Table, TableFooter, Toolbar } from '../../../components/ui'
import { useOperationId } from '../../../components/useOperationId'
import { useDepartments, useMunicipalities } from '../../patients/api'
import { useInvPost, usePlaces } from '../api'
import type { Place, PlaceKind } from '../types'
import { placeKindLabel } from './labels'

const PlaceMap = lazy(() => import('./PlaceMap'))

/** Lugares propios de la institución: el catálogo oficial llega hasta el municipio. */
export function PlacesCard({ institutionId, canWrite }: { institutionId: string; canWrite: boolean }) {
  const places = usePlaces(institutionId)
  const [editing, setEditing] = useState<Place | 'new' | null>(null)
  const [search, setSearch] = useState('')
  const text = search.trim().toLowerCase()
  const visible = (places.data ?? []).filter((p) => !text || `${p.name} ${p.municipalityName}`.toLowerCase().includes(text))

  return (
    <Card className="p-0">
      <CardHeader
        title="Lugares"
        description="Veredas, corregimientos, barrios y puestos donde se hacen las jornadas."
        actions={canWrite && <Button variant="secondary" onClick={() => setEditing('new')}>Nuevo lugar</Button>}
      />
      {places.isError ? (
        <div className="p-5"><ErrorBanner message={`No se pudieron consultar los lugares: ${places.error.message}`} onRetry={() => void places.refetch()} /></div>
      ) : (
        <>
          {(places.data?.length ?? 0) > 8 && (
            <Toolbar><Input type="search" aria-label="Buscar lugar" placeholder="Buscar por lugar o municipio" value={search} onChange={(e) => setSearch(e.target.value)} className="w-72" /></Toolbar>
          )}
          <Table head={['Lugar', 'Tipo', 'Municipio', 'Punto en el mapa', 'Estado', '']}>
            {visible.map((p) => (
              <tr key={p.id}>
                <td className="px-3 py-2 font-medium">{p.name}</td>
                <td className="px-3 py-2">{placeKindLabel[p.kind]}</td>
                <td className="px-3 py-2">{p.municipalityName}, {p.departmentName}</td>
                <td className="px-3 py-2">{p.latitude == null ? 'Sin marcar' : 'Marcado'}</td>
                <td className="px-3 py-2"><StatusBadge status={p.active ? 'ACTIVE' : 'INACTIVE'} /></td>
                <td className="px-3 py-2 text-right">
                  {canWrite && <Button variant="secondary" aria-label={`Editar ${p.name}`} onClick={() => setEditing(p)}>Editar</Button>}
                </td>
              </tr>
            ))}
          </Table>
          {places.isPending && <EmptyState>Cargando…</EmptyState>}
          {places.data?.length === 0 && <EmptyState>Aún no hay lugares registrados.</EmptyState>}
          {places.data && places.data.length > 0 && visible.length === 0 && <EmptyState>Ningún lugar coincide con la búsqueda.</EmptyState>}
        </>
      )}
      <TableFooter>{places.data?.length ?? 0} lugares</TableFooter>
      <Dialog open={editing !== null} onClose={() => setEditing(null)} title={editing === 'new' ? 'Nuevo lugar' : 'Editar lugar'}>
        {editing && <PlaceForm institutionId={institutionId} place={editing === 'new' ? undefined : editing} onClose={() => setEditing(null)} />}
      </Dialog>
    </Card>
  )
}

function PlaceForm({ institutionId, place, onClose }: { institutionId: string; place?: Place; onClose: () => void }) {
  const save = useInvPost<Schemas['InvPlaceRequest']>(institutionId, 'PUT')
  const newId = useOperationId()
  const departments = useDepartments(true)
  const [departmentId, setDepartment] = useState(place?.departmentId ?? '')
  const municipalities = useMunicipalities(departmentId)
  const [municipalityId, setMunicipality] = useState(place?.municipalityId ?? '')
  const [kind, setKind] = useState<PlaceKind>(place?.kind ?? 'VEREDA')
  const [name, setName] = useState(place?.name ?? '')
  const [officialCode, setOfficialCode] = useState(place?.officialCode ?? '')
  const [latitude, setLatitude] = useState(place?.latitude?.toString() ?? '')
  const [longitude, setLongitude] = useState(place?.longitude?.toString() ?? '')
  const [active, setActive] = useState(place?.active ?? true)
  const incomplete = (latitude === '') !== (longitude === '')
  const marked = latitude !== '' && longitude !== ''
  const inRange = Math.abs(Number(latitude)) <= 90 && Math.abs(Number(longitude)) <= 180

  async function onSubmit(e: FormEvent) {
    e.preventDefault()
    if (incomplete) return
    try {
      await save.mutateAsync({
        resource: `places/${encodeURIComponent(place?.id ?? newId.current)}`,
        body: {
          municipalityId, kind, name: name.trim(), officialCode: officialCode.trim() || null,
          latitude: marked ? Number(latitude) : null, longitude: marked ? Number(longitude) : null, active,
        },
      })
      onClose()
    } catch { /* save.error */ }
  }

  return (
    <form onSubmit={onSubmit} className="grid gap-4 sm:grid-cols-2">
      <Field label="Departamento *">
        <Select required value={departmentId} onChange={(e) => { setDepartment(e.target.value); setMunicipality('') }}>
          <option value="">Selecciona…</option>
          {departments.data?.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
        </Select>
      </Field>
      <Field label="Municipio *">
        <Select required value={municipalityId} onChange={(e) => setMunicipality(e.target.value)} disabled={!departmentId}>
          <option value="">Selecciona…</option>
          {municipalities.data?.map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
        </Select>
      </Field>
      <Field label="Tipo *">
        <Select value={kind} onChange={(e) => setKind(e.target.value as PlaceKind)}>
          {Object.entries(placeKindLabel).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </Select>
      </Field>
      <Field label="Nombre *"><Input required maxLength={120} value={name} onChange={(e) => setName(e.target.value)} /></Field>
      <Field label="Código oficial"><Input maxLength={30} value={officialCode} onChange={(e) => setOfficialCode(e.target.value)} /></Field>
      <div className="space-y-3 sm:col-span-2">
        <p className="text-sm text-muted">Punto de referencia (opcional): toca el mapa para marcarlo. No es un límite del lugar.</p>
        <Suspense fallback={<EmptyState>Cargando mapa…</EmptyState>}>
          <PlaceMap
            points={marked && inRange ? [{ id: 'punto', label: name.trim() || 'Lugar', latitude: Number(latitude), longitude: Number(longitude), active: true }] : []}
            onPick={(lat, lng) => { setLatitude(String(lat)); setLongitude(String(lng)) }}
          />
        </Suspense>
        <div className="flex flex-wrap items-end gap-3">
          <Field label="Latitud"><Input type="number" step="any" min={-90} max={90} value={latitude} onChange={(e) => setLatitude(e.target.value)} /></Field>
          <Field label="Longitud"><Input type="number" step="any" min={-180} max={180} value={longitude} onChange={(e) => setLongitude(e.target.value)} /></Field>
          {(latitude || longitude) && <Button variant="secondary" onClick={() => { setLatitude(''); setLongitude('') }}>Quitar punto</Button>}
        </div>
        {incomplete && <p className="text-sm text-danger">Escribe latitud y longitud, o deja ambas vacías.</p>}
      </div>
      {place && (
        <label className="flex items-center gap-2 text-sm sm:col-span-2">
          <input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} />
          Activo: se puede elegir en jornadas nuevas
        </label>
      )}
      {save.isError && <div className="sm:col-span-2"><ErrorBanner message={save.error.message} /></div>}
      <div className="flex justify-end gap-2 sm:col-span-2">
        <Button variant="secondary" onClick={onClose}>Cancelar</Button>
        <Button type="submit" disabled={save.isPending || incomplete}>Guardar</Button>
      </div>
    </form>
  )
}
