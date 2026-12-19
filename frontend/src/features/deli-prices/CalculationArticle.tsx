import { PackagePlusIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { NewArticleState } from '@/features/assistant/new-articles'
import { useCalculationArticle } from '@/features/assistant/new-articles-api'

/**
 * Nowy wyrób bez kartoteki: założenie artykułu z kodem PLU na komputerze sklepu i jego stan. Gotowy artykuł łączy się
 * z kalkulacją sam, gdy przyjdzie w raporcie kartoteki.
 */
export function CalculationArticle({
  storeId,
  calculationId,
  canEdit,
  saving,
  onCreate,
}: {
  storeId: string
  /** Pusty, dopóki kalkulacja nie jest zapisana. */
  calculationId?: string
  canEdit: boolean
  saving: boolean
  onCreate: () => void
}) {
  const article = useCalculationArticle(storeId, calculationId)
  const order = article.data

  if (order) {
    return (
      <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-3 rounded-xl border p-4">
        <div className="min-w-0 flex-1 basis-60 text-sm">
          <p className="font-medium break-words">{order.name}</p>
          <p className="text-muted-foreground tabular-nums">
            EAN {order.ean}, kod PLU {order.byPiece ? 'na sztuki' : 'na wagę'}
          </p>
          <p className="mt-1 text-xs text-muted-foreground">
            Kalkulacja połączy się z artykułem sama, gdy przyjdzie następny raport kartoteki.
          </p>
        </div>
        <NewArticleState storeId={storeId} article={order} allowed={canEdit} />
      </div>
    )
  }
  // Bez wiedzy o zleceniu nie proponujemy zakładania: artykuł może już powstawać.
  if (!canEdit || (calculationId && !article.isSuccess)) return null
  return (
    <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-3 rounded-xl border p-4">
      <p className="min-w-0 flex-1 basis-60 text-sm text-muted-foreground">
        Komputer sklepu założy artykuł w Mercalys, nada mu kod PLU i wyśle cenę na kasy.
      </p>
      <Button variant="outline" loading={saving} onClick={onCreate}>
        <PackagePlusIcon data-icon="inline-start" />
        Załóż artykuł i kod PLU
      </Button>
    </div>
  )
}
