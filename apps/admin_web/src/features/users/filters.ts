import type { User } from './api'

export function filterUsers(users: User[], f: { text: string; role: string; status: string }): User[] {
  const q = f.text.trim().toLowerCase()
  return users
    .filter((u) => !f.role || (u.roles ?? []).includes(f.role))
    .filter((u) => !f.status || u.status === f.status)
    .filter((u) => !q || [u.fullName, u.email, u.documentNumber].some((v) => (v ?? '').toLowerCase().includes(q)))
    .sort((a, b) => (a.fullName ?? '').localeCompare(b.fullName ?? '', 'es'))
}

export function summarizeUsers(users: User[]) {
  return {
    total: users.length,
    active: users.filter((u) => u.status === 'ACTIVE').length,
    nurses: users.filter((u) => u.professionCode === 'ENFERMERO').length,
    assistants: users.filter((u) => u.professionCode === 'AUXILIAR_ENFERMERIA').length,
  }
}
