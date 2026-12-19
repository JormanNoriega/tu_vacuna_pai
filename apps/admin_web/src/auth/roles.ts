import type { Me } from '../api/client'

export const Roles = {
  SUPER_ADMIN: 'SUPER_ADMIN',
  ADMIN_INSTITUTION: 'ADMIN_INSTITUTION',
  VACCINATOR: 'VACCINATOR',
  READ_ONLY: 'READ_ONLY',
} as const

export const hasRole = (me: Me | undefined, role: string) => me?.roles?.includes(role) ?? false

export const hasPermission = (me: Me | undefined, permission: string) =>
  me?.permissions?.includes(permission) ?? false

export const isSuperAdmin = (me: Me | undefined) => hasRole(me, Roles.SUPER_ADMIN)

/** Mismo criterio que la app Flutter (`dashboard_page.dart` / `supabase_auth_repository.dart`). */
export const canUseAdminWeb = (me: Me | undefined) =>
  isSuperAdmin(me) || hasRole(me, Roles.ADMIN_INSTITUTION) || hasPermission(me, 'USER_MANAGE')

export function roleLabel(me: Me | undefined): string {
  if (isSuperAdmin(me)) return 'Super administrador'
  if (hasRole(me, Roles.ADMIN_INSTITUTION)) return 'Administrador'
  return 'Usuario'
}

/** Igual que `_canSeeGeography` en `dashboard_page.dart`; el backend además exige `app.geography.enabled`. */
export const canSeeGeography = (me: Me | undefined) =>
  !isSuperAdmin(me) && !hasRole(me, Roles.VACCINATOR) && hasRole(me, Roles.ADMIN_INSTITUTION) && hasPermission(me, 'ATTENTION_READ')
