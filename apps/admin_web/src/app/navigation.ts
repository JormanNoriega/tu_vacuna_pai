import {
  BarChart3,
  Building2,
  ClipboardList,
  Home,
  Map,
  Package,
  Syringe,
  Truck,
  Users,
  type LucideIcon,
} from 'lucide-react'

export interface NavItem {
  path: string
  label: string
  icon: LucideIcon
  /** false mientras la sección siga solo en la app Flutter. */
  migrated: boolean
}

/** Secciones equivalentes a `admin_web_sidebar.dart`. */
export function navItems(superAdmin: boolean, showGeography = false): NavItem[] {
  if (superAdmin) {
    return [
      { path: '/', label: 'Inicio', icon: Home, migrated: true },
      { path: '/instituciones', label: 'Instituciones', icon: Building2, migrated: true },
      { path: '/usuarios-globales', label: 'Usuarios globales', icon: Users, migrated: true },
      { path: '/catalogo', label: 'Catálogo global', icon: Syringe, migrated: true },
    ]
  }
  return [
    { path: '/', label: 'Inicio', icon: Home, migrated: true },
    { path: '/historial', label: 'Historial clínico', icon: ClipboardList, migrated: true },
    { path: '/personal', label: 'Personal y vacunadores', icon: Users, migrated: true },
    { path: '/estadisticas', label: 'Estadísticas', icon: BarChart3, migrated: true },
    { path: '/catalogo', label: 'Catálogo de vacunas', icon: Syringe, migrated: true },
    { path: '/inventario', label: 'Inventario', icon: Package, migrated: true },
    { path: '/entregas', label: 'Entregas y custodia', icon: Truck, migrated: true },
    ...(showGeography ? [{ path: '/geografia', label: 'Visor geográfico', icon: Map, migrated: true }] : []),
  ]
}
