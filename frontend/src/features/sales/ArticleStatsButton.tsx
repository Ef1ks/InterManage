import { useState, type MouseEvent } from 'react'

import { canInStore, useCanAny, useCurrentUser } from '@/features/auth/api'
import { type SalesChartTarget, useSalesReportsOverview } from '@/features/sales/api'
import { ChartButton } from '@/features/sales/report-parts'
import { SalesChartDialog } from '@/features/sales/SalesChartDialog'
import { useCurrentStore } from '@/features/stores/current-store'
import { addDays, todayIso } from '@/lib/dates'
import type { PermissionCategory } from '@/lib/types'

const NO_FILTER: string[] = []
const ITM8_LENGTH = 13

/** Lokalny ITM8 nadaje każdy sklep sam, więc ten sam numer w innym sklepie to inny towar. */
const LOCAL_ITM8 = /^0*99/

/** Kartę artykułu widzi każdy z raportem, kartoteką, inwentaryzacją albo narzędziem danych (jak `Access.ARTICLE_STATS`). */
const ARTICLE_STATS: PermissionCategory[] = ['SALES', 'INVENTORY', 'INVENTORY_COUNT', 'STOCKTAKE', 'DATA_TOOLS']

export const useCanSeeArticleStats = () => useCanAny(ARTICLE_STATS)

/** To samo w innym sklepie konta (np. kolumna sklepu w raporcie kilku sklepów). */
function useCanSeeArticleStatsIn(storeId: string | undefined) {
  const me = useCurrentUser()
  return storeId !== undefined && ARTICLE_STATS.some((category) => canInStore(me, storeId, category))
}

export type ArticleStatsTarget = {
  itm8: string
  name?: string | null
  ean?: string | null
  brand?: string | null
}

/**
 * Ikonka przy artykule w dowolnym wierszu aplikacji: otwiera jego statystyki (dane z kartoteki, wykres sprzedaży,
 * dostawy, protokoły) w bieżącym sklepie. Okno żyje przy przycisku, a nie raz na aplikację: tylko tak zagnieżdża się
 * w oknie, z którego je otwarto, zamiast je zamykać. Bez uprawnień przycisku nie ma.
 *
 * {@code foreign}: artykuł pochodzi z innego sklepu (ruch międzymagazynowy, formularz dostawcy), więc lokalny ITM8
 * pokazałby u nas inny towar i przycisku wtedy nie ma. {@code skipTab}: wiersz z polem ilości, gdzie Tab ma przechodzić
 * od pola do pola. {@code storeId}: statystyki w podanym sklepie konta zamiast bieżącego (artykuł z kolumny tego sklepu,
 * np. w porównaniu cen zakupu), z uprawnieniami w tamtym sklepie.
 */
export function ArticleStatsButton({
  article,
  foreign = false,
  skipTab = false,
  storeId,
  label = 'Statystyki artykułu',
  className,
}: {
  article: ArticleStatsTarget
  foreign?: boolean
  skipTab?: boolean
  storeId?: string
  label?: string
  className?: string
}) {
  const current = useCurrentStore()
  const canSeeHere = useCanSeeArticleStats()
  const canSeeThere = useCanSeeArticleStatsIn(storeId)
  const store = storeId ? { id: storeId } : current
  const canSee = storeId && storeId !== current?.id ? canSeeThere : canSeeHere
  // Okno montuje się przy pierwszym kliknięciu, a później zostaje na czas animacji zamykania.
  const [mounted, setMounted] = useState(false)
  const [target, setTarget] = useState<SalesChartTarget | null>(null)

  if (!canSee || !store || (foreign && LOCAL_ITM8.test(article.itm8))) return null

  const open = () => {
    setMounted(true)
    setTarget({
      kind: 'article',
      // Plik z bazy i tymczasowy bon podają krótki kod, a kartoteka, sprzedaż i dokumenty zawsze 13 cyfr.
      itm8: article.itm8.padStart(ITM8_LENGTH, '0'),
      name: article.name ?? null,
      ean: article.ean ?? null,
      brand: article.brand ?? null,
    })
  }

  return (
    <>
      <ChartButton label={label} onClick={open} tabIndex={skipTab ? -1 : undefined} className={className} />
      {mounted && <ArticleStatsDialog storeId={store.id} target={target} onClose={() => setTarget(null)} />}
    </>
  )
}

function ArticleStatsDialog({
  storeId,
  target,
  onClose,
}: {
  storeId: string
  target: SalesChartTarget | null
  onClose: () => void
}) {
  const overview = useSalesReportsOverview(storeId, target != null)
  return (
    // Portal przekazuje zdarzenia w górę drzewa Reacta, a kliknięcie w oknie nie może rozwijać ani zaznaczać wiersza.
    <span className="contents" onClick={stopPropagation}>
      <SalesChartDialog
        storeId={storeId}
        kind="sales"
        // Dopiero z datą ostatniej sprzedaży, żeby wykres nie pobierał się dwa razy.
        target={overview.isPending ? null : target}
        filter={NO_FILTER}
        basis="gross"
        lastSaleDate={overview.data?.lastSaleDate ?? addDays(todayIso(), -1)}
        onClose={onClose}
      />
    </span>
  )
}

const stopPropagation = (event: MouseEvent) => event.stopPropagation()
