import { canUseAdminWeb, isSuperAdmin, roleLabel } from './roles'
import type { Me } from '../api/client'

const me = (roles: string[], permissions: string[] = []): Me => ({ roles, permissions })

describe('roles', () => {
  it('permite el panel a SUPER_ADMIN, ADMIN_INSTITUTION o USER_MANAGE', () => {
    expect(canUseAdminWeb(me(['SUPER_ADMIN']))).toBe(true)
    expect(canUseAdminWeb(me(['ADMIN_INSTITUTION']))).toBe(true)
    expect(canUseAdminWeb(me(['READ_ONLY'], ['USER_MANAGE']))).toBe(true)
  })

  it('niega el panel a vacunadores y perfiles vacíos', () => {
    expect(canUseAdminWeb(me(['VACCINATOR']))).toBe(false)
    expect(canUseAdminWeb(undefined)).toBe(false)
  })

  it('etiqueta el rol', () => {
    expect(isSuperAdmin(me(['SUPER_ADMIN']))).toBe(true)
    expect(roleLabel(me(['ADMIN_INSTITUTION']))).toBe('Administrador')
  })
})
