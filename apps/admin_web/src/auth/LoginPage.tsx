import { useState, type FormEvent } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { AlertTriangle, BarChart3, ClipboardList, Package } from 'lucide-react'
import { BrandMark } from '../components/BrandMark'
import { Button } from '../components/Button'
import { inputClass } from '../components/ui'
import { useAuth } from './AuthContext'

const highlights = [
  { icon: ClipboardList, text: 'Historial clínico y reportes del registro diario' },
  { icon: Package, text: 'Inventario, entregas y custodia de biológicos' },
  { icon: BarChart3, text: 'Indicadores y productividad por vacunador' },
]

export function LoginPage() {
  const { state, signIn } = useAuth()
  const location = useLocation()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  if (state.status === 'signedIn' || state.status === 'error') {
    const from = (location.state as { from?: string } | null)?.from ?? '/'
    return <Navigate to={from} replace />
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setError(null)
    setSubmitting(true)
    try {
      await signIn(email.trim(), password)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'No se pudo iniciar sesión.')
    } finally {
      setSubmitting(false)
    }
  }

  const field = `mt-1.5 w-full ${inputClass}`
  return (
    <main className="grid min-h-full lg:grid-cols-[1.1fr_1fr]">
      <section className="relative hidden overflow-hidden bg-gradient-to-br from-primary via-primary to-secondary p-12 text-white lg:flex lg:flex-col lg:justify-between">
        <div className="flex items-center gap-3">
          <img src="/icon-192.png" alt="" aria-hidden className="size-11 rounded-xl shadow-md ring-1 ring-white/30" />
          <span className="text-lg font-semibold">Tu Vacuna PAI</span>
        </div>
        <div className="max-w-md">
          <h2 className="text-3xl font-semibold leading-tight">Gestión del Programa Ampliado de Inmunizaciones</h2>
          <ul className="mt-8 space-y-4 text-sm text-white/85">
            {highlights.map(({ icon: Icon, text }) => (
              <li key={text} className="flex items-center gap-3">
                <span className="flex size-8 items-center justify-center rounded-lg bg-white/10" aria-hidden><Icon size={16} /></span>
                {text}
              </li>
            ))}
          </ul>
        </div>
        <p className="text-xs text-white/60">Panel de administración institucional</p>
        <div className="pointer-events-none absolute -right-24 -top-24 size-80 rounded-full bg-white/5" aria-hidden />
        <div className="pointer-events-none absolute -bottom-32 right-16 size-96 rounded-full bg-white/5" aria-hidden />
      </section>

      <section className="grid place-items-center p-6">
        <form onSubmit={onSubmit} className="w-full max-w-sm space-y-5">
          <div className="space-y-4">
            <span className="lg:hidden"><BrandMark size="lg" /></span>
            <div>
              <h1 className="text-2xl font-semibold text-ink">Iniciar sesión</h1>
              <p className="mt-1 text-sm text-muted">Ingresa con tu cuenta institucional.</p>
            </div>
          </div>
          <label className="block text-sm font-medium">
            Correo
            <input type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} className={field} placeholder="nombre@institucion.org" />
          </label>
          <label className="block text-sm font-medium">
            Contraseña
            <input type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} className={field} />
          </label>
          {error && (
            <p role="alert" className="flex items-center gap-2 rounded-lg bg-danger/5 px-3 py-2 text-sm text-danger">
              <AlertTriangle size={16} aria-hidden className="shrink-0" /> {error}
            </p>
          )}
          <Button type="submit" disabled={submitting} className="w-full py-2.5">
            {submitting ? 'Ingresando…' : 'Ingresar'}
          </Button>
        </form>
      </section>
    </main>
  )
}
