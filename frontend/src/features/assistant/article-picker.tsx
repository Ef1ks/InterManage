import { Button } from '@/components/ui/button'
import { ProductSearchField } from '@/features/deli-order/ProductSearchField'

export type ArticleCandidate = { itm8: string; ean: string; name: string | null; brand: string | null }

const NO_PRODUCTS = new Set<string>()

/** Wybór artykułu, którego asystent nie był pewny: podobne z kartoteki i wyszukiwarka. */
export function ArticlePicker({
  storeId,
  title,
  candidates,
  onPick,
}: {
  storeId: string
  title: string
  candidates?: ArticleCandidate[]
  onPick: (article: ArticleCandidate) => void
}) {
  return (
    <div className="grid gap-2">
      <p className="text-sm font-medium">{title}</p>
      {!!candidates?.length && (
        <div className="flex flex-wrap gap-2">
          {candidates.map((candidate) => (
            <Button
              key={candidate.itm8}
              variant="outline"
              className="h-auto min-h-9 flex-col items-start gap-0 py-1.5 text-left whitespace-normal"
              onClick={() => onPick(candidate)}
            >
              <span>
                {candidate.name}
                {candidate.brand && <> - {candidate.brand}</>}
              </span>
              <span className="text-xs text-muted-foreground tabular-nums">EAN {candidate.ean}</span>
            </Button>
          ))}
        </div>
      )}
      <ProductSearchField
        source={{ storeId }}
        addedProductIds={NO_PRODUCTS}
        placeholder="Szukaj w kartotece: nazwa, marka, EAN"
        onAdd={({ itm8, ean, name, brand }) => onPick({ itm8, ean, name, brand })}
        // Artykuł sprzed raportu kartoteki nie jest w wyszukiwarce: serwer znajdzie go po EAN-ie.
        onCode={(code) => onPick({ itm8: code, ean: code, name: `EAN ${code}`, brand: null })}
      />
    </div>
  )
}
