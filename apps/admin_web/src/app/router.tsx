import { lazy, Suspense, type ReactNode } from 'react'
import { createBrowserRouter } from 'react-router-dom'
import { LoginPage } from '../auth/LoginPage'
import { RequireAdmin } from '../auth/RequireAdmin'
import { HomePage } from '../features/dashboard/HomePage'
import { PendingMigrationPage } from '../features/PendingMigrationPage'
import { FullScreenMessage } from '../components/FullScreenMessage'
import { EmptyState } from '../components/ui'
import { AppLayout } from './AppLayout'
import { navItems } from './navigation'

// Cada módulo se descarga solo al visitarlo (Recharts, formularios, etc.).
const HistoryPage = lazy(() => import('../features/history/HistoryPage').then((m) => ({ default: m.HistoryPage })))
const UsersPage = lazy(() => import('../features/users/UsersPage').then((m) => ({ default: m.UsersPage })))
const CatalogPage = lazy(() => import('../features/catalog/CatalogPage').then((m) => ({ default: m.CatalogPage })))
const InstitutionsPage = lazy(() => import('../features/admin/InstitutionsPage').then((m) => ({ default: m.InstitutionsPage })))
const GlobalUsersPage = lazy(() => import('../features/admin/GlobalUsersPage').then((m) => ({ default: m.GlobalUsersPage })))
const InventoryPage = lazy(() => import('../features/inventory/InventoryPage').then((m) => ({ default: m.InventoryPage })))
const DeliveriesPage = lazy(() => import('../features/inventory/DeliveriesPage').then((m) => ({ default: m.DeliveriesPage })))
const DeliveryDetailPage = lazy(() => import('../features/inventory/DeliveryDetailPage').then((m) => ({ default: m.DeliveryDetailPage })))
const GeographyPage = lazy(() => import('../features/geography/GeographyPage').then((m) => ({ default: m.GeographyPage })))
const PatientPage = lazy(() => import('../features/patients/PatientPage').then((m) => ({ default: m.PatientPage })))
const StatisticsPage = lazy(() => import('../features/statistics/StatisticsPage').then((m) => ({ default: m.StatisticsPage })))

/** Páginas ya migradas a React, por ruta. */
const migratedPages: Record<string, ReactNode> = {
  '/historial': <HistoryPage />,
  '/personal': <UsersPage />,
  '/estadisticas': <StatisticsPage />,
  '/catalogo': <CatalogPage />,
  '/instituciones': <InstitutionsPage />,
  '/usuarios-globales': <GlobalUsersPage />,
  '/inventario': <InventoryPage />,
  '/entregas': <DeliveriesPage />,
  '/geografia': <GeographyPage />,
}

const sections = [...new Map([...navItems(true), ...navItems(false, true)].map((i) => [i.path, i])).values()]
  .filter((item) => item.path !== '/')

const page = (node: ReactNode) => <Suspense fallback={<EmptyState>Cargando…</EmptyState>}>{node}</Suspense>

export const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  {
    path: '/',
    element: (
      <RequireAdmin>
        <AppLayout />
      </RequireAdmin>
    ),
    children: [
      { index: true, element: <HomePage /> },
      ...sections.map((item) => ({
        path: item.path.slice(1),
        element: page(migratedPages[item.path] ?? <PendingMigrationPage title={item.label} />),
      })),
      { path: 'pacientes/:patientId', element: page(<PatientPage />) },
      { path: 'entregas/:assignmentId', element: page(<DeliveryDetailPage />) },
      { path: '*', element: <FullScreenMessage title="Página no encontrada" /> },
    ],
  },
])
