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
    <div className="flex h-full">
      <Sidebar
        items={navItems(isSuperAdmin(me), canSeeGeography(me))}
        collapsed={collapsed}
        onToggle={toggle}
        userName={me.fullName ?? me.email ?? ''}
        institutionName={me.institution?.name ?? ''}
        roleName={roleLabel(me)}
        onSignOut={() => void signOut()}
      />
      <main className="min-w-0 flex-1 overflow-y-auto p-6 lg:p-8">
        <Outlet />
      </main>
    </div>
  )
}
