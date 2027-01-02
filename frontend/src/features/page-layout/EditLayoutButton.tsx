import { PencilIcon } from 'lucide-react'
import { Link } from 'react-router'

import { Button } from '@/components/ui/button'
import { useCurrentUser } from '@/features/auth/api'
import { editGroupPath } from '@/features/page-layout/paths'

/** „Edytuj” na stronie z kafelkami: wygląd tej kategorii. Widzi go tylko właściciel. */
export function EditLayoutButton({ groupKey }: { groupKey: string }) {
  const me = useCurrentUser()
  if (!me.owner) return null
  return (
    <Button variant="outline" nativeButton={false} render={<Link to={editGroupPath(groupKey)} />}>
      <PencilIcon />
      Edytuj
    </Button>
  )
}
