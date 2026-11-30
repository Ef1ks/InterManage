import { useEffect, useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import {
  AlertTriangleIcon,
  CheckIcon,
  HistoryIcon,
  MapPinIcon,
  PackageXIcon,
  PencilLineIcon,
  PercentIcon,
  PlusIcon,
  SearchIcon,
  Trash2Icon,
} from 'lucide-react'
import { Link, useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { DateField, Form, FormActions, TextField } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { api, ApiError } from '@/lib/api'
import { todayIso } from '@/lib/dates'
import type { ProductListPage } from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  useBatchActions,
  useBatchCheck,
  useBatches,
  useBatchMovements,
  useShelfMap,
  type Batch,
  type BatchAction,
} from './api'
import {
  daysLeftLabel,
  formatDateTime,
  formatDay,
  MOVEMENT_LABELS,
  qtyFormat,
  RISK_LABELS,
  RISK_STYLES,
  scoreFormat,
  SOURCE_LABELS,
  STATUS_LABELS,
  showError,
} from './format'
import { shelfOnMap } from './paths'

type Tab = 'check' | 'sold' | 'open' | 'closed'

const TABS: { key: Tab; label: string }[] = [
  { key: 'check', label: 'Do sprawdzenia' },
  { key: 'sold', label: 'Prawdopodobnie sprzedane' },
  { key: 'open', label: 'Wszystkie na półkach' },
  { key: 'closed', label: 'Zamknięte' },
]

const ACTION_DONE: Record<BatchAction, string> = {
  DEPLETED: 'Zamknięto: brak na półce',
  DISCOUNTED: 'Przeceniono, alert wróci w dniu daty',
  WRITTEN_OFF: 'Zapisano stratę',
  ADJUST: 'Poprawiono ilość',
  CONFIRM: 'Potwierdzono partię',
}

/**
 * Daty ważności: partie w oknie alertu po kolejności obchodu (alejka, regał, półka), z wskaźnikiem ze sprzedaży.
 * Nic nie zamyka się samo: każdą partię zamyka człowiek, a ostatni ruch można cofnąć.
 */
export function ExpiryPage({ storeId }: { storeId: string }) {
  const [params, setParams] = useSearchParams()
  const tab = (params.get('widok') as Tab | null) ?? 'check'
  const query = params.get('szukaj') ?? ''
  const aisle = params.get('alejka') ?? ''
  const open = useBatches(storeId, false)
  const closed = useBatches(storeId, true)
  const map = useShelfMap(storeId)
  const actions = useBatchActions(storeId)
  const [adding, setAdding] = useState(false)
  const [adjusting, setAdjusting] = useState<Batch | null>(null)
  const [history, setHistory] = useState<Batch | null>(null)

  const setParam = (key: string, value: string) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        if (value) next.set(key, value)
        else next.delete(key)
        return next
      },
      { replace: true },
    )

  const aisles = useMemo(
    () =>
      (map.data?.elements ?? [])
        .filter((element) => element.kind === 'AISLE')
        .sort((a, b) => a.routeOrder - b.routeOrder),
    [map.data],
  )
  const aisleOrder = useMemo(() => new Map(aisles.map((element, index) => [element.id, index])), [aisles])

  const source = tab === 'closed' ? closed.data?.items : open.data?.items
  const counts = useMemo(() => {
    const items = open.data?.items ?? []
    return {
      check: items.filter((item) => item.inAlert && item.risk !== 'LIKELY_SOLD').length,
      sold: items.filter((item) => item.inAlert && item.risk === 'LIKELY_SOLD').length,
      open: items.length,
      closed: closed.data?.items.length ?? 0,
    }
  }, [open.data, closed.data])

  const rows = useMemo(() => {
    const words = query.toLowerCase().split(/\s+/).filter(Boolean)
    const list = (source ?? []).filter((item) => {
      if (tab === 'check' && !(item.inAlert && item.risk !== 'LIKELY_SOLD')) return false
      if (tab === 'sold' && !(item.inAlert && item.risk === 'LIKELY_SOLD')) return false
      if (aisle && item.location?.aisleId !== aisle) return false
      const text = `${item.name ?? ''} ${item.brand ?? ''} ${item.itm8} ${item.ean ?? ''}`.toLowerCase()
      return words.every((word) => text.includes(word))
    })
    if (tab === 'closed') return list
    // Kolejność obchodu: alejka z mapy, potem miejsce, potem data; bez miejsca na końcu.
    return [...list].sort((a, b) => {
      const aa = a.location?.aisleId ? (aisleOrder.get(a.location.aisleId) ?? 999) : 1000
      const bb = b.location?.aisleId ? (aisleOrder.get(b.location.aisleId) ?? 999) : 1000
      if (aa !== bb) return aa - bb
      const la = a.location?.label ?? ''
      const lb = b.location?.label ?? ''
      if (la !== lb) return la.localeCompare(lb, 'pl', { numeric: true })
      return a.expiryDate.localeCompare(b.expiryDate)
    })
  }, [source, query, tab, aisle, aisleOrder])

  const act = (batch: Batch, action: BatchAction, quantity?: number) =>
    actions.act.mutate(
      { id: batch.id, action, quantity },
      {
        onSuccess: () =>
          toast.success(`${ACTION_DONE[action]}: ${batch.name ?? batch.itm8}`, {
            action: { label: 'Cofnij', onClick: () => actions.revert.mutate(batch.id, { onError: showError }) },
          }),
        onError: showError,
      },
    )

  const loading = tab === 'closed' ? closed.isLoading : open.isLoading

  return (
    <div className="grid gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <div className="flex flex-wrap gap-1 rounded-xl bg-muted p-1" role="tablist" aria-label="Partie">
          {TABS.map((item) => (
            <button
              key={item.key}
              type="button"
              role="tab"
              aria-selected={tab === item.key}
              onClick={() => setParam('widok', item.key === 'check' ? '' : item.key)}
              className={cn(
                'flex items-center gap-2 rounded-lg px-3 py-1.5 text-sm font-medium transition-colors',
                tab === item.key ? 'bg-background shadow-sm' : 'text-muted-foreground hover:text-foreground',
              )}
            >
              {item.label}
              <span
                className={cn(
                  'rounded-full px-1.5 text-xs tabular-nums',
                  item.key === 'check' && counts.check > 0
                    ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-50'
                    : 'bg-foreground/10',
                )}
              >
                {counts[item.key]}
              </span>
            </button>
          ))}
        </div>
        <Button className="ml-auto" onClick={() => setAdding(true)}>
          <PlusIcon data-icon="inline-start" />
          Dodaj partię
        </Button>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <div className="relative min-w-60 flex-1">
          <SearchIcon className="pointer-events-none absolute top-1/2 left-2.5 size-4 -translate-y-1/2 text-muted-foreground" />
          <Input
            value={query}
            onChange={(event) => setParam('szukaj', event.target.value)}
            placeholder="Szukaj: nazwa, marka, EAN, ITM8"
            className="pl-8"
            aria-label="Szukaj partii"
          />
        </div>
        <select
          value={aisle}
          onChange={(event) => setParam('alejka', event.target.value)}
          className="h-8 rounded-lg border border-input bg-background px-2 text-sm dark:bg-input/30"
          aria-label="Alejka"
        >
          <option value="">Wszystkie alejki</option>
          {aisles.map((element) => (
            <option key={element.id} value={element.id}>
              {element.name}
            </option>
          ))}
        </select>
        {open.data?.lastSaleDate && (
          <span className="text-xs text-muted-foreground">
            Sprzedaż do {formatDay(open.data.lastSaleDate)} (raport z wczoraj)
          </span>
        )}
      </div>

      {loading ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : rows.length === 0 ? (
        <div className="rounded-xl border border-dashed p-10 text-center">
          <p className="font-medium">
            {tab === 'check'
              ? 'Nic do sprawdzenia'
              : tab === 'sold'
                ? 'Brak partii, które pewnie zeszły'
                : 'Brak partii'}
          </p>
          <p className="mt-1 text-sm text-muted-foreground">
            Partie powstają same z dostaw z bazy, z wykładania na kolektorze i z „Dodaj partię”.
          </p>
        </div>
      ) : (
        <div className="overflow-x-auto rounded-xl border bg-card">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Miejsce</TableHead>
                <TableHead>Artykuł</TableHead>
                <TableHead>Data ważności</TableHead>
                <TableHead className="text-right">Ilość</TableHead>
                <TableHead className="text-right">Sprzedano</TableHead>
                <TableHead>Ocena</TableHead>
                <TableHead className="text-right">Akcje</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map((batch) => (
                <BatchRow
                  key={batch.id}
                  batch={batch}
                  closed={tab === 'closed'}
                  pending={actions.act.isPending && actions.act.variables?.id === batch.id}
                  onAction={(action) => act(batch, action)}
                  onAdjust={() => setAdjusting(batch)}
                  onHistory={() => setHistory(batch)}
                />
              ))}
            </TableBody>
          </Table>
        </div>
      )}

      <AddBatchDialog storeId={storeId} open={adding} onOpenChange={setAdding} />
      <AdjustDialog
        batch={adjusting}
        onClose={() => setAdjusting(null)}
        onSave={(quantity) => {
          if (adjusting) act(adjusting, 'ADJUST', quantity)
          setAdjusting(null)
        }}
      />
      <HistoryDialog storeId={storeId} batch={history} onClose={() => setHistory(null)} />
    </div>
  )
}

function BatchRow({
  batch,
  closed,
  pending,
  onAction,
  onAdjust,
  onHistory,
}: {
  batch: Batch
  closed: boolean
  pending: boolean
  onAction: (action: BatchAction) => void
  onAdjust: () => void
  onHistory: () => void
}) {
  const urgent = batch.daysLeft <= 0
  return (
    <TableRow className={cn(pending && 'opacity-60')}>
      <TableCell className="max-w-56">
        {batch.location ? (
          <Link
            to={shelfOnMap(batch.location.shelfId)}
            className="inline-flex items-center gap-1 text-sm hover:underline"
            title="Pokaż na mapie"
          >
            <MapPinIcon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />
            <span className="truncate">{batch.location.label}</span>
          </Link>
        ) : (
          <span className="text-sm text-muted-foreground">bez miejsca na mapie</span>
        )}
      </TableCell>
      <TableCell className="max-w-72">
        <div className="truncate font-medium">{batch.name ?? batch.itm8}</div>
        <div className="truncate text-xs text-muted-foreground tabular-nums">
          {[batch.brand, batch.ean, SOURCE_LABELS[batch.source]].filter(Boolean).join(' · ')}
          {batch.source === 'BASE_DELIVERY' && !batch.confirmed && ' · niepotwierdzona'}
        </div>
      </TableCell>
      <TableCell className="whitespace-nowrap tabular-nums">
        <div className={cn('font-medium', urgent && !closed && 'text-red-700 dark:text-red-400')}>
          {formatDay(batch.expiryDate)}
        </div>
        <div className="text-xs text-muted-foreground">
          {closed ? STATUS_LABELS[batch.status] : daysLeftLabel(batch.daysLeft)}
          {batch.status === 'DISCOUNTED' && !closed && ' · przeceniona'}
        </div>
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {qtyFormat.format(batch.currentQty)}
        {batch.legacyQty != null && batch.legacyQty > 0 && (
          <div className="text-xs text-muted-foreground">+{qtyFormat.format(batch.legacyQty)} starych</div>
        )}
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {qtyFormat.format(batch.sold)}
        <div className="text-xs text-muted-foreground">od {formatDay(batch.salesFrom)}</div>
      </TableCell>
      <TableCell>
        {batch.risk ? (
          <Badge
            className={cn('gap-1', RISK_STYLES[batch.risk])}
            title={`Wskaźnik ${batch.score === null ? '–' : scoreFormat.format(batch.score)}`}
          >
            {batch.risk === 'HIGH_RISK' && <AlertTriangleIcon aria-hidden />}
            {RISK_LABELS[batch.risk]}
          </Badge>
        ) : (
          <span className="text-xs text-muted-foreground">
            {closed ? '' : `alert ${daysLeftLabel(Math.max(0, batch.daysLeft - batch.alertDays))}`}
          </span>
        )}
      </TableCell>
      <TableCell>
        <div className="flex justify-end gap-1">
          {!closed && (
            <>
              <Button
                size="sm"
                variant="outline"
                onClick={() => onAction('DEPLETED')}
                title="Brak na półce: zamknij partię"
              >
                <PackageXIcon data-icon="inline-start" />
                Brak
              </Button>
              {batch.status !== 'DISCOUNTED' && (
                <Button
                  size="icon-sm"
                  variant="outline"
                  onClick={() => onAction('DISCOUNTED')}
                  aria-label="Przeceniono"
                  title="Przeceniono"
                >
                  <PercentIcon />
                </Button>
              )}
              <Button
                size="icon-sm"
                variant="outline"
                onClick={() => onAction('WRITTEN_OFF')}
                aria-label="Wycofano, strata"
                title="Wycofano, strata"
              >
                <Trash2Icon />
              </Button>
              <Button
                size="icon-sm"
                variant="outline"
                onClick={onAdjust}
                aria-label="Korekta ilości"
                title="Korekta ilości"
              >
                <PencilLineIcon />
              </Button>
              {batch.source === 'BASE_DELIVERY' && !batch.confirmed && (
                <Button
                  size="icon-sm"
                  variant="outline"
                  onClick={() => onAction('CONFIRM')}
                  aria-label="Potwierdź"
                  title="Potwierdź datę i ilość"
                >
                  <CheckIcon />
                </Button>
              )}
            </>
          )}
          <Button
            size="icon-sm"
            variant="ghost"
            onClick={onHistory}
            aria-label="Historia ruchów"
            title="Historia ruchów"
          >
            <HistoryIcon />
          </Button>
        </div>
      </TableCell>
    </TableRow>
  )
}

function AdjustDialog({
  batch,
  onClose,
  onSave,
}: {
  batch: Batch | null
  onClose: () => void
  onSave: (quantity: number) => void
}) {
  const [value, setValue] = useState('')
  useEffect(() => setValue(batch ? String(batch.currentQty) : ''), [batch])
  const number = Number(value.replace(',', '.'))
  const valid = value.trim() !== '' && Number.isFinite(number) && number >= 0
  return (
    <Dialog open={batch !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-sm">
        <DialogHeader>
          <DialogTitle>Ile jest na półce?</DialogTitle>
          <DialogDescription>
            {batch?.name}, data {batch && formatDay(batch.expiryDate)}. Po policzeniu sprzedaż do oceny liczy się od
            dziś.
          </DialogDescription>
        </DialogHeader>
        <Form
          onSubmit={(event) => {
            event.preventDefault()
            if (valid) onSave(number)
          }}
        >
          <TextField
            label="Ilość na półce"
            inputMode="decimal"
            value={value}
            onChange={(event) => setValue(event.target.value)}
            autoFocus
          />
          <FormActions>
            <Button type="submit" size="xl" disabled={!valid}>
              Zapisz
            </Button>
          </FormActions>
        </Form>
      </DialogContent>
    </Dialog>
  )
}

function HistoryDialog({ storeId, batch, onClose }: { storeId: string; batch: Batch | null; onClose: () => void }) {
  const movements = useBatchMovements(storeId, batch?.id ?? null)
  return (
    <Dialog open={batch !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>Historia partii</DialogTitle>
          <DialogDescription>
            {batch?.name}, data {batch && formatDay(batch.expiryDate)}
          </DialogDescription>
        </DialogHeader>
        {movements.isLoading ? (
          <div className="loading-shimmer h-32 rounded-lg" />
        ) : (
          <ol className="grid gap-2">
            {movements.data?.map((movement) => (
              <li key={movement.id} className="rounded-lg border p-2 text-sm">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium">{MOVEMENT_LABELS[movement.reason] ?? movement.reason}</span>
                  <span className="text-xs text-muted-foreground tabular-nums">
                    {formatDateTime(movement.createdAt)}
                  </span>
                </div>
                <div className="text-xs text-muted-foreground">
                  {[
                    movement.deltaQty !== 0 &&
                      `${movement.deltaQty > 0 ? '+' : ''}${qtyFormat.format(movement.deltaQty)} szt.`,
                    STATUS_LABELS[movement.statusAfter],
                    movement.userName,
                    movement.collectorName && `kolektor ${movement.collectorName}`,
                    movement.note,
                  ]
                    .filter(Boolean)
                    .join(' · ')}
                </div>
              </li>
            ))}
          </ol>
        )}
      </DialogContent>
    </Dialog>
  )
}

/**
 * Nowa partia z przeglądarki: artykuł, data i ilość. Strażnik kolejności ostrzega przed krótszą datą niż na półce,
 * a dla nomenklatur z pytaniem o stare sztuki pyta, ile ich stoi.
 */
function AddBatchDialog({
  storeId,
  open,
  onOpenChange,
}: {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
}) {
  const [query, setQuery] = useState('')
  const [debounced, setDebounced] = useState('')
  const [itm8, setItm8] = useState<string | null>(null)
  const [expiry, setExpiry] = useState('')
  const [quantity, setQuantity] = useState('')
  const [legacy, setLegacy] = useState('')
  const [error, setError] = useState<string | null>(null)
  const check = useBatchCheck(storeId, itm8)
  const actions = useBatchActions(storeId)

  useEffect(() => {
    if (open) {
      setQuery('')
      setItm8(null)
      setExpiry('')
      setQuantity('')
      setLegacy('')
      setError(null)
    }
  }, [open])
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(query.trim()), 250)
    return () => clearTimeout(timer)
  }, [query])
  const results = useQuery({
    queryKey: ['stores', storeId, 'products', 'batch-search', debounced],
    queryFn: () => api<ProductListPage>(`/stores/${storeId}/products?${new URLSearchParams({ query: debounced })}`),
    enabled: debounced.length >= 3 && itm8 === null,
  })

  const shorter = check.data?.oldestExpiry && expiry && expiry < check.data.oldestExpiry
  const qty = Number(quantity.replace(',', '.'))

  const submit = () => {
    if (!itm8 || !expiry || !Number.isFinite(qty) || qty < 0 || quantity === '') {
      setError('Podaj artykuł, datę ważności i ilość')
      return
    }
    const legacyQty = legacy.trim() === '' ? null : Number(legacy.replace(',', '.'))
    actions.create.mutate(
      { itm8, expiryDate: expiry, quantity: qty, legacyQty },
      {
        onSuccess: (result) => {
          onOpenChange(false)
          if (result.shorterThanShelf) {
            toast.warning('Krótsza data niż na półce: wyłóż NA PRZÓD', { duration: 10_000 })
          } else {
            toast.success('Dodano partię')
          }
        },
        onError: (reason) => setError(reason instanceof ApiError ? reason.message : 'Nie udało się dodać partii'),
      },
    )
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>Nowa partia</DialogTitle>
          <DialogDescription>Towar wykładany na półkę: data ważności i ilość z dostawy.</DialogDescription>
        </DialogHeader>
        <Form
          error={error}
          onSubmit={(event) => {
            event.preventDefault()
            submit()
          }}
        >
          {itm8 === null ? (
            <div className="grid gap-2">
              <TextField
                label="Artykuł: EAN, ITM8 albo nazwa"
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                autoFocus
              />
              {results.data && (
                <ul className="max-h-56 overflow-y-auto rounded-lg border text-sm">
                  {results.data.items.length === 0 && <li className="p-2 text-muted-foreground">Nic nie znaleziono</li>}
                  {results.data.items.slice(0, 10).map((product) => (
                    <li key={product.itm8}>
                      <button
                        type="button"
                        onClick={() => setItm8(product.itm8)}
                        className="flex w-full items-center gap-2 px-2 py-1.5 text-left hover:bg-muted"
                      >
                        <span className="min-w-0 flex-1 truncate">{product.name ?? product.itm8}</span>
                        <span className="text-xs text-muted-foreground tabular-nums">{product.ean}</span>
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          ) : (
            <div className="flex items-center justify-between gap-2 rounded-lg bg-muted p-2 text-sm">
              <span className="truncate font-medium">{check.data?.name ?? itm8}</span>
              <Button type="button" size="xs" variant="ghost" onClick={() => setItm8(null)}>
                Zmień
              </Button>
            </div>
          )}
          {itm8 !== null && (
            <>
              {check.data?.oldestExpiry && (
                <p className="text-xs text-muted-foreground">
                  Na półce najstarsza data: {formatDay(check.data.oldestExpiry)} ({check.data.open.length} partii)
                </p>
              )}
              <DateField label="Data ważności" value={expiry} onChange={setExpiry} min={todayIso()} />
              {shorter && (
                <p className="flex items-center gap-2 rounded-lg bg-red-200 p-2 text-sm font-medium text-red-950 dark:bg-red-900/70 dark:text-red-50">
                  <AlertTriangleIcon aria-hidden className="size-4 shrink-0" />
                  Krótsza data niż na półce: wyłóż NA PRZÓD
                </p>
              )}
              <TextField
                label="Ilość z dostawy"
                inputMode="decimal"
                value={quantity}
                onChange={(event) => setQuantity(event.target.value)}
              />
              {check.data?.askLegacy && (
                <div className="grid gap-2">
                  <TextField
                    label="Ile starych sztuk stoi na półce?"
                    inputMode="decimal"
                    value={legacy}
                    onChange={(event) => setLegacy(event.target.value)}
                  />
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    className="justify-self-start"
                    onClick={() => setLegacy('0')}
                  >
                    0 starych
                  </Button>
                </div>
              )}
            </>
          )}
          <FormActions>
            <Button type="submit" size="xl" disabled={itm8 === null} loading={actions.create.isPending}>
              Dodaj partię
            </Button>
          </FormActions>
        </Form>
      </DialogContent>
    </Dialog>
  )
}
