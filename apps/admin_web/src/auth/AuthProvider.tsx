import { useEffect, useMemo, useState, type ReactNode } from 'react'
import type { Session } from '@supabase/supabase-js'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api, unwrap, type Me } from '../api/client'
import { supabase } from '../lib/supabase'
import { AuthContext, type AuthContextValue, type AuthState } from './AuthContext'

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [session, setSession] = useState<Session | null | undefined>(undefined)

  useEffect(() => {
    supabase.auth.getSession().then(({ data }) => setSession(data.session))
    const { data } = supabase.auth.onAuthStateChange((_event, next) => setSession(next))
    return () => data.subscription.unsubscribe()
  }, [])

  const userId = session?.user.id
  const meQuery = useQuery({
    queryKey: ['me', userId],
    queryFn: () => unwrap<Me>(api.GET('/me')),
    enabled: Boolean(userId),
    staleTime: 5 * 60_000,
    retry: 1,
  })

  const state: AuthState = useMemo(() => {
    if (session === undefined) return { status: 'loading' }
    if (session === null) return { status: 'signedOut' }
    if (meQuery.data) return { status: 'signedIn', session, me: meQuery.data }
    if (meQuery.isError) {
      return { status: 'error', session, message: meQuery.error.message }
    }
    return { status: 'loading' }
  }, [session, meQuery.data, meQuery.isError, meQuery.error])

  const value: AuthContextValue = useMemo(
    () => ({
      state,
      async signIn(email, password) {
        const { error } = await supabase.auth.signInWithPassword({ email, password })
        if (error) throw new Error('Correo o contraseña incorrectos.')
      },
      async signOut() {
        await supabase.auth.signOut()
        queryClient.clear()
      },
      retry: () => void meQuery.refetch(),
    }),
    [state, queryClient, meQuery],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
