import { useState } from 'react'
import { Combobox } from '@base-ui/react/combobox'
import { useQuery } from '@tanstack/react-query'
import { LoaderCircleIcon, SearchIcon } from 'lucide-react'
import { toast } from 'sonner'

import { findProducts } from '@/features/inventory/api'
import type { ProductListItem } from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'

const MIN_SEARCH_LENGTH = 3
const PLACEHOLDER = 'Szukaj w kartotece: nazwa, marka, EAN lub ITM8'

type Props = {
  storeId: string
  /** Artykuł jest już w bazie kart produkcji: na liście jest oznaczony i nie da się go wybrać. */
  isAdded: (product: ProductListItem) => boolean
  onPick: (product: ProductListItem) => void
}

/** Wybór artykułu z kartoteki sklepu tą samą wyszukiwarką co w Magazynie, także zeskanowanym kodem. */
export function CatalogSearchField({ storeId, isAdded, onPick }: Props) {
  const [query, setQuery] = useState('')
  const text = query.trim()
  const debounced = useDebouncedValue(text, 250)
  const tooShort = text.replace(/\s+/g, '').length < MIN_SEARCH_LENGTH
  const { data, isFetching, isError, isPlaceholderData } = useQuery({
    queryKey: ['stores', storeId, 'products', 'production-search', debounced],
    queryFn: () => findProducts(storeId, debounced),
    enabled: debounced.replace(/\s+/g, '').length >= MIN_SEARCH_LENGTH,
    staleTime: 60_000,
    placeholderData: (previous) => previous,
  })
  const items = tooShort ? [] : (data?.items ?? [])
  const upToDate = debounced === text && !isPlaceholderData && !isFetching

  const pick = (product: ProductListItem) => {
    if (isAdded(product)) {
      toast.info(`${product.name ?? product.ean} już jest w bazie`)
      return
    }
    onPick(product)
    setQuery('')
  }

  /** Czytnik kończy kod Enterem, zanim przyjdą podpowiedzi, więc kod szukamy wtedy od razu. */
  const findScanned = async (code: string) => {
    try {
      const found = await findProducts(storeId, code)
      if (found.items.length === 1) pick(found.items[0])
    } catch {
      toast.error('Nie udało się wyszukać kodu. Spróbuj ponownie.')
    }
  }

  return (
    <Combobox.Root
      items={items}
      filter={null}
      value={null}
      inputValue={query}
      onInputValueChange={setQuery}
      onValueChange={(product: ProductListItem | null) => product && pick(product)}
      itemToStringLabel={(product: ProductListItem) => product.name ?? product.ean}
      isItemEqualToValue={(a: ProductListItem, b: ProductListItem) => a.itm8 === b.itm8}
      autoHighlight
    >
      <div className="relative">
        <SearchIcon
          aria-hidden
          className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
        />
        <Combobox.Input
          autoFocus
          aria-label={PLACEHOLDER}
          placeholder={PLACEHOLDER}
          onKeyDown={(event) => {
            if (event.key !== 'Enter' || (upToDate && items.length > 0)) return
            // Bez aktualnych wyników Enter nie wybiera starej podpowiedzi ani nie wysyła formularza.
            event.preventDefault()
            event.preventBaseUIHandler()
            if (/^\d{6,}$/.test(text)) void findScanned(text)
          }}
          className="h-12 w-full rounded-xl border border-input bg-background pr-9 pl-9 text-sm transition-[border-color,box-shadow] duration-150 outline-none placeholder:text-muted-foreground focus:border-ring focus:ring-3 focus:ring-ring/30 dark:bg-input/30"
        />
        {isFetching && !tooShort && (
          <LoaderCircleIcon
            aria-hidden
            className="absolute top-1/2 right-3 size-4 -translate-y-1/2 animate-spin text-muted-foreground"
          />
        )}
      </div>

      <Combobox.Portal>
        <Combobox.Positioner sideOffset={6} align="start" className="isolate z-50">
          <Combobox.Popup className="max-h-(--available-height) w-(--anchor-width) origin-(--transform-origin) overflow-hidden rounded-xl glass-float text-popover-foreground transition-[opacity,scale] duration-150 ease-out data-ending-style:scale-[0.98] data-ending-style:opacity-0 data-starting-style:scale-[0.98] data-starting-style:opacity-0 motion-reduce:transition-none">
            <Combobox.Empty className="px-3 py-3 text-sm text-muted-foreground empty:hidden">
              {tooShort
                ? `Wpisz co najmniej ${MIN_SEARCH_LENGTH} znaki`
                : isError
                  ? 'Nie udało się wyszukać. Spróbuj ponownie.'
                  : upToDate
                    ? 'Nie ma takiego artykułu w kartotece. Wpisz dane niżej.'
                    : 'Szukam…'}
            </Combobox.Empty>
            <Combobox.List className="max-h-80 scroll-py-1 overflow-y-auto overscroll-contain p-1 data-empty:p-0">
              {(product: ProductListItem) => {
                const added = isAdded(product)
                return (
                  <Combobox.Item
                    key={product.itm8}
                    value={product}
                    disabled={added}
                    className="grid cursor-pointer grid-cols-[1fr_auto] items-center gap-x-3 rounded-lg px-2.5 py-2 text-sm outline-none select-none data-disabled:opacity-50 data-highlighted:bg-muted"
                  >
                    <span className="min-w-0">
                      <span className="block truncate font-medium">
                        {product.name ?? 'Bez nazwy'}
                        {product.brand && (
                          <span className="ml-2 font-normal text-muted-foreground">{product.brand}</span>
                        )}
                      </span>
                      <span className="block truncate text-xs text-muted-foreground tabular-nums">
                        EAN {product.ean} · ITM8 {product.itm8.replace(/^0+(?=.)/, '')}
                        {product.active === false && ' · nieaktywny'}
                      </span>
                    </span>
                    {added && <span className="text-xs text-muted-foreground">Już w bazie</span>}
                  </Combobox.Item>
                )
              }}
            </Combobox.List>
          </Combobox.Popup>
        </Combobox.Positioner>
      </Combobox.Portal>
    </Combobox.Root>
  )
}
