import { lazy, Suspense, type ReactNode } from 'react'
import { createBrowserRouter } from 'react-router-dom'
import { LoginPage } from '../auth/LoginPage'
import { RequireAdmin } from '../auth/RequireAdmin'
import { HomePage } from '../features/dashboard/HomePage'
import { FullScreenMessage } from '../components/FullScreenMessage'
import { EmptyState } from '../components/ui'
import { AppLayout } from './AppLayout'

// Cada módulo se descarga solo al visitarlo (Recharts, formularios, etc.).
const HistoryPage = lazy(() => import('../features/history/HistoryPage').then((m) => ({ default: m.HistoryPage })))
const UsersPage = lazy(() => import('../features/users/UsersPage').then((m) => ({ default: m.UsersPage })))
const CatalogPage = lazy(() => import('../features/catalog/CatalogPage').then((m) => ({ default: m.CatalogPage })))
const InstitutionsPage = lazy(() => import('../features/admin/InstitutionsPage').then((m) => ({ default: m.InstitutionsPage })))
const GlobalUsersPage = lazy(() => import('../features/admin/GlobalUsersPage').then((m) => ({ default: m.GlobalUsersPage })))
const InventoryPage = lazy(() => import('../features/inventory/InventoryPage').then((m) => ({ default: m.InventoryPage })))
const DeliveriesPage = lazy(() => import('../features/inventory/DeliveriesPage').then((m) => ({ default: m.DeliveriesPage })))
const CampaignDetailPage = lazy(() => import('../features/inventory/campaigns/CampaignDetailPage').then((m) => ({ default: m.CampaignDetailPage })))
const DeliveryDetailPage = lazy(() => import('../features/inventory/DeliveryDetailPage').then((m) => ({ default: m.DeliveryDetailPage })))
const LiquidationPrintPage = lazy(() => import('../features/inventory/liquidation/LiquidationPrintPage').then((m) => ({ default: m.LiquidationPrintPage })))
const DeliveryActPrintPage = lazy(() => import('../features/inventory/custody/DeliveryActPrintPage').then((m) => ({ default: m.DeliveryActPrintPage })))
const GeographyPage = lazy(() => import('../features/geography/GeographyPage').then((m) => ({ default: m.GeographyPage })))
const PatientPage = lazy(() => import('../features/patients/PatientPage').then((m) => ({ default: m.PatientPage })))
const StatisticsPage = lazy(() => import('../features/statistics/StatisticsPage').then((m) => ({ default: m.StatisticsPage })))

/** Página de cada sección del menú, por ruta. */
const sectionPages: Record<string, ReactNode> = {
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

const page = (node: ReactNode) => <Suspense fallback={<EmptyState>Cargando…</EmptyState>}>{node}</Suspense>

export const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  // Vista de impresión sin el marco de la aplicación.
  { path: '/actas/:actId/imprimir', element: <RequireAdmin>{page(<DeliveryActPrintPage />)}</RequireAdmin> },
  { path: '/liquidaciones/:liquidationId/imprimir', element: <RequireAdmin>{page(<LiquidationPrintPage />)}</RequireAdmin> },
  {
    path: '/',
    element: (
      <RequireAdmin>
        <AppLayout />
      </RequireAdmin>
    ),
    children: [
      { index: true, element: <HomePage /> },
      ...Object.entries(sectionPages).map(([path, node]) => ({ path: path.slice(1), element: page(node) })),
      { path: 'pacientes/:patientId', element: page(<PatientPage />) },
      { path: 'entregas/jornadas/:campaignId', element: page(<CampaignDetailPage />) },
      { path: 'entregas/:assignmentId', element: page(<DeliveryDetailPage />) },
      { path: '*', element: <FullScreenMessage title="Página no encontrada" /> },
    ],
  },
])
