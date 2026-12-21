import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { CampaignsTab } from '../CampaignsTab'
import { LiquidationsTab } from './LiquidationsTab'

// La API se sustituye en `fetch`: rutas y cuerpos pasan por el cliente real.
const server = vi.hoisted(() => {
  const state = { get: {} as Record<string, unknown>, sent: [] as { path: string; body: unknown }[], failWith: null as string | null }
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : new Request(String(input), init)
    const path = new URL(request.url).pathname.replace(/^.*\/inventory\//, '')
    const json = (body: unknown, status = 200) =>
      new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
    if (request.method !== 'GET') {
      state.sent.push({ path, body: JSON.parse(await request.text()) })
      return state.failWith ? json({ error: 'BAD_REQUEST', message: state.failWith }, 400) : json({}, 201)
    }
    if (/^liquidations\/[0-9a-f-]{36}$/.test(path)) return json({ error: 'NOT_FOUND', message: 'Sin detalle' }, 404)
    return json(state.get[path] ?? [])
  }) as typeof fetch
  return state
})
vi.mock('../../../lib/supabase', () => ({ supabase: { auth: { getSession: async () => ({ data: { session: null } }) } } }))

const line = (over: object) => ({
  custodyId: 'c1', lotId: 'l1', vaccineName: 'BCG', lotNumber: 'L-1', expiresOn: '2027-06-01', dosesPerVial: 1, multidose: false, expired: false,
  opening: 4, received: 20, adopted: 0, returned: 3, incidents: 0, consumed: 15, reversed: 0, lateMovements: 0, priorCorrections: 0, expected: 6,
  counted: 4, difference: -2, openVials: 0, exhaustedVials: 0, discardedVials: 0, discardedDoses: 0, returnsInTransit: 0, toReceive: 0, lateDoses: 0,
  adjustments: [], ...over,
})
const liquidation = (over: object) => ({
  id: 'q1', number: 7, vaccinatorId: 'u1', vaccinatorName: 'Vacunadora Uno', status: 'COUNTED', cutAt: '2026-12-20T15:00:00Z', countedBy: 'u1',
  countedByName: 'Vacunadora Uno', pendingIncidents: 0, lines: [line({})], doses: [], ...over,
})
const vaccinator = (over: object) => ({
  vaccinatorId: 'u1', vaccinatorName: 'Vacunadora Uno', heldVials: 6, lots: 1, lastCutAt: null, openLiquidationId: 'q1', pendingIncidents: 0,
  unadoptedAssignments: 0, ...over,
})

function show(node: React.ReactNode) {
  render(
    <MemoryRouter>
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{node}</QueryClientProvider>
    </MemoryRouter>,
  )
}

async function review(over: object, canWrite = true) {
  server.get = { 'liquidations/vaccinators': [vaccinator({})], 'liquidations/q1': liquidation(over) }
  show(<LiquidationsTab institutionId="i1" canWrite={canWrite} />)
  await userEvent.click(await screen.findByRole('button', { name: 'Revisar' }))
  await screen.findByText(/Liquidación N\.º 7/)
}

beforeEach(() => {
  server.get = {}
  server.sent = []
  server.failWith = null
  HTMLDialogElement.prototype.showModal = function () { this.open = true }
  HTMLDialogElement.prototype.close = function () { this.open = false }
  vi.spyOn(window, 'confirm').mockReturnValue(true)
})

it('solo cierra cuando la diferencia está repartida exactamente y la envía con signo', async () => {
  await review({})
  const close = screen.getByRole('button', { name: 'Cerrar liquidación' })
  expect(close).toBeDisabled()
  await userEvent.selectOptions(screen.getByLabelText('Motivo *'), 'BROKEN')
  await userEvent.type(screen.getByLabelText('Nota *'), 'Se cayó')
  expect(close).toBeEnabled()
  await userEvent.clear(screen.getByLabelText('Frascos *'))
  await userEvent.type(screen.getByLabelText('Frascos *'), '1')
  expect(screen.getByText('Faltan 1 por explicar.')).toBeInTheDocument()
  expect(close).toBeDisabled()
  await userEvent.click(screen.getByRole('button', { name: 'Otro motivo' }))
  await userEvent.selectOptions(screen.getAllByLabelText('Motivo *')[1]!, 'UNEXPLAINED')
  await userEvent.type(screen.getAllByLabelText('Nota *')[1]!, 'No aparece')
  expect(screen.getByText(/no es una pérdida/)).toBeInTheDocument()
  await userEvent.click(close)
  await waitFor(() => expect(server.sent).toHaveLength(1))
  expect(server.sent[0]).toEqual({
    path: 'liquidations/q1/close',
    body: { note: null, adjustments: [
      { custodyId: 'c1', reason: 'BROKEN', signedVials: -1, note: 'Se cayó' },
      { custodyId: 'c1', reason: 'UNEXPLAINED', signedVials: -1, note: 'No aparece' },
    ] },
  })
})

it('un sobrante no ofrece motivos de pérdida', async () => {
  await review({ lines: [line({ counted: 8, difference: 2 })] })
  const values = within(screen.getByLabelText('Motivo *')).getAllByRole('option').map((o) => (o as HTMLOptionElement).value)
  expect(values).toEqual(['', 'REGISTRATION_ERROR', 'UNEXPLAINED'])
})

it('las dosis por conciliar bloquean el cierre', async () => {
  await review({ lines: [line({ counted: 6, difference: 0 })], pendingIncidents: 2 })
  expect(screen.getByText(/Faltan 2 dosis por conciliar/)).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Cerrar liquidación' })).toBeDisabled()
})

it('el multidosis se muestra como evidencia y no pide explicación', async () => {
  await review({ lines: [line({ multidose: true, difference: null, openVials: 1, exhaustedVials: 2 })] })
  expect(screen.getByText('No conciliable')).toBeInTheDocument()
  expect(screen.getByText(/Multidosis pendiente: el conteo es evidencia/)).toBeInTheDocument()
  expect(screen.queryByLabelText('Motivo *')).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Cerrar liquidación' })).toBeEnabled()
})

it('muestra el rechazo del servidor y conserva lo escrito', async () => {
  await review({})
  server.failWith = 'cuenta de nuevo'
  await userEvent.selectOptions(screen.getByLabelText('Motivo *'), 'LOST')
  await userEvent.type(screen.getByLabelText('Nota *'), 'Extraviados')
  await userEvent.click(screen.getByRole('button', { name: 'Cerrar liquidación' }))
  expect(await screen.findByText(/cuenta de nuevo/)).toBeInTheDocument()
  expect(screen.getByLabelText('Nota *')).toHaveValue('Extraviados')
})

it('solo lectura: sin cerrar, anular ni contar', async () => {
  await review({}, false)
  for (const name of ['Cerrar liquidación', 'Anular conteo']) expect(screen.queryByRole('button', { name })).not.toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Volver' }))
  expect(screen.queryByRole('button', { name: 'Conteo presencial' })).not.toBeInTheDocument()
})

it('el conteo presencial explica por qué no se puede contar', async () => {
  server.get = {
    'liquidations/vaccinators': [vaccinator({ openLiquidationId: null })],
    'liquidations/sheet': { vaccinatorId: 'u1', openLiquidationId: null, blockers: ['El consumo de dosis no está activo.'], lines: [], campaigns: [] },
  }
  show(<LiquidationsTab institutionId="i1" canWrite />)
  await userEvent.click(await screen.findByRole('button', { name: 'Conteo presencial' }))
  expect(await screen.findByText('El consumo de dosis no está activo.')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Guardar conteo' })).not.toBeInTheDocument()
})

it('el conteo presencial envía todos los lotes, con evidencia solo en multidosis', async () => {
  const sheetLine = { lotId: 'l', vaccineName: 'BCG', expiresOn: '2027-06-01', expired: false, toReceiveVials: 0 }
  server.get = {
    'liquidations/vaccinators': [vaccinator({ openLiquidationId: null })],
    'liquidations/sheet': { vaccinatorId: 'u1', openLiquidationId: null, blockers: [], lines: [
      { ...sheetLine, custodyId: 'c1', lotNumber: 'L-1', dosesPerVial: 1, multidose: false },
      { ...sheetLine, custodyId: 'c2', lotNumber: 'L-2', dosesPerVial: 10, multidose: true },
    ], campaigns: [{ id: 'j1', name: 'Vereda Alta' }] },
  }
  show(<LiquidationsTab institutionId="i1" canWrite />)
  await userEvent.click(await screen.findByRole('button', { name: 'Conteo presencial' }))
  const dialog = within(await screen.findByRole('dialog'))
  const closed = await dialog.findAllByLabelText('Frascos cerrados *')
  await userEvent.type(closed[0]!, '0')
  await userEvent.type(closed[1]!, '3')
  await userEvent.type(dialog.getByLabelText('Abiertos'), '1')
  await userEvent.type(dialog.getByLabelText('Cómo se hizo el conteo *'), 'En la sede')
  await userEvent.selectOptions(dialog.getByLabelText('Jornada (opcional)'), 'Vereda Alta')
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar conteo' }))
  await waitFor(() => expect(server.sent).toHaveLength(1))
  expect(server.sent[0]).toEqual({ path: 'liquidations', body: {
    id: expect.any(String), vaccinatorId: 'u1', campaignId: 'j1', note: 'En la sede',
    lines: [{ custodyId: 'c1', closedVials: 0 }, { custodyId: 'c2', closedVials: 3, openVials: 1, exhaustedVials: 0, discardedVials: 0, discardedDoses: 0 }],
  } })
})

it('finalizar una jornada avisa quién no ha liquidado, sin bloquear', async () => {
  server.get = {
    campaigns: [{ id: 'j1', name: 'Vereda Alta', location: 'Alta', startsOn: '2026-12-01', endsOn: '2026-12-20', status: 'ACTIVE' }],
    'campaigns/j1/participants': [{ id: 'u1', name: 'Vacunadora Uno' }, { id: 'u2', name: 'Vacunador Dos' }],
    liquidations: [{ ...liquidation({ status: 'CLOSED' }), campaignId: 'j1' }],
  }
  show(<CampaignsTab institutionId="i1" canWrite />)
  await userEvent.click(await screen.findByRole('button', { name: 'Finalizar' }))
  const dialog = within(await screen.findByRole('dialog'))
  expect(await dialog.findByText(/sin liquidación cerrada/)).toHaveTextContent('Vacunador Dos')
  expect(dialog.getByText(/sin liquidación cerrada/)).not.toHaveTextContent('Vacunadora Uno')
  await userEvent.click(dialog.getByRole('button', { name: 'Finalizar jornada' }))
  await waitFor(() => expect(server.sent[0]?.path).toBe('campaigns/j1/finish'))
})
