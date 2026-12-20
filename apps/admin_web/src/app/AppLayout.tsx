import { useState } from 'react'
import { Outlet } from 'react-router-dom'
import { Sidebar } from '../components/Sidebar'
import { useSignedIn } from '../auth/SignedInContext'
import { useAuth } from '../auth/AuthContext'
import { canSeeGeography, isSuperAdmin, roleLabel } from '../auth/roles'
import { navItems } from './navigation'

const COLLAPSED_KEY = 'admin.sidebar.collapsed'

export function AppLayout() {
  const { me } = useSignedIn()
  const { signOut } = useAuth()
  const [collapsed, setCollapsed] = useState(() => localStorage.getItem(COLLAPSED_KEY) === '1')

  const toggle = () => {
    setCollapsed((prev) => {
      localStorage.setItem(COLLAPSED_KEY, prev ? '0' : '1')
      return !prev
    })
  }

  return (
    // Solo <main> se desplaza: el armazón ocupa la ventana y nunca desborda.
    <div className="flex h-full overflow-hidden">
      <Sidebar
        items={navItems(isSuperAdmin(me), canSeeGeography(me))}
        collapsed={collapsed}
        onToggle={toggle}
        userName={me.fullName ?? me.email ?? ''}
        institutionName={me.institution?.name ?? ''}
        roleName={roleLabel(me)}
        onSignOut={() => void signOut()}
      />
      {/* El padding va en un hijo: si lo tuviera el contenedor con scroll, el
          encabezado sticky se pegaría 24px más abajo (dentro del padding). */}
      {/* relative: los elementos absolutos (p. ej. sr-only) se ubican dentro del área con scroll
          y no alargan el documento, que si no mostraba una segunda barra de desplazamiento. */}
      <main className="relative min-w-0 flex-1 overflow-y-auto">
        <div className="p-6">
          <Outlet />
        </div>
      </main>
    </div>
  )
}
