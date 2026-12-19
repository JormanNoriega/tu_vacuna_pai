import { NavLink } from 'react-router-dom'
import { LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-react'
import type { NavItem } from '../app/navigation'

interface SidebarProps {
  items: NavItem[]
  collapsed: boolean
  onToggle: () => void
  userName: string
  institutionName: string
  roleName: string
  onSignOut: () => void
}

export function Sidebar(props: SidebarProps) {
  const { items, collapsed, onToggle, userName, institutionName, roleName, onSignOut } = props
  return (
    <aside
      className={`flex shrink-0 flex-col border-r border-line bg-surface transition-[width] duration-200 ${
        collapsed ? 'w-16' : 'w-64'
      }`}
      aria-label="Navegación principal"
    >
      <div className="flex h-16 items-center gap-2 border-b border-line px-3">
        {!collapsed && (
          <div className="min-w-0 flex-1">
            <p className="truncate text-sm font-semibold text-primary">Tu Vacuna PAI</p>
            <p className="truncate text-xs text-muted">{institutionName}</p>
          </div>
        )}
        <button
          type="button"
          onClick={onToggle}
          className="rounded-md p-2 text-muted hover:bg-canvas"
          aria-label={collapsed ? 'Expandir menú' : 'Contraer menú'}
          aria-expanded={!collapsed}
        >
          {collapsed ? <PanelLeftOpen size={20} /> : <PanelLeftClose size={20} />}
        </button>
      </div>

      <nav className="flex-1 space-y-1 overflow-y-auto p-2">
        {items.map(({ path, label, icon: Icon, migrated }) => (
          <NavLink
            key={path}
            to={path}
            end={path === '/'}
            title={collapsed ? label : undefined}
            className={({ isActive }) =>
              `flex items-center gap-3 rounded-md px-3 py-2 text-sm font-medium ${
                isActive ? 'bg-primary text-white' : 'text-ink hover:bg-canvas'
              }`
            }
          >
            <Icon size={20} aria-hidden className="shrink-0" />
            {!collapsed && (
              <>
                <span className="flex-1 truncate">{label}</span>
                {!migrated && (
                  <span className="rounded bg-canvas px-1.5 py-0.5 text-[10px] font-semibold text-muted">
                    Flutter
                  </span>
                )}
              </>
            )}
          </NavLink>
        ))}
      </nav>

      <div className="border-t border-line p-2">
        {!collapsed && (
          <div className="px-3 py-2">
            <p className="truncate text-sm font-medium">{userName}</p>
            <p className="text-xs text-muted">{roleName}</p>
          </div>
        )}
        <button
          type="button"
          onClick={onSignOut}
          title={collapsed ? 'Cerrar sesión' : undefined}
          className="flex w-full items-center gap-3 rounded-md px-3 py-2 text-sm text-danger hover:bg-canvas"
        >
          <LogOut size={20} aria-hidden />
          {!collapsed && 'Cerrar sesión'}
        </button>
      </div>
    </aside>
  )
}
