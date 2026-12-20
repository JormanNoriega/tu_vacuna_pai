import { act, fireEvent, render, screen } from '@testing-library/react'
import { GeoMap } from './GeographyPage'

const maps = vi.hoisted(() => [] as Array<{
  handlers: Record<string, () => void>
  addLayer: ReturnType<typeof vi.fn>
  remove: ReturnType<typeof vi.fn>
}>)

vi.mock('maplibre-gl', () => ({
  Map: class {
    handlers: Record<string, () => void> = {}
    addLayer = vi.fn()
    addSource = vi.fn()
    addControl = vi.fn()
    remove = vi.fn()
    getStyle = () => ({ layers: [{ type: 'symbol', layout: { 'text-font': ['Noto Sans Regular'] } }] })
    getSource = () => ({ setData: vi.fn() })
    on(event: string, handler: () => void) { this.handlers[event] = handler }
    constructor() { maps.push(this) }
  },
  NavigationControl: class {},
}))

beforeEach(() => { maps.length = 0 })

it('usa la fuente del mapa y permite reintentar si falla un recurso', () => {
  render(<GeoMap cells={[]} />)
  const first = maps[0]!
  act(() => first.handlers.load!())
  expect(first.addLayer).toHaveBeenCalledWith(expect.objectContaining({
    id: 'counts',
    layout: expect.objectContaining({ 'text-font': ['Noto Sans Regular'] }),
  }))
  act(() => first.handlers.error!())
  expect(screen.getByRole('alert')).toHaveTextContent('Algunos recursos del mapa')
  fireEvent.click(screen.getByRole('button', { name: 'Reintentar mapa' }))
  expect(first.remove).toHaveBeenCalled()
  expect(maps).toHaveLength(2)
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
})
