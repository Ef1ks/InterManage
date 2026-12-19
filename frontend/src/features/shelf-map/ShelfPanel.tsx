import { useEffect, useMemo, useState } from 'react'
import {
  ArrowRightLeftIcon,
  ArrowUpDownIcon,
  EraserIcon,
  GripVerticalIcon,
  ListPlusIcon,
  PlusIcon,
  PrinterIcon,
  SearchIcon,
  Trash2Icon,
} from 'lucide-react'
import { toast } from 'sonner'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { useSalesNomenclatures } from '@/features/sales/api'
import { useChangeEffect } from '@/lib/use-change-effect'
import { cn } from '@/lib/utils'

import {
  printRack,
  type Risk,
  useClearShelf,
  useShelfProductActions,
  useShelfProducts,
  useSwapActions,
  type MapElementView,
  type ShelfItem,
} from './api'
import { PrintLabelsButton } from './PrintLabelsButton'
import { daysLeftLabel, formatDay, KIND_LABELS, RISK_LABELS, RISK_STYLES, shelfLabel, showError } from './format'
import { ShelfProductSearch } from './ShelfProductSearch'

const dayMs = 86_400_000

/** Wybór pola z produktami przeciąganymi na mapę (MIME tylko dla tej aplikacji). */
export const DRAG_TYPE = 'application/x-intermanage-shelf-products'

/**
 * Półki wybranego regału albo palety: lista produktów, punkt wyjścia z nomenklatur, sprzątanie (zdjęcie z półki) i
 * przenoszenie na dowolną półkę, także przeciągnięciem na element mapy.
 */
export function ShelfPanel({
  storeId,
  element,
  elements,
  shelfId,
  onShelf,
  onDragProducts,
}: {
  storeId: string
  element: MapElementView
  elements: MapElementView[]
  shelfId: string | null
  onShelf: (shelfId: string) => void
  /** Produkty chwycone do przeciągnięcia na mapę: id wpisów i półka, z której pochodzą. */
  onDragProducts: (drag: { ids: string[]; fromShelfId: string } | null) => void
}) {
  const products = useShelfProducts(storeId, shelfId)
  const actions = useShelfProductActions(storeId)
  const clearShelf = useClearShelf(storeId)
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [filter, setFilter] = useState('')
  const [nomenclatureOpen, setNomenclatureOpen] = useState(false)
  const [searchOpen, setSearchOpen] = useState(false)
  const [moveTarget, setMoveTarget] = useState('')
  const [swapOpen, setSwapOpen] = useState(false)
  const swap = useSwapActions(storeId)

  useChangeEffect(() => setSelected(new Set()), [shelfId])

  const items = useMemo(() => products.data?.items ?? [], [products.data])
  const visible = useMemo(() => {
    const words = filter.toLowerCase().split(/\s+/).filter(Boolean)
    return items.filter((item) => {
      const text = `${item.name ?? ''} ${item.brand ?? ''} ${item.itm8} ${item.ean ?? ''}`.toLowerCase()
      return words.every((word) => text.includes(word))
    })
  }, [items, filter])

  const targets = useMemo(
    () =>
      elements
        .filter((candidate) => candidate.shelves.length > 0)
        .flatMap((candidate) =>
          candidate.shelves.map((shelf) => ({
            id: shelf.id,
            label: `${candidate.name} · ${shelfLabel(candidate.kind, shelf.position)}`,
          })),
        )
        .filter((target) => target.id !== shelfId),
    [elements, shelfId],
  )

  if (element.shelves.length === 0) {
    return <p className="text-sm text-muted-foreground">Zapisz mapę, żeby dodać produkty na półki nowego elementu.</p>
  }

  const ids = [...selected]
  const toggle = (id: string) =>
    setSelected((current) => {
      const next = new Set(current)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })

  const remove = (removeIds: string[]) =>
    actions.remove.mutate(removeIds, {
      onSuccess: (result) => {
        setSelected(new Set())
        toast.success(`Zdjęto z półki: ${result.ids.length}`, {
          action: { label: 'Przywróć', onClick: () => actions.restore.mutate(result.ids) },
        })
      },
      onError: showError,
    })

  const move = (moveIds: string[], target: string) => {
    const from = shelfId
    actions.move.mutate(
      { ids: moveIds, shelfId: target },
      {
        onSuccess: (result) => {
          setSelected(new Set())
          setMoveTarget('')
          toast.success(`Przeniesiono: ${result.ids.length}`, {
            action: from
              ? { label: 'Cofnij', onClick: () => actions.move.mutate({ ids: result.ids, shelfId: from }) }
              : undefined,
          })
        },
        onError: showError,
      },
    )
  }

  const swapShelves = (first: string, second: string, secondLabel: string) =>
    swap.shelves.mutate(
      { first, second },
      {
        onSuccess: (result) => {
          setSwapOpen(false)
          toast.success(
            result.toSecond + result.toFirst === 0
              ? 'Na obu półkach stoi to samo, nic się nie zmieniło'
              : `Zamieniono z: ${secondLabel} (${result.toSecond} ↔ ${result.toFirst})`,
            result.toSecond + result.toFirst === 0
              ? undefined
              : {
                  action: {
                    label: 'Cofnij',
                    onClick: () => swap.shelves.mutate({ first, second }, { onError: showError }),
                  },
                },
          )
        },
        onError: showError,
      },
    )

  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Półki">
        {element.shelves.map((shelf) => (
          <button
            key={shelf.id}
            type="button"
            role="tab"
            aria-selected={shelf.id === shelfId}
            onClick={() => onShelf(shelf.id)}
            className={cn(
              'flex items-center gap-1.5 rounded-lg border px-2.5 py-1 text-sm transition-colors',
              shelf.id === shelfId ? 'border-primary bg-primary text-primary-foreground' : 'hover:bg-muted',
            )}
          >
            {element.kind === 'PALLET' ? 'Paleta' : shelfLabel(element.kind, shelf.position)}
            <span className="tabular-nums opacity-70">{shelf.productCount}</span>
            {shelf.alertCount > 0 && (
              <span
                className={cn(
                  'shelf-blink size-2 rounded-full',
                  shelf.worstRisk === 'HIGH_RISK'
                    ? 'bg-red-600'
                    : shelf.worstRisk === 'MEDIUM_RISK'
                      ? 'bg-amber-500'
                      : 'bg-zinc-400',
                )}
                aria-label={`${shelf.alertCount} alertów`}
              />
            )}
          </button>
        ))}
      </div>

      {shelfId && (
        <>
          <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
            Kod półki
            <span className="rounded-md bg-muted px-1.5 py-0.5 font-mono text-sm text-foreground tabular-nums">
              {element.shelves.find((shelf) => shelf.id === shelfId)?.code ?? '–'}
            </span>
            <Button
              size="xs"
              variant="ghost"
              className="ml-auto"
              onClick={() => printRack(storeId, element.id).catch(showError)}
              title="Schemat regału i co stoi na każdej półce, z krótkimi terminami"
            >
              <PrinterIcon data-icon="inline-start" />
              Drukuj regał
            </Button>
            <PrintLabelsButton
              storeId={storeId}
              elementIds={[element.id]}
              label="Drukuj kody regału"
              size="xs"
              variant="ghost"
            />
          </div>
          <div className="flex flex-wrap gap-2">
            <Button
              size="sm"
              variant="outline"
              disabled={items.length === 0}
              loading={clearShelf.isPending}
              onClick={() =>
                clearShelf.mutate(shelfId, {
                  onSuccess: (result) =>
                    toast.success(`Wyczyszczono półkę: ${result.ids.length}`, {
                      action: { label: 'Przywróć', onClick: () => actions.restore.mutate(result.ids) },
                    }),
                  onError: showError,
                })
              }
              title="Zdejmij wszystko z półki (np. przeniesiona w całości)"
            >
              <EraserIcon data-icon="inline-start" />
              Wyczyść półkę
            </Button>
            <Button
              size="sm"
              variant="outline"
              onClick={() => setSwapOpen(true)}
              title="Zawartość tej półki idzie na inną, a tamtej tutaj"
            >
              <ArrowUpDownIcon data-icon="inline-start" />
              Zamień z półką
            </Button>
            <Button size="sm" variant="outline" onClick={() => setNomenclatureOpen(true)}>
              <ListPlusIcon data-icon="inline-start" />Z nomenklatur
            </Button>
            <Button size="sm" onClick={() => setSearchOpen(true)}>
              <PlusIcon data-icon="inline-start" />
              Dodaj produkty
            </Button>
          </div>

          <div className="relative">
            <SearchIcon className="pointer-events-none absolute top-1/2 left-2.5 size-4 -translate-y-1/2 text-muted-foreground" />
            <Input
              value={filter}
              onChange={(event) => setFilter(event.target.value)}
              placeholder={`Szukaj wśród ${items.length} produktów`}
              className="pl-8"
              aria-label="Szukaj na półce"
            />
          </div>

          {ids.length > 0 && (
            <div className="flex flex-wrap items-center gap-2 rounded-lg bg-muted p-2 text-sm">
              <span className="font-medium tabular-nums">Zaznaczone: {ids.length}</span>
              <Button size="sm" variant="destructive" onClick={() => remove(ids)}>
                <Trash2Icon data-icon="inline-start" />
                Nie ma na półce
              </Button>
              <select
                value={moveTarget}
                onChange={(event) => setMoveTarget(event.target.value)}
                className="h-7 min-w-0 flex-1 rounded-md border border-input bg-background px-2 text-sm dark:bg-input/30"
                aria-label="Przenieś na półkę"
              >
                <option value="">Przenieś na…</option>
                {targets.map((target) => (
                  <option key={target.id} value={target.id}>
                    {target.label}
                  </option>
                ))}
              </select>
              <Button size="sm" disabled={!moveTarget} onClick={() => move(ids, moveTarget)}>
                <ArrowRightLeftIcon data-icon="inline-start" />
                Przenieś
              </Button>
            </div>
          )}

          {products.isLoading ? (
            <div className="loading-shimmer h-40 rounded-lg" />
          ) : items.length === 0 ? (
            <p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">
              Półka jest pusta. Zacznij od nomenklatur, które tu stoją, a potem zdejmij to, czego nie ma.
            </p>
          ) : (
            <ul className="flex max-h-[50vh] flex-col divide-y overflow-y-auto rounded-lg border">
              <li className="flex items-center gap-2 bg-muted/50 px-2 py-1.5 text-xs text-muted-foreground">
                <input
                  type="checkbox"
                  aria-label="Zaznacz widoczne"
                  checked={visible.length > 0 && visible.every((item) => selected.has(item.id))}
                  onChange={(event) =>
                    setSelected(event.target.checked ? new Set(visible.map((item) => item.id)) : new Set())
                  }
                  className="size-4 accent-primary"
                />
                {visible.length} z {items.length} · przeciągnij na regał na mapie, żeby przenieść
              </li>
              {visible.map((item) => (
                <ProductRow
                  key={item.id}
                  item={item}
                  checked={selected.has(item.id)}
                  onToggle={() => toggle(item.id)}
                  onRemove={() => remove([item.id])}
                  onDragStart={() =>
                    onDragProducts({ ids: selected.has(item.id) ? ids : [item.id], fromShelfId: shelfId })
                  }
                  onDragEnd={() => onDragProducts(null)}
                />
              ))}
            </ul>
          )}
          <ShelfProductSearch
            storeId={storeId}
            shelfId={shelfId}
            shelfName={`${element.name} · ${shelfLabel(element.kind, element.shelves.find((shelf) => shelf.id === shelfId)?.position ?? 1)}`}
            open={searchOpen}
            onOpenChange={setSearchOpen}
          />
          <SwapShelfDialog
            open={swapOpen}
            onOpenChange={setSwapOpen}
            element={element}
            elements={elements}
            shelfId={shelfId}
            pending={swap.shelves.isPending}
            onPick={(target, label) => swapShelves(shelfId, target, label)}
          />
          <NomenclatureDialog
            storeId={storeId}
            open={nomenclatureOpen}
            onOpenChange={setNomenclatureOpen}
            title={`${KIND_LABELS[element.kind]} ${element.name}`}
            onConfirm={(codes) =>
              actions.fromNomenclatures.mutate(
                { shelfId, codes },
                {
                  onSuccess: (result) => {
                    setNomenclatureOpen(false)
                    toast.success(
                      result.ids.length
                        ? `Dodano ${result.ids.length} produktów. Zdejmij te, których tu nie ma.`
                        : 'Wszystkie produkty tych nomenklatur już stoją na tej półce',
                      result.ids.length
                        ? { action: { label: 'Cofnij', onClick: () => actions.remove.mutate(result.ids) } }
                        : undefined,
                    )
                  },
                  onError: showError,
                },
              )
            }
            pending={actions.fromNomenclatures.isPending}
          />
        </>
      )}
    </div>
  )
}

/** Wybór półki do zamiany zawartości: najpierw półki tego samego regału, potem pozostałe regały i palety. */
function SwapShelfDialog({
  open,
  onOpenChange,
  element,
  elements,
  shelfId,
  pending,
  onPick,
}: {
  open: boolean
  onOpenChange: (open: boolean) => void
  element: MapElementView
  elements: MapElementView[]
  shelfId: string
  pending: boolean
  onPick: (shelfId: string, label: string) => void
}) {
  const [filter, setFilter] = useState('')
  const current = element.shelves.find((shelf) => shelf.id === shelfId)
  const words = filter.toLowerCase().split(/\s+/).filter(Boolean)
  const groups = [element, ...elements.filter((candidate) => candidate.id !== element.id)]
    .filter((candidate) => candidate.shelves.length > 0)
    .filter((candidate) => {
      const text = `${candidate.name} ${candidate.code ?? ''}`.toLowerCase()
      return candidate.id === element.id || words.every((word) => text.includes(word))
    })
  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        if (!next) setFilter('')
        onOpenChange(next)
      }}
    >
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>Zamień z półką</DialogTitle>
          <DialogDescription>
            {element.name} · {current ? shelfLabel(element.kind, current.position) : ''}: produkty z tej półki idą na
            wybraną, a z wybranej tutaj.
          </DialogDescription>
        </DialogHeader>
        <Input
          value={filter}
          onChange={(event) => setFilter(event.target.value)}
          placeholder="Szukaj regału albo palety (nazwa, kod)"
          aria-label="Szukaj regału"
        />
        <div className="grid max-h-[55vh] gap-3 overflow-y-auto">
          {groups.map((candidate) => (
            <div key={candidate.id} className="grid gap-1.5">
              <p className="text-xs font-medium text-muted-foreground">
                {candidate.id === element.id ? `${candidate.name} (ten sam)` : candidate.name}
              </p>
              <div className="flex flex-wrap gap-1.5">
                {candidate.shelves
                  .filter((shelf) => shelf.id !== shelfId)
                  .map((shelf) => {
                    const label = `${candidate.name} · ${shelfLabel(candidate.kind, shelf.position)}`
                    return (
                      <Button
                        key={shelf.id}
                        size="sm"
                        variant="outline"
                        disabled={pending}
                        onClick={() => onPick(shelf.id, label)}
                      >
                        {candidate.kind === 'PALLET' ? 'Paleta' : shelfLabel(candidate.kind, shelf.position)}
                        <span className="tabular-nums opacity-70">{shelf.productCount}</span>
                      </Button>
                    )
                  })}
              </div>
            </div>
          ))}
        </div>
      </DialogContent>
    </Dialog>
  )
}

function ProductRow({
  item,
  checked,
  onToggle,
  onRemove,
  onDragStart,
  onDragEnd,
}: {
  item: ShelfItem
  checked: boolean
  onToggle: () => void
  onRemove: () => void
  onDragStart: () => void
  onDragEnd: () => void
}) {
  const days =
    item.nearestExpiry === null
      ? null
      : Math.round((new Date(`${item.nearestExpiry}T12:00:00`).getTime() - Date.now()) / dayMs)
  return (
    <li
      draggable
      onDragStart={(event) => {
        event.dataTransfer.setData(DRAG_TYPE, item.id)
        event.dataTransfer.effectAllowed = 'move'
        onDragStart()
      }}
      onDragEnd={onDragEnd}
      className={cn(
        'group flex items-center gap-2 px-2 py-1.5 text-sm',
        checked && 'bg-primary/5',
        item.risk && RISK_ROW[item.risk],
      )}
    >
      <input
        type="checkbox"
        checked={checked}
        onChange={onToggle}
        className="size-4 accent-primary"
        aria-label="Zaznacz"
      />
      <GripVerticalIcon aria-hidden className="size-4 shrink-0 cursor-grab text-muted-foreground/60" />
      <div className="min-w-0 flex-1">
        <div className="truncate font-medium">{item.name ?? item.itm8}</div>
        <div className="truncate text-xs text-muted-foreground tabular-nums">
          {[item.brand, item.ean, `ITM8 ${item.itm8.replace(/^0+/, '')}`].filter(Boolean).join(' · ')}
        </div>
      </div>
      {item.nearestExpiry && days !== null && (
        <Badge
          variant="outline"
          className={cn('shrink-0 tabular-nums', item.risk && cn(RISK_STYLES[item.risk], 'shelf-blink'))}
          title={
            `Najbliższa data: ${formatDay(item.nearestExpiry)}` + (item.risk ? ` · ${RISK_LABELS[item.risk]}` : '')
          }
        >
          {daysLeftLabel(days)}
        </Badge>
      )}
      <Button
        size="icon-xs"
        variant="ghost"
        onClick={onRemove}
        aria-label="Nie ma na półce"
        title="Nie ma na półce"
        className="opacity-0 group-hover:opacity-100 focus-visible:opacity-100"
      >
        <Trash2Icon />
      </Button>
    </li>
  )
}

/** Tło wiersza z krótkim terminem (partia w oknie alertu). */
const RISK_ROW: Record<Risk, string> = {
  HIGH_RISK: 'bg-red-200 dark:bg-red-950/60',
  MEDIUM_RISK: 'bg-amber-200 dark:bg-amber-950/60',
  LIKELY_SOLD: 'bg-zinc-200 dark:bg-zinc-800/60',
}

/** Rejony, rodziny i podrodziny do masowego dodania na półkę. */
function NomenclatureDialog({
  storeId,
  open,
  onOpenChange,
  title,
  onConfirm,
  pending,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  title: string
  onConfirm: (codes: string[]) => void
  pending: boolean
}) {
  const nomenclatures = useSalesNomenclatures(storeId, open)
  const [query, setQuery] = useState('')
  const [chosen, setChosen] = useState<Set<string>>(new Set())
  useEffect(() => {
    if (open) {
      setChosen(new Set())
      setQuery('')
    }
  }, [open])
  const words = query.toLowerCase().split(/\s+/).filter(Boolean)
  const list = (nomenclatures.data ?? []).filter((item) => {
    const text = `${item.code} ${item.name}`.toLowerCase()
    return words.every((word) => text.includes(word))
  })
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>Produkty z nomenklatur</DialogTitle>
          <DialogDescription>
            {title}: wszystkie artykuły z kartoteki z zaznaczonych pozycji trafią na półkę. Potem zdejmij te, których tu
            nie ma.
          </DialogDescription>
        </DialogHeader>
        <Input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Szukaj: kod albo nazwa" />
        <ul className="max-h-80 overflow-y-auto rounded-lg border text-sm">
          {nomenclatures.isLoading && <li className="loading-shimmer m-2 h-32 rounded-md" />}
          {list.slice(0, 300).map((item) => (
            <li key={item.code}>
              <label
                className={cn(
                  'flex cursor-pointer items-center gap-2 px-2 py-1.5 hover:bg-muted',
                  item.level === 'FAMILY' && 'pl-6',
                  item.level === 'SUBFAMILY' && 'pl-10',
                )}
              >
                <input
                  type="checkbox"
                  checked={chosen.has(item.code)}
                  onChange={() =>
                    setChosen((current) => {
                      const next = new Set(current)
                      if (next.has(item.code)) next.delete(item.code)
                      else next.add(item.code)
                      return next
                    })
                  }
                  className="size-4 accent-primary"
                />
                <span className="font-mono text-xs text-muted-foreground">{item.code}</span>
                <span className={cn(item.level === 'REGION' && 'font-medium')}>{item.name}</span>
              </label>
            </li>
          ))}
        </ul>
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>
            Anuluj
          </Button>
          <Button disabled={chosen.size === 0} loading={pending} onClick={() => onConfirm([...chosen])}>
            Dodaj na półkę ({chosen.size})
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
