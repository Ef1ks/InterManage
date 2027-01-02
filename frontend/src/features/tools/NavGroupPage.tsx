import { Navigate, useLocation } from 'react-router'

import { PageHeader } from '@/components/PageHeader'
import { useNavGroups } from '@/components/layout/navigation'
import { useCurrentUser } from '@/features/auth/api'
import { EditLayoutButton } from '@/features/page-layout/EditLayoutButton'
import { PendingModulesNotice } from '@/features/store-roles/PendingModulesNotice'
import { usePermissionCategories } from '@/features/tools/categories'
import { ToolSections } from '@/features/tools/ToolSections'

/** Strona głównej kategorii z menu: kafelki jej narzędzi. Przy jednym dostępnym narzędziu od razu do niego. */
export function NavGroupPage() {
  const me = useCurrentUser()
  const { pathname } = useLocation()
  const categories = usePermissionCategories()
  const visible = useNavGroups(me)
  const all = useNavGroups(me, { withHidden: true })
  const here = (group: { path: string }) => group.path === pathname
  const group = visible.find(here) ?? all.find(here)

  // Nazwy narzędzi przychodzą z backendu: bez nich nie wiadomo jeszcze, które grupy są dostępne.
  if (categories.isPending) return null
  if (!group) return <Navigate to="/" replace />
  if (group.items.length === 1) return <Navigate to={group.items[0].path} replace />

  return (
    <>
      <PageHeader
        fixedName
        title={group.label}
        description={group.description}
        actions={<EditLayoutButton groupKey={group.key} />}
      />
      {group.key === 'settings' && me.owner && <PendingModulesNotice />}
      <ToolSections items={group.items} />
    </>
  )
}
