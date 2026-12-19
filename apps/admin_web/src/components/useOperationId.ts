import { useRef } from 'react'

/** UUID estable mientras el formulario esté abierto: los reintentos reutilizan el mismo id (idempotencia). */
export function useOperationId(): { current: string; renew: () => void } {
  const ref = useRef<string>(crypto.randomUUID())
  return {
    get current() {
      return ref.current
    },
    renew() {
      ref.current = crypto.randomUUID()
    },
  }
}
