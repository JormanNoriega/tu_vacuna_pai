import { ApiError } from '../api/client'
import { env } from './env'
import { supabase } from './supabase'

/** Nombre de archivo desde `Content-Disposition` (expuesto por el CORS de Spring). */
export function filenameFromDisposition(header: string | null, fallback: string): string {
  if (!header) return fallback
  const star = /filename\*=UTF-8''([^;]+)/i.exec(header)
  if (star?.[1]) return decodeURIComponent(star[1])
  const plain = /filename="?([^";]+)"?/i.exec(header)
  return plain?.[1] ?? fallback
}

/** Descarga un archivo binario autenticado de la API y lo guarda en el navegador. */
export async function downloadFromApi(path: string, params: Record<string, string | undefined>, fallbackName: string) {
  const query = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) if (v) query.set(k, v)
  const { data } = await supabase.auth.getSession()
  const response = await fetch(`${env.apiBaseUrl}${path}?${query}`, {
    headers: data.session ? { Authorization: `Bearer ${data.session.access_token}` } : {},
  })
  if (!response.ok) {
    const body = (await response.json().catch(() => ({}))) as { error?: string; message?: string }
    throw new ApiError(response.status, body.error ?? `HTTP_${response.status}`, body.message ?? 'No se pudo generar el archivo.')
  }
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filenameFromDisposition(response.headers.get('Content-Disposition'), fallbackName)
  document.body.appendChild(a)
  a.click()
  a.remove()
  URL.revokeObjectURL(url)
}
