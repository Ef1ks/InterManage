import { Link } from 'react-router'

import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Card } from '@/components/ui/card'
import { useAlertSummary } from '@/admin/alerts-api'
import { useStores, useUsers } from '@/features/settings/api'

/** Start panelu: liczby kont i sklepów oraz skróty. */
export function AdminHomePage() {
  const users = useUsers()
  const stores = useStores()
  const alerts = useAlertSummary()

  if (users.isPending || stores.isPending) return <LoadingPanel className="h-48 rounded-xl" />

  const all = users.data ?? []
  const tiles = [
    { label: 'Otwarte alerty', value: alerts.data?.open ?? 0, to: '/alerty' },
    { label: 'Konta', value: all.length, to: '/konta' },
    { label: 'Czekają na aktywację', value: all.filter((user) => user.pendingActivation).length, to: '/konta' },
    { label: 'Zablokowane', value: all.filter((user) => !user.enabled).length, to: '/konta' },
    { label: 'Sklepy', value: stores.data?.length ?? 0, to: '/sklepy' },
  ]

  return (
    <>
      <PageHeader title="Panel administratora" description="Konta, sklepy i stan aplikacji w jednym miejscu." />
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
        {tiles.map((tile) => (
          <Link
            key={tile.label}
            to={tile.to}
            className="rounded-xl outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <Card className="p-5 transition-colors hover:bg-muted/50">
              <div className="text-sm text-muted-foreground">{tile.label}</div>
              <div className="mt-1 text-3xl font-semibold tabular-nums">{tile.value}</div>
            </Card>
          </Link>
        ))}
      </div>
    </>
  )
}
