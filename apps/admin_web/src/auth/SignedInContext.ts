import { createContext, useContext } from 'react'
import type { Me } from '../api/client'

export const SignedInContext = createContext<{ me: Me } | null>(null)

/** Perfil garantizado dentro de las rutas protegidas por <RequireAdmin>. */
export function useSignedIn() {
  const ctx = useContext(SignedInContext)
  if (!ctx) throw new Error('useSignedIn debe usarse dentro de <RequireAdmin>.')
  return ctx
}
