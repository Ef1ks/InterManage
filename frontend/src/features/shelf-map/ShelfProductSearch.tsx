import { useEffect, useMemo, useRef, useState } from 'react'
import { keepPreviousData, useInfiniteQuery } from '@tanstack/react-query'
import { ArrowRightLeftIcon, CopyPlusIcon, PlusIcon, SearchIcon, SlidersHorizontalIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { activeFilterCount, EMPTY_FILTERS, filterParams, type ProductFilters } from '@/features/inventory/filters'
import { ProductFiltersPanel } from '@/features/inventory/ProductFiltersPanel'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { api } from '@/lib/api'
import type { ProductListItem, ProductListPage } from '@/lib/types'
import { useLoadMore } from '@/lib/use-load-more'
import { cn } from '@/lib/utils'

import { type Placement, usePlacements, useShelfProductActions } from './api'
import { showError } from './format'

const price = new Intl.NumberFormat('pl-PL', { style: 'currency', currency: 'PLN' })
const number = new Intl.NumberFormat('pl-PL', { maximumFractionDigits: 2 })

/**
 * Dodawanie produktów na półkę z kartoteki tą samą wyszukiwarką co w Magazynie (nazwa, marka, EAN z multikodami, ITM8,
 * `*` i `?`) i jej filtrami (stan, rotacja, nomenklatura, cadencier, sortowanie). Artykuły, które już stoją na jakiejś
 * półce w sklepie, są na dole listy z miejscem: można dodać kopię na tę półkę albo przenieść je tutaj.
 */
export function ShelfProductSearch({
  storeId,
  shelfId,
  shelfName,
  open,
  onOpenChange,
}: {
  storeId: string
  shelfId: string
  shelfName: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const [query, setQuery] = useState('')
  const [debounced, setDebounced] = useState('')
  const [filters, setFilters] = useState<ProductFilters>(EMPTY_FILTERS)
  const [showFilters, setShowFilters] = useState(false)
  const [chosen, setChosen] = useState<Set<string>>(new Set())
  const actions = useShelfProductActions(storeId)
  const scroll = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const timer = setTimeout(() => setDebounced(query.trim()), 250)
    return () => clearTimeout(timer)
  }, [query])

  const filtered = activeFilterCount(filters) > 0
  const searching = debounced.length >= 2 || filtered
  const params = filterParams(filters).toString()
  // Ta sama kartoteka co w Magazynie (stronami po 100), tylko po wpisaniu albo z filtrem.
  const list = useInfiniteQuery({
    queryKey: ['stores', storeId, 'products', 'shelf-search', debounced, params],
    queryFn: ({ pageParam }) => {
      const search = new URLSearchParams(params)
      search.set('page', String(pageParam))
      if (debounced) search.set('query', debounced)
      return api<ProductListPage>(`/stores/${storeId}/products?${search}`)
    },
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (last.hasMore ? pages.length : undefined),
    placeholderData: keepPreviousData,
    enabled: open && searching,
  })
  const products = useMemo(
    () => (searching ? (list.data?.pages.flatMap((page) => page.items) ?? []) : []),
    [list.data, searching],
  )
  const placements = usePlacements(
    storeId,
    products.map((product) => product.itm8),
  )
  const byItm8 = useMemo(() => {
    const map = new Map<string, Placement[]>()
    for (const placement of placements.data?.items ?? []) {
      map.set(placement.itm8, [...(map.get(placement.itm8) ?? []), placement])
    }
    return map
  }, [placements.data])

  // Wolne na górze, stojące już na półkach na dole (te z tej półki na samym końcu); jeszcze niesprawdzone czekają.
  const checked = useMemo(() => new Set(placements.data?.checked ?? []), [placements.data])
  const free = products.filter((product) => checked.has(product.itm8) && !byItm8.has(product.itm8))
  const placed = products
    .filter((product) => byItm8.has(product.itm8))
    .sort((a, b) => Number(here(byItm8, a, shelfId)) - Number(here(byItm8, b, shelfId)))

  const loadMore = useLoadMore<HTMLDivElement>(
    () => void list.fetchNextPage(),
    searching && !!list.hasNextPage && !list.isFetchingNextPage,
    products.length,
    scroll,
  )

  const added = (ids: string[], skipped: number, label: string) => {
    if (ids.length === 0) {
      toast.info('Te produkty już stoją na tej półce')
      return
    }
    toast.success(`${label}: ${ids.length}${skipped ? ` (pominięto ${skipped}, już tu stoją)` : ''}`, {
      action: { label: 'Cofnij', onClick: () => actions.remove.mutate(ids) },
    })
  }

  const add = (itm8s: string[], label = 'Dodano na półkę') =>
    actions.addMany.mutate(
      { shelfId, itm8s },
      {
        onSuccess: (result) => {
          setChosen(new Set())
          added(result.ids, result.skipped, label)
        },
        onError: showError,
      },
    )

  const moveHere = (placement: Placement) =>
    actions.move.mutate(
      { ids: [placement.productId], shelfId },
      {
        onSuccess: (result) =>
          toast.success(`Przeniesiono z: ${placement.location.label}`, {
            action: {
              label: 'Cofnij',
              onClick: () => actions.move.mutate({ ids: result.ids, shelfId: placement.location.shelfId }),
            },
          }),
        onError: showError,
      },
    )

  const toggle = (itm8: string) =>
    setChosen((current) => {
      const next = new Set(current)
      if (next.has(itm8)) next.delete(itm8)
      else next.add(itm8)
      return next
    })

  const selectable = [...free, ...placed.filter((product) => !here(byItm8, product, shelfId))]

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        if (!next) setChosen(new Set())
        onOpenChange(next)
      }}
    >
      <DialogContent className="flex max-h-[90svh] flex-col gap-3 sm:max-w-3xl">
        <DialogHeader>
          <DialogTitle>Dodaj produkty na półkę</DialogTitle>
          <DialogDescription>{shelfName}</DialogDescription>
        </DialogHeader>

        <div className="flex gap-2">
          <div className="relative flex-1">
            <SearchIcon className="pointer-events-none absolute top-1/2 left-2.5 size-4 -translate-y-1/2 text-muted-foreground" />
            <Input
              autoFocus
              value={query}
              onChange={(event) => {
                setQuery(event.target.value)
                setChosen(new Set())
              }}
              onKeyDown={(event) => {
                // Zeskanowany albo wpisany kod z jednym wolnym wynikiem: Enter od razu dodaje.
                if (event.key === 'Enter' && free.length > 0 && debounced === query.trim()) {
                  event.preventDefault()
                  add([free[0].itm8])
                  setQuery('')
                }
              }}
              placeholder="Nazwa, marka, EAN albo ITM8 (* i ? jak w Excelu)"
              className="pl-8"
              aria-label="Szukaj produktu"
            />
          </div>
          <Button variant={showFilters ? 'secondary' : 'outline'} onClick={() => setShowFilters((value) => !value)}>
            <SlidersHorizontalIcon data-icon="inline-start" />
            Filtry
            {filtered && <Badge className="ms-1 tabular-nums">{activeFilterCount(filters)}</Badge>}
          </Button>
        </div>

        {showFilters && (
          <div className="overflow-hidden rounded-lg border">
            <ProductFiltersPanel
              storeId={storeId}
              filters={filters}
              onChange={(next) => {
                setFilters(next)
                setChosen(new Set())
              }}
            />
          </div>
        )}

        <div ref={scroll} className="min-h-40 flex-1 overflow-y-auto rounded-lg border">
          {!searching ? (
            <p className="p-4 text-sm text-muted-foreground">
              Wpisz co najmniej 2 znaki albo ustaw filtr, np. nomenklaturę i „Na stanie”.
            </p>
          ) : list.isLoading ? (
            <div className="loading-shimmer m-2 h-40 rounded-md" />
          ) : products.length === 0 ? (
            <p className="p-4 text-sm text-muted-foreground">Nic nie znaleziono.</p>
          ) : (
            <ul className="divide-y text-sm">
              <li className="sticky top-0 z-10 flex items-center gap-2 bg-muted px-2 py-1.5 text-xs text-muted-foreground">
                <input
                  type="checkbox"
                  aria-label="Zaznacz wszystkie"
                  className="size-4 accent-primary"
                  checked={selectable.length > 0 && selectable.every((product) => chosen.has(product.itm8))}
                  onChange={(event) =>
                    setChosen(event.target.checked ? new Set(selectable.map((product) => product.itm8)) : new Set())
                  }
                />
                <span className="tabular-nums">
                  {list.data?.pages[0]?.total ?? products.length} wyników · {free.length} jeszcze bez półki
                </span>
              </li>
              {free.map((product) => (
                <ProductRow
                  key={product.itm8}
                  product={product}
                  checked={chosen.has(product.itm8)}
                  onToggle={() => toggle(product.itm8)}
                >
                  <Button size="sm" variant="outline" onClick={() => add([product.itm8])}>
                    <PlusIcon data-icon="inline-start" />
                    Dodaj
                  </Button>
                </ProductRow>
              ))}
              {placed.length > 0 && (
                <li className="bg-muted/60 px-2 py-1.5 text-xs font-medium text-muted-foreground">
                  Już stoją na półkach ({placed.length})
                </li>
              )}
              {placed.map((product) => {
                const where = byItm8.get(product.itm8) ?? []
                const onThis = where.some((placement) => placement.location.shelfId === shelfId)
                return (
                  <ProductRow
                    key={product.itm8}
                    product={product}
                    checked={chosen.has(product.itm8)}
                    onToggle={onThis ? undefined : () => toggle(product.itm8)}
                    muted
                    places={
                      <ul className="mt-1 grid gap-1">
                        {where.map((placement) => (
                          <li key={placement.productId} className="flex flex-wrap items-center gap-1.5">
                            <Badge
                              variant="outline"
                              className={cn(
                                placement.location.shelfId === shelfId &&
                                  'border-emerald-600 bg-emerald-200 text-emerald-950 dark:bg-emerald-900/60 dark:text-emerald-100',
                              )}
                            >
                              {placement.location.shelfId === shelfId ? 'Na tej półce' : 'Już na półce'}
                            </Badge>
                            <span className="text-xs text-muted-foreground">{placement.location.label}</span>
                            {placement.location.shelfId !== shelfId && (
                              <Button
                                size="xs"
                                variant="ghost"
                                onClick={() => moveHere(placement)}
                                title="Zdejmij stamtąd i postaw na tej półce"
                              >
                                <ArrowRightLeftIcon data-icon="inline-start" />
                                Przenieś tutaj
                              </Button>
                            )}
                          </li>
                        ))}
                      </ul>
                    }
                  >
                    {!onThis && (
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => add([product.itm8], 'Dodano kopię na półkę')}
                        title="Artykuł zostaje tam, gdzie stoi, i staje też na tej półce"
                      >
                        <CopyPlusIcon data-icon="inline-start" />
                        Dodaj kopię
                      </Button>
                    )}
                  </ProductRow>
                )
              })}
              <div ref={loadMore} />
              {(list.isFetchingNextPage || products.some((product) => !checked.has(product.itm8))) && (
                <li className="loading-shimmer m-2 h-10 rounded-md" />
              )}
            </ul>
          )}
        </div>

        <div className="flex flex-wrap items-center justify-end gap-2">
          {chosen.size > 0 && (
            <span className="me-auto text-sm text-muted-foreground tabular-nums">Zaznaczone: {chosen.size}</span>
          )}
          <Button variant="outline" onClick={() => onOpenChange(false)}>
            Zamknij
          </Button>
          <Button disabled={chosen.size === 0} loading={actions.addMany.isPending} onClick={() => add([...chosen])}>
            <PlusIcon data-icon="inline-start" />
            Dodaj zaznaczone ({chosen.size})
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  )
}

function here(byItm8: Map<string, Placement[]>, product: ProductListItem, shelfId: string) {
  return (byItm8.get(product.itm8) ?? []).some((placement) => placement.location.shelfId === shelfId)
}

function ProductRow({
  product,
  checked,
  onToggle,
  muted = false,
  places,
  children,
}: {
  product: ProductListItem
  checked: boolean
  onToggle?: () => void
  muted?: boolean
  places?: React.ReactNode
  children?: React.ReactNode
}) {
  const facts = [
    product.ean,
    `ITM8 ${product.itm8.replace(/^0+(?=.)/, '')}`,
    product.subfamilyCode,
    product.stock !== null ? `stan ${number.format(product.stock)}` : null,
    product.rotation !== null ? `rot. ${number.format(product.rotation)}` : null,
  ].filter(Boolean)
  const sale = product.promoPrice ?? product.salePrice
  return (
    <li className={cn('flex items-start gap-2 px-2 py-2', checked && 'bg-primary/5', muted && 'bg-muted/20')}>
      <input
        type="checkbox"
        checked={checked}
        disabled={!onToggle}
        onChange={onToggle}
        className="mt-1 size-4 accent-primary disabled:opacity-30"
        aria-label="Zaznacz"
      />
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5">
          <span className="font-medium">{product.name ?? product.itm8}</span>
          {product.brand && <span className="text-muted-foreground">{product.brand}</span>}
          <ArticleStatsButton article={product} />
          {product.inLastReport === false && (
            <Badge
              variant="outline"
              className="border-pink-600 bg-pink-200 text-pink-950 dark:bg-pink-900/60 dark:text-pink-100"
            >
              poza raportem
            </Badge>
          )}
        </div>
        <div className="text-xs text-muted-foreground tabular-nums">
          {facts.join(' · ')}
          {sale !== null && (
            <span className={cn('ms-2 font-medium text-foreground', product.promoPrice !== null && 'text-orange-600')}>
              {price.format(sale)}
            </span>
          )}
        </div>
        {places}
      </div>
      <div className="shrink-0">{children}</div>
    </li>
  )
}
