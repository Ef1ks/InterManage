import { PageHeader } from '@/components/PageHeader'
import { Badge } from '@/components/ui/badge'
import { Card, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { useCan } from '@/features/auth/api'
import { type ToolCategory, useTools } from '@/features/tools/categories'

/** Tymczasowa strona kategorii, dopóki moduł nie powstanie. */
export function ToolPlaceholderPage({ category }: { category: ToolCategory }) {
  const { data: categories = [] } = useTools()
  const info = categories.find((c) => c.code === category)
  const canEdit = useCan(category, 'EDIT')

  return (
    <>
      <PageHeader
        title={info?.label ?? ''}
        description={info?.description}
        actions={<Badge variant="secondary">{canEdit ? 'Podgląd i edycja' : 'Tylko podgląd'}</Badge>}
      />
      <Card>
        <CardHeader>
          <CardTitle>Moduł w przygotowaniu</CardTitle>
          <CardDescription>Ta sekcja pojawi się w kolejnych etapach.</CardDescription>
        </CardHeader>
      </Card>
    </>
  )
}
