import createClient, { type Middleware } from 'openapi-fetch'
import type { components, paths } from './schema'
import { env } from '../lib/env'
import { supabase } from '../lib/supabase'

export type Schemas = components['schemas']
export type Me = Schemas['MeResponse']

/** Error de la API Spring: el cuerpo sigue `ErrorResponse(error, message)`. */
export class ApiError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

const authMiddleware: Middleware = {
  async onRequest({ request }) {
    const { data } = await supabase.auth.getSession()
    const token = data.session?.access_token
    if (token) request.headers.set('Authorization', `Bearer ${token}`)
    return request
  },
}

export const api = createClient<paths>({ baseUrl: env.apiBaseUrl })
api.use(authMiddleware)

/**
 * Devuelve `data` o lanza `ApiError`. Así TanStack Query distingue un fallo
 * (estado "no disponible") de una respuesta válida con ceros.
 */
export async function unwrap<T>(
  call: Promise<{ data?: T; error?: unknown; response: Response }>,
): Promise<T> {
  const { data, error, response } = await call
  if (error !== undefined || !response.ok) {
    const body = (error ?? {}) as { error?: string; message?: string }
    throw new ApiError(
      response.status,
      body.error ?? `HTTP_${response.status}`,
      body.message ?? 'No se pudo completar la consulta.',
    )
  }
  return data as T
}
