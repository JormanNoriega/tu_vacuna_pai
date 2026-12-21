import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { SignedInContext } from '../../../auth/SignedInContext'
import { CampaignsTab } from '../CampaignsTab'
import { CampaignDetailPage } from './CampaignDetailPage'

// La API se sustituye en `fetch`: rutas y cuerpos pasan por el cliente real.
const server = vi.hoisted(() => {
  const state = { get: {} as Record<string, unknown>, sent: [] as { method: string; path: string; body: unknown }[], points: [] as { label: string }[] }
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : new Request(String(input), init)
    const path = new URL(request.url).pathname.replace(/^.*\/(inventory|api\/v1)\//, '')
    if (request.method !== 'GET') {
      const text = await request.text()
      state.sent.push({ method: request.method, path, body: text ? JSON.parse(text) : undefined })
      return new Response(null, { status: 204 })
    }
    return new Response(JSON.stringify(state.get[path] ?? []), { status: 200, headers: { 'Content-Type': 'application/json' } })
  }) as typeof fetch
  return state
})
vi.mock('../../../lib/supabase', () => ({ supabase: { auth: { getSession: async () => ({ data: { session: null } }) } } }))
vi.mock('./PlaceMap', () => ({
  default: ({ points, onPick }: { points: { label: string }[]; onPick?: (lat: number, lng: number) => void }) => {
    server.points = points
    return onPick ? <button type="button" onClick={() => onPick(5.1, -75.2)}>marcar</button> : <div>mapa</div>
  },
}))

const place = (over: object) => ({
  id: 'p1', name: 'El Salado', kind: 'VEREDA', departmentId: 'd1', departmentName: 'Caldas', municipalityId: 'm1', municipalityName: 'Aguadas', officialCode: null,
  latitude: 5.6, longitude: -75.4, active: true, used: true, vaccinatorIds: ['u1'], attentions: 4, people: 4, doses: 6, ...over,
})
const member = (over: object) => ({
  vaccinatorId: 'u1', name: 'Vacunadora Uno', inTeam: true, placeIds: ['p1'], attentions: 5, people: 5, doses: 7, lastRecordAt: '2026-12-20T15:00:00Z',
  deliveredVials: 10, receivedVials: 10, pendingReceipt: false, liquidationNumber: null, liquidationId: null, accounts: 'PENDING', removable: false, ...over,
})
const detail = (over: object) => ({
  id: 'j1', name: 'Vereda Alta', location: 'El Salado', startsOn: '2026-12-01', endsOn: '2026-12-20', status: 'ACTIVE', goalPeople: null, finishedAt: null, finishedByName: null,
  accounts: 'OPEN', lastRecordAt: '2026-12-20T15:00:00Z',
  totals: { attentions: 5, people: 5, doses: 7, deliveredVials: 10, receivedVials: 10, consumedVials: null, pendingIncidents: 0, dosesWithoutEffect: 7, multidosePending: 0 },
  places: [place({}), place({ id: 'p2', name: 'La Unión', latitude: null, longitude: null, vaccinatorIds: [], attentions: 0, people: 0, doses: 0 })],
  team: [member({}), member({ vaccinatorId: 'u2', name: 'Vacunador Dos', placeIds: [], attentions: 0, deliveredVials: 0, receivedVials: 0, accounts: 'NOT_NEEDED', removable: true })],
  days: [{ day: '2026-12-02', attentions: 2, doses: 3 }, { day: '2026-12-10', attentions: 3, doses: 4 }], vaccines: [{ vaccineName: 'BCG', doses: 7 }], noticeCount: 0, notices: [], ...over,
})

const permissions = ['INVENTORY_READ', 'INVENTORY_WRITE', 'ATTENTION_READ']
function show(path = '/entregas/jornadas/j1', granted = permissions) {
  render(
    <SignedInContext.Provider value={{ me: { institution: { id: 'i1' }, permissions: granted } as never }}>
      <MemoryRouter initialEntries={[path]}>
        <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
          <Routes>
            <Route path="/entregas/jornadas/:campaignId" element={<CampaignDetailPage />} />
            <Route path="/entregas" element={<CampaignsTab institutionId="i1" canWrite />} />
          </Routes>
        </QueryClientProvider>
      </MemoryRouter>
    </SignedInContext.Provider>,
  )
}

beforeEach(() => {
  server.get = { 'campaigns/j1': detail({}), places: [place({}), place({ id: 'p2', name: 'La Unión' }), place({ id: 'p3', name: 'Cerrada', active: false })] }
  server.sent = []
  server.points = []
  HTMLDialogElement.prototype.showModal = function () { this.open = true }
  HTMLDialogElement.prototype.close = function () { this.open = false }
  vi.spyOn(window, 'confirm').mockReturnValue(true)
})

it('sin consumo activo ni meta no inventa cifras, y no habla de sobrante', async () => {
  show()
  expect(await screen.findByText('No disponible')).toBeInTheDocument()
  expect(screen.queryByText(/% de la meta/)).not.toBeInTheDocument()
  expect(screen.queryByText(/sobrante/i)).not.toBeInTheDocument()
  expect(screen.getByText(/Puede haber teléfonos sin sincronizar/)).toBeInTheDocument()
})

it('con meta de personas muestra el porcentaje', async () => {
  server.get['campaigns/j1'] = detail({ goalPeople: 20 })
  show()
  expect(await screen.findByText('25 % de la meta de 20')).toBeInTheDocument()
})

it('el mapa solo recibe lugares con punto; los demás siguen en la lista', async () => {
  show()
  await screen.findByText('mapa')
  expect(server.points.map((p) => p.label)).toEqual(['El Salado · 4'])
  expect(screen.getByText(/sin punto en el mapa/)).toBeInTheDocument()
  expect(screen.getByText('1 atención en otro lugar o sin indicar.')).toBeInTheDocument()
})

it('finalizar avisa quién no ha liquidado, sin bloquear', async () => {
  show()
  await userEvent.click(await screen.findByRole('button', { name: 'Finalizar' }))
  const dialog = within(await screen.findByRole('dialog'))
  expect(await dialog.findByText(/Sin liquidación al día/)).toHaveTextContent('Vacunadora Uno')
  expect(dialog.getByText(/Sin liquidación al día/)).not.toHaveTextContent('Vacunador Dos')
  await userEvent.click(dialog.getByRole('button', { name: 'Finalizar jornada' }))
  await waitFor(() => expect(server.sent[0]).toMatchObject({ method: 'POST', path: 'campaigns/j1/finish' }))
})

it('una jornada finalizada no se edita y muestra si llegaron registros después', async () => {
  server.get['campaigns/j1'] = detail({ status: 'FINISHED', accounts: 'OUTDATED', finishedAt: '2026-12-20T20:00:00Z', finishedByName: 'Admin' })
  show()
  expect(await screen.findByText('Revisar: llegaron registros después')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Editar' })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Finalizar' })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /Lugares de/ })).not.toBeInTheDocument()
})

it('al acortar las fechas avisa cuántas atenciones quedan fuera y rehace el texto del lugar', async () => {
  server.get['campaigns/j1'] = detail({ places: [place({})] })
  show()
  await userEvent.click(await screen.findByRole('button', { name: 'Editar' }))
  const dialog = within(await screen.findByRole('dialog'))
  const start = dialog.getByLabelText('Inicio *')
  await userEvent.clear(start)
  await userEvent.type(start, '2026-12-05')
  expect(dialog.getByText(/2 atenciones ya registradas quedan fuera/)).toBeInTheDocument()
  // Un lugar desactivado que la jornada no usa no se ofrece.
  expect(dialog.queryByLabelText(/Cerrada/)).not.toBeInTheDocument()
  await userEvent.click(await dialog.findByLabelText(/La Unión/))
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar' }))
  await waitFor(() => expect(server.sent[0]).toEqual({ method: 'PUT', path: 'campaigns/j1', body: {
    name: 'Vereda Alta', location: null, startsOn: '2026-12-05', endsOn: '2026-12-20', goalPeople: null, placeIds: ['p1', 'p2'],
  } }))
})

it('reparte lugares y solo retira a quien no tiene movimientos', async () => {
  show()
  await userEvent.click(await screen.findByRole('button', { name: 'Lugares de Vacunador Dos' }))
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.click(dialog.getByLabelText('La Unión'))
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar' }))
  await waitFor(() => expect(server.sent[0]).toEqual({ method: 'PUT', path: 'campaigns/j1/participants/u2', body: { placeIds: ['p2'] } }))
  expect(screen.queryByRole('button', { name: 'Retirar a Vacunadora Uno' })).not.toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Retirar a Vacunador Dos' }))
  await waitFor(() => expect(server.sent[1]).toEqual({ method: 'DELETE', path: 'campaigns/j1/participants/u2', body: undefined }))
})

it('corregir la jornada de una atención exige un cambio y un motivo', async () => {
  server.get['campaigns/j1'] = detail({ noticeCount: 1, notices: [{ attentionId: 'a1', consecutive: 12, attentionDate: '2026-12-20T15:00:00Z', vaccinatorName: 'Vacunadora Uno', kind: 'LATE' }] })
  server.get.campaigns = [{ id: 'j1', name: 'Vereda Alta', location: 'x', startsOn: '2026-12-01', endsOn: '2026-12-20', status: 'ACTIVE' }]
  server.get['attention-campaigns/a1'] = { attentionId: 'a1', campaignId: 'j1', campaignName: 'Vereda Alta', placeId: 'p1', placeName: 'El Salado', changes: [] }
  show()
  expect(await screen.findByText('Llegó después de finalizar la jornada')).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Revisar' }))
  const dialog = within(await screen.findByRole('dialog'))
  const save = await dialog.findByRole('button', { name: 'Guardar corrección' })
  await userEvent.type(dialog.getByLabelText('Motivo *'), 'Fue en la sede')
  expect(save).toBeDisabled()
  await userEvent.selectOptions(dialog.getByLabelText('Jornada'), '')
  expect(dialog.queryByLabelText('Lugar')).not.toBeInTheDocument()
  await userEvent.click(save)
  await waitFor(() => expect(server.sent[0]).toEqual({ method: 'PUT', path: 'attention-campaigns/a1', body: {
    id: expect.any(String), campaignId: null, placeId: null, note: 'Fue en la sede',
  } }))
})

it('solo lectura: ni edita la jornada ni lista atenciones sin su permiso', async () => {
  show('/entregas/jornadas/j1', ['INVENTORY_READ'])
  await screen.findByText('Vacunador Dos')
  for (const name of ['Editar', 'Finalizar', 'Agregar', 'Retirar a Vacunador Dos', 'Jornada']) {
    expect(screen.queryByRole('button', { name })).not.toBeInTheDocument()
  }
  expect(screen.queryByText(/500 más recientes/)).not.toBeInTheDocument()
})

it('crea un lugar con el municipio oficial y el punto marcado en el mapa', async () => {
  server.get['catalogs/geo/departments'] = [{ id: 'd1', name: 'Caldas' }]
  server.get['catalogs/geo/municipalities'] = [{ id: 'm1', name: 'Aguadas' }]
  show('/entregas')
  await userEvent.click(await screen.findByRole('button', { name: 'Nuevo lugar' }))
  const dialog = within(await screen.findByRole('dialog'))
  await dialog.findByRole('option', { name: 'Caldas' })
  await userEvent.selectOptions(dialog.getByLabelText('Departamento *'), 'd1')
  await dialog.findByRole('option', { name: 'Aguadas' })
  await userEvent.selectOptions(dialog.getByLabelText('Municipio *'), 'm1')
  await userEvent.type(dialog.getByLabelText('Nombre *'), ' Vereda Nueva ')
  await userEvent.type(dialog.getByLabelText('Latitud'), '5')
  expect(dialog.getByRole('button', { name: 'Guardar' })).toBeDisabled()
  await userEvent.click(await dialog.findByRole('button', { name: 'marcar' }))
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar' }))
  await waitFor(() => expect(server.sent[0]).toEqual({ method: 'PUT', path: expect.stringMatching(/^places\/[0-9a-f-]{36}$/), body: {
    municipalityId: 'm1', kind: 'VEREDA', name: 'Vereda Nueva', officialCode: null, latitude: 5.1, longitude: -75.2, active: true,
  } }))
})

it('la lista avisa de las atenciones cuya jornada no se reconoció', async () => {
  server.get['campaign-notices'] = [{ attentionId: 'a9', consecutive: null, attentionDate: '2026-12-20T15:00:00Z', vaccinatorName: 'Vacunadora Uno', kind: 'UNKNOWN_CAMPAIGN' }]
  show('/entregas')
  expect(await screen.findByText('Atenciones por revisar (1)')).toBeInTheDocument()
  expect(screen.getByText('No se reconoció la jornada')).toBeInTheDocument()
})
