import { filterUsers, summarizeUsers } from './filters'
import type { User } from './api'

const users: User[] = [
  { id: '1', fullName: 'Zoe Ruiz', email: 'z@x.co', roles: ['VACCINATOR'], status: 'ACTIVE', professionCode: 'ENFERMERO', documentNumber: '111' },
  { id: '2', fullName: 'Ana Gil', email: 'a@x.co', roles: ['READ_ONLY'], status: 'INACTIVE', professionCode: 'AUXILIAR_ENFERMERIA', documentNumber: '222' },
]

describe('users filters', () => {
  it('filtra por rol, estado y texto y ordena por nombre', () => {
    expect(filterUsers(users, { text: '', role: '', status: '' }).map((u) => u.id)).toEqual(['2', '1'])
    expect(filterUsers(users, { text: '', role: 'VACCINATOR', status: '' })).toHaveLength(1)
    expect(filterUsers(users, { text: '', role: '', status: 'INACTIVE' })[0]?.id).toBe('2')
    expect(filterUsers(users, { text: '111', role: '', status: '' })[0]?.id).toBe('1')
  })

  it('resume el directorio', () => {
    expect(summarizeUsers(users)).toEqual({ total: 2, active: 1, nurses: 1, assistants: 1 })
  })
})
