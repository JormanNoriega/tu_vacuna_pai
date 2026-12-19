import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import type { Session } from '@supabase/supabase-js'
import { AuthContext, type AuthState } from './AuthContext'
import { RequireAdmin } from './RequireAdmin'

const session = {} as Session

function renderWith(state: AuthState) {
  return render(
    <AuthContext.Provider value={{ state, signIn: vi.fn(), signOut: vi.fn(), retry: vi.fn() }}>
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/login" element={<p>login</p>} />
          <Route path="/" element={<RequireAdmin><p>panel</p></RequireAdmin>} />
        </Routes>
      </MemoryRouter>
    </AuthContext.Provider>,
  )
}

describe('RequireAdmin', () => {
  it('redirige al login sin sesión', () => {
    renderWith({ status: 'signedOut' })
    expect(screen.getByText('login')).toBeInTheDocument()
  })

  it('muestra el panel a un administrador', () => {
    renderWith({ status: 'signedIn', session, me: { roles: ['ADMIN_INSTITUTION'] } })
    expect(screen.getByText('panel')).toBeInTheDocument()
  })

  it('bloquea a un vacunador', () => {
    renderWith({ status: 'signedIn', session, me: { roles: ['VACCINATOR'] } })
    expect(screen.getByText('Sin acceso al panel de administración')).toBeInTheDocument()
    expect(screen.queryByText('panel')).not.toBeInTheDocument()
  })

  it('ofrece reintentar si /me falla', () => {
    renderWith({ status: 'error', session, message: 'API caída' })
    expect(screen.getByText('API caída')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Reintentar' })).toBeInTheDocument()
  })
})
