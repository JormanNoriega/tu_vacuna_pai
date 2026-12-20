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
  /** Categoría bajo la que se agrupa en la barra lateral. */
  group: string
}

const CLINICAL = 'Operación clínica'
const LOGISTICS = 'Logística y biológicos'
const ANALYSIS = 'Planificación y análisis'
const ADMIN = 'Administración'

/** Secciones equivalentes a `admin_web_sidebar.dart`, agrupadas por categoría. */
export function navItems(superAdmin: boolean, showGeography = false): NavItem[] {
  if (superAdmin) {
    return [
      { path: '/', label: 'Inicio', icon: Home, group: 'General' },
      { path: '/instituciones', label: 'Instituciones', icon: Building2, group: ADMIN },
      { path: '/usuarios-globales', label: 'Usuarios globales', icon: Users, group: ADMIN },
      { path: '/catalogo', label: 'Catálogo global', icon: Syringe, group: ADMIN },
    ]
  }
  return [
    { path: '/', label: 'Inicio', icon: Home, group: CLINICAL },
    { path: '/historial', label: 'Historial clínico', icon: ClipboardList, group: CLINICAL },
    { path: '/catalogo', label: 'Catálogo de vacunas', icon: Syringe, group: LOGISTICS },
    { path: '/inventario', label: 'Inventario', icon: Package, group: LOGISTICS },
    { path: '/entregas', label: 'Entregas y custodia', icon: Truck, group: LOGISTICS },
    { path: '/estadisticas', label: 'Estadísticas', icon: BarChart3, group: ANALYSIS },
    ...(showGeography ? [{ path: '/geografia', label: 'Visor geográfico', icon: Map, group: ANALYSIS }] : []),
    { path: '/personal', label: 'Personal y vacunadores', icon: Users, group: ADMIN },
  ]
}
