import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { Button } from '../components/Button'
import { FullScreenMessage } from '../components/FullScreenMessage'
import { useAuth } from './AuthContext'
import { canUseAdminWeb } from './roles'
import { SignedInContext } from './SignedInContext'

export function RequireAdmin({ children }: { children: ReactNode }) {
  const { state, signOut, retry } = useAuth()
  const location = useLocation()

  if (state.status === 'loading') return <FullScreenMessage title="Cargando sesión…" />
  if (state.status === 'signedOut') {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />
  }
  if (state.status === 'error') {
    return (
      <FullScreenMessage title="No se pudo validar tu perfil">
        <p>{state.message}</p>
        <div className="flex justify-center gap-2">
          <Button onClick={retry}>Reintentar</Button>
          <Button variant="secondary" onClick={() => void signOut()}>Cerrar sesión</Button>
        </div>
      </FullScreenMessage>
    )
  }
  if (!canUseAdminWeb(state.me)) {
    return (
      <FullScreenMessage title="Sin acceso al panel de administración">
        <p>Tu rol no tiene permisos de administración. Usa la aplicación móvil para registrar atenciones.</p>
        <Button variant="secondary" onClick={() => void signOut()}>Cerrar sesión</Button>
      </FullScreenMessage>
    )
  }
  return <SignedInContext.Provider value={{ me: state.me }}>{children}</SignedInContext.Provider>
}
