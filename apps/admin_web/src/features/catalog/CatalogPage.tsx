import { useSignedIn } from '../../auth/SignedInContext'
import { hasPermission, isSuperAdmin } from '../../auth/roles'
import { PageHeader } from '../../components/PageHeader'
import { GlobalCatalog } from './GlobalCatalog'
import { InstitutionCatalog } from './InstitutionCatalog'

export function CatalogPage() {
  const { me } = useSignedIn()
  const superAdmin = isSuperAdmin(me)
  return (
    <>
      <PageHeader
        title={superAdmin ? 'Catálogo global de vacunas' : 'Catálogo de vacunas'}
        description={superAdmin ? 'Vacunas y esquemas de dosis disponibles para todas las instituciones.' : 'Vacunas habilitadas y opciones operativas de la institución.'}
      />
      {superAdmin ? (
        <GlobalCatalog canWrite={hasPermission(me, 'CATALOG_GLOBAL_WRITE')} />
      ) : me.institution?.id ? (
        <InstitutionCatalog institutionId={me.institution.id} canWrite={hasPermission(me, 'CATALOG_CONFIG_WRITE')} />
      ) : null}
    </>
  )
}
