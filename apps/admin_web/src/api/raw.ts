import { ApiError } from './client'
import { env } from '../lib/env'
import { supabase } from '../lib/supabase'

/**
 * Petición JSON autenticada para endpoints que aún no están en `openapi.yaml`
 * (inventario). Lanza `ApiError` igual que `unwrap()`.
 */
export async function rawJson<T>(method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, body?: unknown): Promise<T> {
  const { data } = await supabase.auth.getSession()
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (data.session) headers.Authorization = `Bearer ${data.session.access_token}`
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  const response = await fetch(`${env.apiBaseUrl}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  const json = text ? (JSON.parse(text) as unknown) : undefined
  if (!response.ok) {
    const err = (json ?? {}) as { error?: string; message?: string }
    throw new ApiError(response.status, err.error ?? `HTTP_${response.status}`, err.message ?? inventoryMessage(response.status))
  }
  return json as T
}

function inventoryMessage(status: number): string {
  if (status === 401) return 'Tu sesión expiró. Inicia sesión de nuevo.'
  if (status === 403) return 'No tienes permiso para consultar o modificar este inventario.'
  if (status === 409) return 'La operación entra en conflicto con otro registro. Recarga e intenta de nuevo.'
  if (status >= 500) return 'El servidor no respondió correctamente. Verifica antes de reintentar: la operación pudo haberse registrado.'
  return 'No se pudo completar la operación.'
}
