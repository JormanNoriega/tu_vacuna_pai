import { PageHeader } from '../components/PageHeader'

export function PendingMigrationPage({ title }: { title: string }) {
  return (
    <>
      <PageHeader title={title} />
      <div className="rounded-lg border border-line bg-surface p-6 text-sm text-muted">
        Esta sección todavía se usa desde la versión Flutter del panel mientras se migra.
      </div>
    </>
  )
}
