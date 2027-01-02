import { CheckCheckIcon, ChevronDownIcon, FileDownIcon, Link2Icon, PrinterIcon, WandSparklesIcon } from 'lucide-react'
import { useMemo, useState } from 'react'
import { toast } from 'sonner'

import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { Button } from '@/components/ui/button'
import { ArticleLinkDialog, type LinkStore } from '@/features/article-links/ArticleLinkDialog'
import { useCan } from '@/features/auth/api'
import { PriceLabelsButton } from '@/features/inventory/PriceLabelsDialog'
import { parseNumber } from '@/features/data-entry/grid-values'
import { formatPercent, formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { useCurrentStore } from '@/features/stores/current-store'
import { ApiError, downloadFile, printFile } from '@/lib/api'
import { marginOf } from '@/lib/margin'
import type {
  ProduceBatch,
  ProducePriceCategory,
  ProduceLine,
  ProduceOtherDelivery,
  ProduceOverview,
  StoreSummary,
} from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  producePdfPath,
  restoreProduceBatch,
  useAcceptProduceBatch,
  useChangeProducePrices,
  useProduceLinkCandidates,
  useProduceOverview,
} from './api'

const inputClass =
  'h-8 w-24 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/40 dark:bg-input/30'

const time = (value: string) => new Date(value).toLocaleTimeString('pl-PL', { hour: '2-digit', minute: '2-digit' })
const day = (value: string) => new Date(value).toLocaleDateString('pl-PL', { day: 'numeric', month: 'numeric' })

const margin = (price: number | null, line: ProduceLine) =>
  price && line.purchaseNet != null && line.vatPercent != null
    ? marginOf(price, line.vatPercent, line.purchaseNet)
    : null

/** Zakładki: warzywa na start, mięso z lady, a inne tylko gdy są (dostawca „z faktur”, np. piekarnia). */
const CATEGORIES: { category: ProducePriceCategory; label: string; empty: string }[] = [
  { category: 'VEGETABLES', label: 'Warzywa', empty: 'Brak warzyw do ustawienia cen' },
  { category: 'MEAT', label: 'Mięso', empty: 'Brak mięsa z lady do ustawienia cen' },
  { category: 'OTHER', label: 'Inne', empty: 'Brak innych artykułów do ustawienia cen' },
]

/** Różnica ceny innego sklepu względem naszej w %: dodatnia = tam drożej. */
const versus = (other: number | null, ours: number | null) => (other && ours ? (other / ours - 1) * 100 : null)

/**
 * Kontrola cen zakupów świeżych: warzywa (rejon 14) i mięso z lady (24, 46) z dostaw z bazy i z wprowadzonych faktur; każdy
 * artykuł raz, w najnowszej dostawie, z innymi dostawami pod nim. Pracownik porównuje cenę z Ceną BL albo
 * ceną z marży i z cenami w innych sklepach, wpisuje nowe ceny i „Zmień ceny” wysyła je do programu sklepu (plik zmiany
 * cen z cenówkami, a artykuły w promocji makrem ceny zwykłej).
 */
export function ProducePage() {
  const store = useCurrentStore()
  return (
    <>
      <span data-wide-page hidden />
      {!store ? (
        <>
          <PageHeader title="Kontrola cen zakupów świeżych" />
          <FullPageMessage title="Brak sklepu" description="Ceny warzyw ustala się osobno w każdym sklepie." inline />
        </>
      ) : (
        <StoreProduce key={store.id} store={store} />
      )}
    </>
  )
}

function StoreProduce({ store }: { store: StoreSummary }) {
  const overview = useProduceOverview(store.id)
  const change = useChangeProducePrices(store.id)
  const [labelsOpen, setLabelsOpen] = useState(false)
  const [prices, setPrices] = useState<Record<string, string>>({})
  const [selected, setSelected] = useState<Set<string>>(new Set())
  const [category, setCategory] = useState<ProducePriceCategory>('VEGETABLES')

  const lines = useMemo(() => overview.data?.batches.flatMap((batch) => batch.lines) ?? [], [overview.data])
  const counts = useMemo(() => {
    const result: Record<ProducePriceCategory, number> = { VEGETABLES: 0, MEAT: 0, OTHER: 0 }
    for (const line of lines) result[line.category] += 1
    return result
  }, [lines])
  const tabs = CATEGORIES.filter((item) => item.category !== 'OTHER' || counts.OTHER > 0 || category === 'OTHER')
  const tab = CATEGORIES.find((item) => item.category === category) ?? CATEGORIES[0]
  // Dostawa w zakładce tylko ze swoimi pozycjami; bez żadnej znika z zakładki.
  const shown = useMemo(
    () =>
      (overview.data?.batches ?? []).flatMap((batch) => {
        const own = batch.lines.filter((line) => line.category === category)
        return own.length === 0 ? [] : [{ batch: { ...batch, lines: own }, all: batch }]
      }),
    [overview.data, category],
  )
  const filled = lines.flatMap((line) => {
    const text = prices[line.id]
    if (!text?.trim()) return []
    return [{ line, value: parseNumber(text) }]
  })
  const invalid = filled.filter((item) => typeof item.value !== 'number' || item.value <= 0)

  const toggle = (ids: string[], on: boolean) =>
    setSelected((current) => {
      const next = new Set(current)
      for (const id of ids) {
        if (on) next.add(id)
        else next.delete(id)
      }
      return next
    })

  const setSuggested = () => {
    const chosen = lines.filter((line) => selected.has(line.id) && line.suggestedPrice != null)
    setPrices((current) => {
      const next = { ...current }
      for (const line of chosen) next[line.id] = formatPrice(line.suggestedPrice)
      return next
    })
    toast.success(`Ceny sugerowane wpisane: ${chosen.length}`)
  }

  const submit = () => {
    if (invalid.length > 0) {
      toast.error(`Popraw ceny: ${invalid.map((item) => item.line.name).join(', ')}`)
      return
    }
    const items = filled.map((item) => ({ lineId: item.line.id, price: item.value as number }))
    change.mutate(items, {
      onSuccess: (result) => {
        setPrices((current) => {
          const next = { ...current }
          for (const item of items) delete next[item.lineId]
          return next
        })
        setSelected(new Set())
        const parts = [
          result.byFile > 0 && `do programu sklepu z cenówkami: ${result.byFile}`,
          result.byMacro > 0 && `ceny zwykłe artykułów w promocji makrem: ${result.byMacro}`,
        ].filter(Boolean)
        toast.success(`Zmienione ceny: ${result.changed}`, {
          description: parts.join(' · '),
          // Zmiany z pliku są już na liście cenówek osoby, która zmieniła ceny.
          action: result.byFile > 0 ? { label: 'Utwórz cenówki', onClick: () => setLabelsOpen(true) } : undefined,
        })
        if (result.macroError) toast.error('Makro cen zwykłych nie ruszyło', { description: result.macroError })
      },
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zmienić cen'),
    })
  }

  return (
    <div className="flex flex-col gap-5">
      <PageHeader
        title="Kontrola cen zakupów świeżych"
        description="Warzywa (nomenklatura 14) i mięso z lady (24, 46) z dostaw z bazy i faktur, od razu po zapisaniu faktury. Każdy artykuł jest w tabeli raz, w najnowszej dostawie, a pod nim jego inne dostawy. Puste pole nigdzie nie idzie; zmienione pozycje znikają od razu, niezmienione 2 godziny po pierwszej zmianie ceny w dostawie, a dostawy wczytane ponad tydzień temu akceptują się same."
        actions={
          <>
            <PriceLabelsButton storeId={store.id} open={labelsOpen} onOpenChange={setLabelsOpen} size="xl" />
            <Button variant="outline" size="xl" disabled={selected.size === 0} onClick={setSuggested}>
              <WandSparklesIcon />
              Ustaw sugerowane{selected.size > 0 && ` (${selected.size})`}
            </Button>
            <Button size="xl" disabled={filled.length === 0} loading={change.isPending} onClick={submit}>
              Zmień ceny{filled.length > 0 && ` (${filled.length})`}
            </Button>
          </>
        }
      />
      {overview.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : overview.isError ? (
        <p className="text-sm text-destructive">Nie udało się wczytać Kontroli cen zakupów świeżych.</p>
      ) : overview.data.batches.length === 0 ? (
        <FullPageMessage
          title="Brak artykułów do ustawienia cen"
          description="Warzywa i mięso z lady pojawią się tu po „Wprowadź całą dostawę” w Dostawie z bazy i zaraz po zapisaniu faktury we Wprowadzaniu danych albo w Przyjęciu dostaw."
          inline
        />
      ) : (
        <>
          <div role="tablist" aria-label="Rodzaj towaru" className="-mb-1 flex flex-wrap gap-1.5">
            {tabs.map((option) => {
              const active = option.category === category
              return (
                <button
                  key={option.category}
                  type="button"
                  role="tab"
                  aria-selected={active}
                  onClick={() => setCategory(option.category)}
                  className={cn(
                    'rounded-lg border px-3 py-1.5 text-sm font-medium transition-colors duration-150 outline-none focus-visible:ring-3 focus-visible:ring-ring/50',
                    active ? 'border-foreground bg-foreground text-background' : 'bg-card hover:border-foreground/20',
                  )}
                >
                  {option.label}
                  <span className={cn('ml-1.5 tabular-nums', active ? 'text-background/70' : 'text-muted-foreground')}>
                    {counts[option.category]}
                  </span>
                </button>
              )
            })}
          </div>
          {shown.length === 0 ? (
            <FullPageMessage
              title={tab.empty}
              description="Pozostałe dostawy są w drugiej zakładce. Dostawy wczytane ponad tydzień temu akceptują się same."
              inline
            />
          ) : (
            shown.map(({ batch, all }) => (
              <BatchCard
                key={batch.id}
                storeId={store.id}
                store={{ id: store.id, number: store.number, name: store.name }}
                overview={overview.data}
                batch={batch}
                allLineIds={all.lines.map((line) => line.id)}
                prices={prices}
                onPrice={(id, text) => setPrices((current) => ({ ...current, [id]: text }))}
                selected={selected}
                onToggle={toggle}
              />
            ))
          )}
        </>
      )}
    </div>
  )
}

function BatchCard({
  storeId,
  store,
  overview,
  batch,
  allLineIds,
  prices,
  onPrice,
  selected,
  onToggle,
}: {
  storeId: string
  store: LinkStore
  overview: ProduceOverview
  /** Dostawa z pozycjami tylko z bieżącej zakładki. */
  batch: ProduceBatch
  /** Wszystkie widoczne pozycje dostawy, ze wszystkich zakładek: akceptacja obejmuje całą dostawę. */
  allLineIds: string[]
  prices: Record<string, string>
  onPrice: (id: string, text: string) => void
  selected: Set<string>
  onToggle: (ids: string[], on: boolean) => void
}) {
  const [busy, setBusy] = useState<'print' | 'pdf' | null>(null)
  const [open, setOpen] = useState(true)
  const ids = batch.lines.map((line) => line.id)
  const all = ids.length > 0 && ids.every((id) => selected.has(id))
  const base = batch.source === 'BASE'
  const accept = useAcceptProduceBatch(storeId)
  const label = `${batch.supplierName ?? 'Dostawa'} ${batch.documentNumber ?? ''}`.trim()

  const acceptAll = () => {
    if (allLineIds.some((id) => (prices[id] ?? '').trim() !== '')) {
      toast.error('W tej dostawie są wpisane nowe ceny. Zapisz je albo wyczyść pola, potem zaakceptuj dostawę.')
      return
    }
    accept.mutate(batch.id, {
      onSuccess: () =>
        toast.success(`Zaakceptowano: ${label}`, {
          description:
            allLineIds.length > ids.length
              ? 'Pozostałe pozycje zostają w obecnej cenie, także te z drugiej zakładki.'
              : 'Pozostałe pozycje zostają w obecnej cenie.',
          action: {
            label: 'Przywróć',
            onClick: () =>
              void restoreProduceBatch(storeId, batch.id).catch((error) =>
                toast.error(error instanceof ApiError ? error.message : 'Nie udało się przywrócić dostawy'),
              ),
          },
        }),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zaakceptować dostawy'),
    })
  }

  const file = async (kind: 'print' | 'pdf') => {
    setBusy(kind)
    try {
      const path = producePdfPath(storeId, batch.id)
      if (kind === 'print') await printFile(path)
      else await downloadFile(path, `kontrola-cen-${batch.documentNumber ?? batch.id}.pdf`)
    } catch {
      toast.error('Nie udało się przygotować wydruku')
    } finally {
      setBusy(null)
    }
  }

  return (
    <section className="overflow-hidden rounded-xl border bg-card transition-[opacity,translate] duration-200 ease-snappy starting:translate-y-2 starting:opacity-0 motion-reduce:starting:translate-y-0">
      <header className={cn('flex flex-wrap items-center justify-between gap-3 px-4 py-3', open && 'border-b')}>
        <button
          type="button"
          className="-mx-2 -my-1 flex items-start gap-2 rounded-lg px-2 py-1 text-left transition-[background-color,scale] duration-150 ease-snappy hover:bg-muted active:scale-[0.99]"
          aria-expanded={open}
          title={open ? 'Zwiń' : 'Rozwiń'}
          onClick={() => setOpen((value) => !value)}
        >
          <ChevronDownIcon
            className={cn('mt-1 size-4 shrink-0 transition-transform duration-200 ease-snappy', !open && '-rotate-90')}
          />
          <span className="grid gap-0.5">
            <span className="flex flex-wrap items-center gap-2 text-base font-semibold">
              <span
                className={cn(
                  'rounded-md px-2 py-0.5 text-xs font-semibold',
                  base
                    ? 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50'
                    : 'bg-violet-200 text-violet-950 dark:bg-violet-900 dark:text-violet-50',
                )}
              >
                {base ? 'Dostawa z bazy' : 'Faktura'}
              </span>
              {batch.supplierName} {batch.documentNumber}
            </span>
            <span className="text-xs text-muted-foreground">
              {batch.documentDate && `z ${day(batch.documentDate)} · `}wczytane {day(batch.createdAt)}{' '}
              {time(batch.createdAt)}
              {batch.createdBy && ` przez ${batch.createdBy}`} · zmienione {batch.changedCount} z {batch.lineCount}
              {batch.hidesUnchangedAt && ` · niezmienione znikną o ${time(batch.hidesUnchangedAt)}`}
            </span>
          </span>
        </button>
        <div className="flex flex-wrap gap-2">
          <Button
            variant="outline"
            loading={accept.isPending}
            title="Ceny są w porządku: pozostałe pozycje zostają w obecnej cenie, a dostawa znika z tabeli"
            onClick={acceptAll}
          >
            <CheckCheckIcon />
            Akceptuj dostawę
          </Button>
          <Button variant="outline" loading={busy === 'print'} onClick={() => void file('print')}>
            <PrinterIcon />
            Drukuj
          </Button>
          <Button variant="outline" loading={busy === 'pdf'} onClick={() => void file('pdf')}>
            <FileDownIcon />
            PDF
          </Button>
        </div>
      </header>
      {open && (
        <div className="overflow-x-auto">
          <table className="w-full text-sm tabular-nums">
            <thead className="bg-muted/60 text-left text-xs text-muted-foreground">
              <tr>
                <th className="w-8 px-3 py-2">
                  <input
                    type="checkbox"
                    checked={all}
                    aria-label="Zaznacz wszystkie"
                    onChange={(event) => onToggle(ids, event.target.checked)}
                  />
                </th>
                <th className="px-2 py-2 font-medium">Artykuł</th>
                <th className="px-2 py-2 text-right font-medium">Ilość</th>
                <th className="px-2 py-2 text-right font-medium">Zakup netto</th>
                <th className="px-2 py-2 text-right font-medium">VAT</th>
                <th className="px-2 py-2 text-right font-medium">Cena sprzedaży</th>
                <th className="px-2 py-2 text-right font-medium">Nowa cena</th>
                <th className="px-2 py-2 text-right font-medium">Marża</th>
                <th className="px-2 py-2 text-right font-medium">{base ? 'Cena BL' : 'Sugerowana'}</th>
                <th className="px-2 py-2 text-right font-medium">Marża</th>
                <th className="px-2 py-2 text-right font-medium">Różnica</th>
                <th className="px-2 py-2 font-medium">Inne sklepy</th>
              </tr>
            </thead>
            <tbody data-drag-select-scope>
              {batch.lines.map((line) => (
                <LineRow
                  key={line.id}
                  storeId={storeId}
                  store={store}
                  overview={overview}
                  line={line}
                  price={prices[line.id] ?? ''}
                  onPrice={(text) => onPrice(line.id, text)}
                  checked={selected.has(line.id)}
                  onCheck={(on) => onToggle([line.id], on)}
                />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  )
}

function LineRow({
  storeId,
  store,
  overview,
  line,
  price,
  onPrice,
  checked,
  onCheck,
}: {
  storeId: string
  store: LinkStore
  overview: ProduceOverview
  line: ProduceLine
  price: string
  onPrice: (text: string) => void
  checked: boolean
  onCheck: (on: boolean) => void
}) {
  const [expanded, setExpanded] = useState(false)
  const [linking, setLinking] = useState(false)
  const canLink = useCan('PRODUCE_PRICES', 'EDIT')
  const saleMargin = margin(line.salePrice, line)
  const suggestedMargin = margin(line.suggestedPrice, line)
  const priced = line.stores.filter((item) => item.salePrice != null)
  const top = priced.reduce<(typeof priced)[number] | null>(
    (best, item) => (best == null || (item.salePrice ?? 0) > (best.salePrice ?? 0) ? item : best),
    null,
  )
  const storeName = (id: string) => overview.stores.find((item) => item.id === id)
  const parsed = parseNumber(price)
  const bad = price.trim() !== '' && (typeof parsed !== 'number' || parsed <= 0)
  const newMargin = !bad && typeof parsed === 'number' ? margin(parsed, line) : null
  const shownMargin = newMargin ?? saleMargin
  // Różnica = nasza cena − sugerowana (jak w PDF): poniżej sugerowanej na czerwono, powyżej na zielono.
  const difference = line.suggestedPrice != null && line.salePrice != null ? line.salePrice - line.suggestedPrice : null
  const others = line.otherDeliveries

  return (
    <>
      <tr className={cn('border-t align-middle', checked && 'bg-muted/50')}>
        <td className="px-3 py-1.5">
          <input
            type="checkbox"
            checked={checked}
            aria-label={`Zaznacz ${line.name}`}
            onChange={(event) => onCheck(event.target.checked)}
          />
        </td>
        <td className="min-w-56 px-2 py-1.5">
          <div className="flex items-center gap-1">
            <span className="font-medium">{line.name}</span>
            {line.newArticle && (
              <span
                className="rounded-md bg-sky-300 px-1.5 py-0.5 text-xs font-semibold text-sky-950 dark:bg-sky-800 dark:text-sky-50"
                title="Nowy artykuł z tej faktury. ITM8 pojawi się po imporcie kartoteki."
              >
                nowy
              </span>
            )}
            {others.length > 0 && (
              <span
                className="rounded-md bg-muted px-1.5 py-0.5 text-xs font-medium text-muted-foreground"
                title="Ten artykuł przyszedł też w innych dostawach z ostatnich 14 dni: są pod nim"
              >
                {deliveries(others.length + 1)}
              </span>
            )}
            {line.itm8 && (
              <ArticleStatsButton article={{ itm8: line.itm8, name: line.name, ean: line.ean, brand: line.brand }} />
            )}
          </div>
          <span className="text-xs text-muted-foreground">{[line.itm8, line.ean].filter(Boolean).join(' · ')}</span>
        </td>
        <td className="px-2 py-1.5 text-right">{line.quantity != null && formatQuantity(line.quantity)}</td>
        <td className="px-2 py-1.5 text-right">{formatPrice(line.purchaseNet)}</td>
        <td className="px-2 py-1.5 text-right">{formatPercent(line.vatPercent)}</td>
        <td className="px-2 py-1.5 text-right">
          {formatPrice(line.salePrice)}
          {line.promoPrice != null && (
            <span className="mt-0.5 block">
              <span className="rounded-md bg-amber-300 px-1.5 py-0.5 text-xs font-semibold text-amber-950 dark:bg-amber-800 dark:text-amber-50">
                promocja {formatPrice(line.promoPrice)}
                {line.promoTo && ` do ${day(line.promoTo)}`}
              </span>
            </span>
          )}
        </td>
        <td className="px-2 py-1.5 text-right">
          <input
            inputMode="decimal"
            value={price}
            placeholder={line.promoPrice != null ? 'cena zwykła' : ''}
            aria-label={`Nowa cena ${line.name}`}
            aria-invalid={bad || undefined}
            onFocus={(event) => event.target.select()}
            onChange={(event) => onPrice(event.target.value)}
            className={cn(inputClass, bad && 'border-destructive ring-3 ring-destructive/20')}
          />
        </td>
        <td
          className={cn(
            'px-2 py-1.5 text-right',
            newMargin != null && 'font-semibold',
            shownMargin != null && shownMargin < 0 && 'text-destructive',
          )}
        >
          {formatPercent(shownMargin == null ? null : Math.round(shownMargin * 100) / 100)}
          {newMargin != null && saleMargin != null && (
            <span className="block text-xs font-normal text-muted-foreground">
              było {formatPercent(Math.round(saleMargin * 100) / 100)}
            </span>
          )}
        </td>
        <td className="px-2 py-1.5 text-right font-medium">{formatPrice(line.suggestedPrice)}</td>
        <td className="px-2 py-1.5 text-right">
          {formatPercent(suggestedMargin == null ? null : Math.round(suggestedMargin * 100) / 100)}
        </td>
        <td
          className={cn(
            'px-2 py-1.5 text-right',
            difference != null && difference > 0 && 'text-emerald-700 dark:text-emerald-400',
            difference != null && difference < 0 && 'text-red-700 dark:text-red-400',
          )}
        >
          {difference != null && difference !== 0 && `${difference > 0 ? '+' : ''}${formatPrice(difference)}`}
          {saleMargin != null && suggestedMargin != null && suggestedMargin !== saleMargin && (
            <span className="block text-xs">
              {saleMargin > suggestedMargin ? '+' : ''}
              {formatPercent(Math.round((saleMargin - suggestedMargin) * 100) / 100)}
            </span>
          )}
        </td>
        <td className="min-w-44 px-2 py-1.5">
          <div className="flex items-center gap-1">
            {top ? (
              <button
                type="button"
                className="flex items-center gap-1 rounded-md px-1 text-left hover:bg-muted"
                aria-expanded={expanded}
                title="Pokaż wszystkie sklepy"
                onClick={() => setExpanded((value) => !value)}
              >
                <span>
                  {storeName(top.storeId)?.number} · {formatPrice(top.salePrice)}
                  <Versus value={versus(top.salePrice, line.salePrice)} />
                </span>
                {priced.length > 1 && (
                  <ChevronDownIcon
                    className={cn('size-3.5 transition-transform duration-200 ease-snappy', expanded && 'rotate-180')}
                  />
                )}
              </button>
            ) : (
              <span className="text-xs text-muted-foreground">
                {overview.stores.length === 0 ? 'brak sklepów' : 'brak w innych sklepach'}
              </span>
            )}
            {overview.stores.length > 0 && line.itm8 && (
              <Button
                variant="ghost"
                size="icon-xs"
                title="Połącz z artykułem innego sklepu"
                aria-label={`Połącz ${line.name}`}
                onClick={() => setLinking(true)}
              >
                <Link2Icon />
              </Button>
            )}
          </div>
        </td>
      </tr>
      {others.map((other, index) => (
        <OtherDeliveryRow key={`${other.batchId}:${index}`} other={other} line={line} />
      ))}
      {expanded &&
        priced.map((item) => (
          <tr key={item.storeId} className="bg-muted/30 text-xs">
            <td />
            <td colSpan={10} className="px-2 py-1 text-right text-muted-foreground">
              {storeName(item.storeId)?.number} {storeName(item.storeId)?.name}
              {item.name && ` · ${item.name}`}
              {item.linkId && ' · połączony'}
            </td>
            <td className="px-2 py-1">
              {formatPrice(item.salePrice)}
              <Versus value={versus(item.salePrice, line.salePrice)} />
            </td>
          </tr>
        ))}
      {linking && (
        <ProduceLinkDialog
          storeId={storeId}
          store={store}
          overview={overview}
          line={line}
          canEdit={canLink}
          onClose={() => setLinking(false)}
        />
      )}
    </>
  )
}

const deliveries = (count: number) =>
  `${count} ${count % 10 >= 2 && count % 10 <= 4 && (count % 100 < 12 || count % 100 > 14) ? 'dostawy' : 'dostaw'}`

/**
 * Ten sam artykuł z innej dostawy pod pozycją: ilość i zakup w kolumnach Ilość i Zakup netto, dostawca i dokument w
 * kolumnie Artykuł, a gdy wtedy zmieniono cenę, nowa cena obok.
 */
function OtherDeliveryRow({ other, line }: { other: ProduceOtherDelivery; line: ProduceLine }) {
  const purchaseChange =
    other.purchaseNet != null && line.purchaseNet != null ? line.purchaseNet - other.purchaseNet : null
  return (
    <tr className="bg-muted/30 text-xs text-muted-foreground">
      <td />
      <td className="px-2 py-1">
        <span className="flex flex-wrap items-center gap-x-1.5">
          <span
            className={cn(
              'rounded px-1 font-semibold',
              other.source === 'BASE'
                ? 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50'
                : 'bg-violet-200 text-violet-950 dark:bg-violet-900 dark:text-violet-50',
            )}
          >
            {other.source === 'BASE' ? 'baza' : 'faktura'}
          </span>
          <span className="text-foreground">{other.supplierName ?? 'Dostawa'}</span>
          {[other.documentNumber, other.documentDate && `z ${day(other.documentDate)}`].filter(Boolean).join(' · ')}
        </span>
      </td>
      <td className="px-2 py-1 text-right">{other.quantity != null && formatQuantity(other.quantity)}</td>
      <td
        className="px-2 py-1 text-right"
        title={
          purchaseChange != null && Math.abs(purchaseChange) >= 0.005
            ? `W najnowszej dostawie zakup ${purchaseChange > 0 ? 'wyższy' : 'niższy'} o ${formatPrice(Math.abs(purchaseChange))}`
            : undefined
        }
      >
        {formatPrice(other.purchaseNet)}
      </td>
      <td colSpan={8} className="px-2 py-1">
        {other.newPrice != null && `cena zmieniona wtedy na ${formatPrice(other.newPrice)}`}
      </td>
    </tr>
  )
}

function Versus({ value }: { value: number | null }) {
  if (value == null || Math.abs(value) < 0.05) return null
  return (
    <span
      className={cn(
        'ml-1 rounded px-1 text-xs font-medium',
        value > 0
          ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50'
          : 'bg-red-200 text-red-950 dark:bg-red-900 dark:text-red-50',
      )}
      title={value > 0 ? 'Tam drożej niż u nas' : 'Tam taniej niż u nas'}
    >
      {value > 0 ? '+' : ''}
      {formatPercent(Math.round(value * 10) / 10)}
    </span>
  )
}

/**
 * Okno łączenia: każdy sklep bez połączenia z jego warzywami i mięsem jako kandydatami, także sklep, w którym artykuł
 * znalazł się po tym samym EAN-ie (sklepy mają różne towary pod tym samym kodem); połączenie ma pierwszeństwo przed EAN-em.
 */
function ProduceLinkDialog({
  storeId,
  store,
  overview,
  line,
  canEdit,
  onClose,
}: {
  storeId: string
  store: LinkStore
  overview: ProduceOverview
  line: ProduceLine
  canEdit: boolean
  onClose: () => void
}) {
  const missing = overview.stores.filter(
    (item) => !line.stores.some((price) => price.storeId === item.id && price.linkId),
  )
  const candidates = useProduceLinkCandidates(
    storeId,
    missing.map((item) => item.id),
    true,
  )
  return (
    <ArticleLinkDialog
      storeId={storeId}
      open
      onOpenChange={(open) => !open && onClose()}
      canEdit={canEdit}
      loading={candidates.isPending && missing.length > 0}
      source={{ store, item: { itm8: line.itm8 ?? '', name: line.name, brand: line.brand } }}
      linked={line.stores.flatMap((price) => {
        const other = overview.stores.find((item) => item.id === price.storeId)
        return price.linkId && other
          ? [{ store: other, item: { itm8: price.itm8, name: price.name }, linkId: price.linkId }]
          : []
      })}
      targets={missing.map((item) => {
        const matched = line.stores.find((price) => price.storeId === item.id)
        return {
          store: item,
          candidates: candidates.data?.[item.id] ?? [],
          matched: matched ? { itm8: matched.itm8, name: matched.name } : undefined,
        }
      })}
    />
  )
}
