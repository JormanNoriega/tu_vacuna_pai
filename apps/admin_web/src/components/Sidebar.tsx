import { NavLink } from 'react-router-dom'
import { LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-react'
import type { NavItem } from '../app/navigation'
import { BrandMark } from './BrandMark'

interface SidebarProps {
  items: NavItem[]
  collapsed: boolean
  onToggle: () => void
  userName: string
  institutionName: string
  roleName: string
  onSignOut: () => void
}

function initials(name: string) {
  const parts = name.trim().split(/\s+/).filter(Boolean)
  return ((parts[0]?.[0] ?? '') + (parts[1]?.[0] ?? '')).toUpperCase() || '?'
}

function groupItems(items: NavItem[]) {
  const groups: { name: string; items: NavItem[] }[] = []
  for (const item of items) {
    const last = groups.at(-1)
    if (last?.name === item.group) last.items.push(item)
    else groups.push({ name: item.group, items: [item] })
  }
  return groups
}

export function Sidebar(props: SidebarProps) {
  const { items, collapsed, onToggle, userName, institutionName, roleName, onSignOut } = props
  return (
    <aside
      className={`flex shrink-0 flex-col border-r border-line bg-surface transition-[width] duration-200 ${
        collapsed ? 'w-[4.5rem]' : 'w-64'
      }`}
      aria-label="Navegación principal"
    >
      <div className={`flex h-[72px] shrink-0 items-center gap-3 border-b border-line px-4 ${collapsed ? 'justify-center px-0' : ''}`}>
        {!collapsed && (
          <>
            <BrandMark />
            <div className="min-w-0 flex-1">
              <p className="truncate font-display text-[15px] leading-5 font-bold text-ink">Tu Vacuna PAI</p>
              <p className="truncate text-xs font-medium text-muted" title={institutionName}>{institutionName}</p>
            </div>
          </>
        )}
        <button
          type="button"
          onClick={onToggle}
          className="rounded-lg p-2 text-muted transition-colors hover:bg-subtle hover:text-ink"
          aria-label={collapsed ? 'Expandir menú' : 'Contraer menú'}
          aria-expanded={!collapsed}
        >
          {collapsed ? <PanelLeftOpen size={20} /> : <PanelLeftClose size={20} />}
        </button>
      </div>

      <nav className="flex-1 overflow-y-auto px-3 py-4">
        {groupItems(items).map((group, gi) => (
          <div key={group.name} className={gi > 0 ? (collapsed ? 'mt-3 border-t border-line pt-3' : 'mt-5') : ''}>
            {!collapsed && (
              <p className="px-3 pb-1.5 text-[11px] font-bold tracking-[0.6px] text-muted uppercase">{group.name}</p>
            )}
            <div className="space-y-0.5">
              {group.items.map(({ path, label, icon: Icon }) => (
                <NavLink
                  key={path}
                  to={path}
                  end={path === '/'}
                  title={collapsed ? label : undefined}
                  className={({ isActive }) =>
                    `relative flex items-center gap-3 rounded-lg px-3 py-2 text-sm transition-colors duration-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/35 ${
                      collapsed ? 'justify-center' : ''
                    } ${isActive ? 'bg-primary-soft font-semibold text-primary' : 'font-medium text-muted hover:bg-subtle hover:text-ink'}`
                  }
                >
                  {({ isActive }) => (
                    <>
                      {/* Barra vertical pegada al borde del menú en la sección activa. */}
                      {isActive && <span className="absolute inset-y-1.5 -left-3 w-1 rounded-r-full bg-primary" aria-hidden />}
                      <Icon size={18} aria-hidden className="shrink-0" />
                      {!collapsed && <span className="flex-1 truncate">{label}</span>}
                    </>
                  )}
                </NavLink>
              ))}
            </div>
          </div>
        ))}
      </nav>

      <div className="border-t border-line p-3">
        <div className={`flex items-center gap-3 rounded-lg p-2 ${collapsed ? 'justify-center' : ''}`}>
          <span
            className="flex size-9 shrink-0 items-center justify-center rounded-full bg-primary text-xs font-bold text-white"
            title={collapsed ? `${userName} · ${roleName}` : undefined}
            aria-hidden
          >
            {initials(userName)}
          </span>
          {!collapsed && (
            <div className="min-w-0 flex-1">
              <p className="truncate text-sm font-bold text-ink">{userName}</p>
              <p className="truncate text-xs font-medium text-muted">{roleName}</p>
            </div>
          )}
          {!collapsed && (
            <button
              type="button"
              onClick={onSignOut}
              className="rounded-lg p-2 text-muted transition-colors hover:bg-danger/10 hover:text-danger"
              aria-label="Cerrar sesión"
              title="Cerrar sesión"
            >
              <LogOut size={18} aria-hidden />
            </button>
          )}
        </div>
        {collapsed && (
          <button
            type="button"
            onClick={onSignOut}
            title="Cerrar sesión"
            aria-label="Cerrar sesión"
            className="mt-1 flex w-full justify-center rounded-lg p-2 text-muted transition-colors hover:bg-danger/10 hover:text-danger"
          >
            <LogOut size={18} aria-hidden />
          </button>
        )}
      </div>
    </aside>
  )
}
