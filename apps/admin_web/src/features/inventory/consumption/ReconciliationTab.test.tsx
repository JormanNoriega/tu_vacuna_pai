import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ReconciliationTab } from './ReconciliationTab'

// La API se sustituye en `fetch`: rutas, 204 y cuerpos pasan por el cliente real.
const server = vi.hoisted(() => {
  const state = { activation: null as unknown, rows: [] as unknown[], sent: [] as { method: string; path: string; body: unknown }[] }
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : new Request(String(input), init)
    const url = new URL(request.url)
    const json = (body: unknown, status = 200) =>
      new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
    if (request.method !== 'GET') {
      state.sent.push({ method: request.method, path: url.pathname, body: JSON.parse(await request.text()) })
      return json({}, 201)
    }
    if (url.pathname.endsWith('/consumption/activation')) return state.activation ? json(state.activation) : new Response(null, { status: 204 })
    return json(state.rows)
  }) as typeof fetch
  return state
})
vi.mock('../../../lib/supabase', () => ({ supabase: { auth: { getSession: async () => ({ data: { session: null } }) } } }))

const row = (over: object) => ({
  doseId: 'd1', vaccinatorId: 'u1', vaccinatorName: 'Vacunadora Uno', vaccineName: 'BCG', lotNumber: 'L-1', expiresOn: '2027-01-01',
  outcome: 'INCIDENT', reason: 'NO_BALANCE', state: 'PENDING', critical: false, doseCancelled: false,
  appliedAt: '2026-12-20T15:00:00Z', recordedAt: '2026-12-20T15:00:01Z', actions: [], ...over,
})

function open(canWrite = true) {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ReconciliationTab institutionId="i1" canWrite={canWrite} />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  server.activation = null
  server.rows = []
  server.sent = []
  HTMLDialogElement.prototype.showModal = function () { this.open = true }
  HTMLDialogElement.prototype.close = function () { this.open = false }
})

it('muestra la institución sin activar cuando la API responde 204', async () => {
  open()
  expect(await screen.findByText('Sin activar')).toBeInTheDocument()
  expect(await screen.findByText('No hay dosis en esta vista.')).toBeInTheDocument()
})

it('no activa si se rechaza la confirmación y programa en hora de Colombia', async () => {
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false)
  open()
  await userEvent.click(await screen.findByRole('button', { name: 'Activar ahora' }))
  expect(confirm).toHaveBeenCalled()
  expect(server.sent).toEqual([])
  await userEvent.type(screen.getByLabelText('o programar (hora de Colombia)'), '2027-01-01T08:00')
  await userEvent.click(screen.getByRole('button', { name: 'Programar' }))
  await waitFor(() => expect(server.sent).toHaveLength(1))
  expect(server.sent[0]).toMatchObject({ method: 'PUT', body: { enabledAt: '2027-01-01T08:00:00-05:00' } })
})

it('destaca el lote vencido y envía la decisión con motivo', async () => {
  server.rows = [row({ reason: 'EXPIRED_LOT', critical: true })]
  open()
  expect(await screen.findByRole('alert')).toHaveTextContent('lote vencido')
  await userEvent.click(screen.getByRole('button', { name: 'Decidir' }))
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.selectOptions(dialog.getByLabelText('Decisión'), 'DOCUMENT')
  await userEvent.type(dialog.getByLabelText('Motivo *'), 'Revisada')
  await userEvent.click(dialog.getByRole('button', { name: 'Registrar decisión' }))
  await waitFor(() => expect(server.sent).toHaveLength(1))
  expect(server.sent[0]!.path).toMatch(/\/institutions\/i1\/inventory\/consumption\/reconciliation\/d1\/actions$/)
  expect(server.sent[0]!.body).toEqual({ id: expect.any(String), action: 'DOCUMENT', note: 'Revisada' })
})

it('una dosis anulada solo admite revertir o mantener', async () => {
  server.rows = [row({ outcome: 'CONSUMED', reason: null, state: 'CANCELLED_REVIEW', doseCancelled: true, vialNumber: 7 })]
  open()
  expect(await screen.findByText('F-000007')).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Decidir' }))
  const options = within(await screen.findByRole('dialog')).getAllByRole('option').map((o) => (o as HTMLOptionElement).value)
  expect(options).toEqual(['REVERSE', 'KEEP'])
})

it('el multidosis pendiente y los usuarios de solo lectura no tienen decisiones', async () => {
  server.rows = [row({ outcome: 'MULTIDOSE_PENDING', reason: null, state: 'MULTIDOSE_PENDING' }), row({ doseId: 'd2' })]
  open(false)
  expect(await screen.findByText('Incidencia pendiente')).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Decidir' })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: 'Activar ahora' })).not.toBeInTheDocument()
})
