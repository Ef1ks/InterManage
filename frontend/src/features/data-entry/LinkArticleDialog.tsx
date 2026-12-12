import { Link2Icon, Link2OffIcon, PlusIcon, WeightIcon, SearchIcon } from 'lucide-react'
import { useState } from 'react'

import { TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { displayCode } from '@/features/sales/nomenclature-levels'
import { ApiError } from '@/lib/api'
import type {
  CorrectionDeliveryLine,
  DataEntryCatalogArticle,
  DataEntryCatalogProduct,
  PendingArticle,
} from '@/lib/types'
import { cn } from '@/lib/utils'

import {
  lookupProducts,
  useFreeScaleCodes,
  useLinkProduct,
  useLinkSuggestions,
  usePendingArticles,
  useUnlinkProduct,
} from './api'
import { CatalogListDialog } from './CatalogListDialog'
import { bonLineSuggestions } from './correction-macro'
import type { DataEntryRow, RowLink } from './rows'
import { LoadingPanel } from '@/components/LoadingPanel'

/**
 * Wyszukiwanie w liście towarów z nazwy z faktury: początki pierwszych dwóch słów, bo kartoteka skraca nazwy
 * („SZYNKA KRUCHA” → „szy kru”). Idzie do pola Szukaj, w którym słowo trafia też w markę: dostawcy piszą markę
 * w nazwie („KABANOSY TARCZYNSKI” → „kab tar”), a rodzaj mięsa jest w kartotece tylko w marce („FILET Z KURCZAKA” →
 * „fil kur” → FILET SWIEZY KL A, marka KURCZAK). Opis kraju pochodzenia pomijany.
 */
function searchFilter(text: string) {
  return text
    .toLowerCase()
    .replace(/\bkr\.?\s*poch\b.*$/, '')
    .split(/[^\p{L}]+/u)
    .filter((word) => word.length >= 3)
    .slice(0, 2)
    .map((word) => word.slice(0, 3))
    .join(' ')
}

/** Pola wiersza, których potrzebuje okno: wiersz tabeli wprowadzania albo pozycja podglądu dostawy. */
export type LinkRow = Pick<
  DataEntryRow,
  'id' | 'link' | 'ean' | 'invoiceName' | 'name' | 'unitNet' | 'invoiceUnit' | 'known' | 'itm8' | 'before'
>

export type LinkTarget<R extends LinkRow = DataEntryRow> = {
  row: R
  sellerNip: string | null
  sellerName: string | null
}

/** Wybór oddany wywołującemu zamiast zapisu przypięcia od razu (podgląd dostawy zapisuje je po zatwierdzeniu). */
export type LinkChoice<R extends LinkRow> = {
  choose: (row: R, item: Pick<DataEntryCatalogArticle, 'itm8' | 'ean'>) => Promise<void>
  /** Opis pod tytułem okna. */
  description: string
  /**
   * Pokazuje też artykuły wprowadzone do programu sklepu, które czekają na raport kartoteki (bez ITM8: `choose`
   * dostaje pusty `itm8` i ich EAN).
   */
  pendingArticles?: boolean
  /** Artykuł, z którym pozycja jest teraz połączona (np. przez AI): okno mówi, że można go zmienić. */
  current?: string | null
  /** Nowy artykuł z EAN-em z opakowania zamiast artykułu z kartoteki. */
  newArticle?: {
    create: (row: R, ean: string) => Promise<void>
    /** EAN do podpowiedzi w polu (np. kod z faktury). */
    initialEan?: string | null
    /**
     * Kody innych pozycji (np. podglądu dostawy): przycisk „Wolny kod 24” pomija kody 24, które już wzięła inna pozycja,
     * bo serwer zna tylko kartotekę i wprowadzone artykuły.
     */
    usedEans?: (string | null)[]
  }
}

/**
 * Przypisanie pozycji bez EAN-u (np. „JABŁKO” z faktury) albo spoza kartoteki do artykułu z kartoteki: propozycje
 * podobnych nazw, a gdy żadna nie pasuje, wyszukiwanie w liście towarów. Z fakturą przypięcie jest zapamiętane dla
 * dostawcy (NIP) i kodu z kolumny EAN, więc kolejne faktury wczytują ten artykuł od razu; bez faktury dotyczy tylko
 * tabeli. Przy korekcie z wybranym bonem na górze są jego pozycje (`bonLines`): mięso ma na fakturze inny kod i nazwę.
 * Z `choice` okno nie zapisuje przypięcia, tylko oddaje wybrany artykuł.
 */
export function LinkArticleDialog<R extends LinkRow = DataEntryRow>({
  storeId,
  target,
  onClose,
  onLinked,
  onUnlinked,
  inTable,
  lastSaleDate,
  bonLines,
  choice,
}: {
  storeId: string
  target: LinkTarget<R> | null
  onClose: () => void
  onLinked: (row: R, product: DataEntryCatalogProduct, link: RowLink | null) => void
  onUnlinked: (row: R) => void
  inTable: Set<string>
  lastSaleDate: string | null
  bonLines?: CorrectionDeliveryLine[]
  choice?: LinkChoice<R>
}) {
  return (
    <Dialog open={target !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-4 p-6 sm:max-w-3xl">
        {target && (
          <LinkContent
            key={target.row.id}
            storeId={storeId}
            target={target}
            onLinked={onLinked}
            onUnlinked={onUnlinked}
            inTable={inTable}
            lastSaleDate={lastSaleDate}
            bonLines={bonLines}
            choice={choice}
          />
        )}
      </DialogContent>
    </Dialog>
  )
}

function LinkContent<R extends LinkRow>({
  storeId,
  target,
  onLinked,
  onUnlinked,
  inTable,
  lastSaleDate,
  bonLines,
  choice,
}: {
  storeId: string
  target: LinkTarget<R>
  onLinked: (row: R, product: DataEntryCatalogProduct, link: RowLink | null) => void
  onUnlinked: (row: R) => void
  inTable: Set<string>
  lastSaleDate: string | null
  bonLines?: CorrectionDeliveryLine[]
  choice?: LinkChoice<R>
}) {
  const { row, sellerNip, sellerName } = target
  // Przypięty wiersz ma już EAN artykułu; szukamy po nazwie z faktury albo przypiętym kodzie.
  const code = row.link?.code ?? row.ean
  const text = row.invoiceName ?? code
  const suggestions = useLinkSuggestions(storeId, text, sellerNip, true)
  const link = useLinkProduct(storeId)
  const unlink = useUnlinkProduct(storeId)
  const [catalogOpen, setCatalogOpen] = useState(false)
  const [pending, setPending] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)

  const pick = async (item: Pick<DataEntryCatalogArticle, 'itm8' | 'ean'>) => {
    setPending(item.itm8 || `ean:${item.ean}`)
    setError(null)
    try {
      if (choice) {
        await choice.choose(row, item)
      } else if (sellerNip) {
        const saved = await link.mutateAsync({ sellerNip, code, itm8: item.itm8 })
        onLinked(row, saved.product, { id: saved.id, code: saved.code })
      } else {
        const key = item.ean.replace(/^0+/, '')
        const product = (await lookupProducts(storeId, [item.ean])).find((found) => found.ean === key)
        if (!product) throw new Error()
        onLinked(row, product, null)
      }
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : 'Nie udało się przypisać artykułu')
      setPending(null)
    }
  }

  const removeLink = () => {
    if (!row.link) return
    setError(null)
    unlink.mutate(row.link.id, {
      onSuccess: () => onUnlinked(row),
      onError: (failure) => setError(failure instanceof ApiError ? failure.message : 'Nie udało się odpiąć'),
    })
  }

  const list = suggestions.data ?? []
  const fromBon = bonLines
    ? bonLineSuggestions(bonLines, row.invoiceName ?? row.name, row.before?.unitNet ?? row.unitNet)
    : []

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Przypisz do artykułu</DialogTitle>
        <DialogDescription>
          {choice
            ? choice.description
            : sellerNip
              ? `Przypięcie zostanie zapamiętane: kolejne faktury ${sellerName ?? 'tego dostawcy'} wczytają ten artykuł od razu.`
              : 'Bez faktury z KSeF przypisanie dotyczy tylko tej tabeli (nie zostanie zapamiętane).'}
        </DialogDescription>
      </DialogHeader>

      <div className="flex flex-wrap items-baseline justify-between gap-x-6 gap-y-1 rounded-xl border bg-muted px-4 py-3">
        <div className="min-w-0">
          <p className="text-xs text-muted-foreground">Pozycja z faktury</p>
          <p className="text-base font-semibold break-words">{row.invoiceName || row.name || code}</p>
        </div>
        <div className="text-right">
          <p className="text-xs text-muted-foreground">Cena zakupu netto z faktury</p>
          <p className="text-base font-semibold tabular-nums">
            {row.unitNet === null ? '–' : `${formatPrice(row.unitNet)} zł`}
            {row.unitNet !== null && row.invoiceUnit && (
              <span className="font-normal text-muted-foreground"> / {row.invoiceUnit}</span>
            )}
          </p>
        </div>
      </div>

      {row.link && (
        <div className="flex items-center gap-3 rounded-xl bg-sky-200 px-3.5 py-2.5 text-sm text-sky-950 dark:bg-sky-900 dark:text-sky-50">
          <Link2Icon className="size-4 shrink-0" aria-hidden />
          <span className="min-w-0 flex-1">
            Przypięte do <span className="font-medium">{row.name}</span>. Wybierz inny artykuł albo odepnij.
          </span>
          <Button variant="outline" size="sm" onClick={removeLink} loading={unlink.isPending}>
            <Link2OffIcon />
            Odepnij
          </Button>
        </div>
      )}

      {choice?.current && (
        <div className="flex items-center gap-3 rounded-xl bg-sky-200 px-3.5 py-2.5 text-sm text-sky-950 dark:bg-sky-900 dark:text-sky-50">
          <Link2Icon className="size-4 shrink-0" aria-hidden />
          <span className="min-w-0 flex-1">
            Teraz: <span className="font-medium">{choice.current}</span>. Wybierz inny artykuł
            {choice.newArticle ? ' albo dodaj nowy z EAN-em z opakowania.' : '.'}
          </span>
        </div>
      )}

      {error && <p className="text-sm text-destructive">{error}</p>}

      {choice?.pendingArticles && (
        <PendingArticles
          storeId={storeId}
          text={text}
          currentEan={row.known && !row.itm8 ? row.ean : null}
          pending={pending}
          onPick={(ean) => void pick({ itm8: '', ean })}
        />
      )}

      {fromBon.length > 0 && (
        <div className="max-h-[30svh] overflow-y-auto rounded-xl border">
          <p className="sticky top-0 bg-popover px-4 py-2 text-xs font-medium text-muted-foreground">Pozycje z bonu</p>
          <ul className="divide-y">
            {fromBon.map((line) => {
              const itm8 = line.articleItm8 ?? ''
              return (
                <li key={line.itm8} className="flex items-center gap-4 px-4 py-2">
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-medium">{line.name}</span>
                    <span className="block truncate text-xs text-muted-foreground tabular-nums">
                      {[line.brand, `EAN ${line.ean}`].filter(Boolean).join(' · ')}
                    </span>
                  </span>
                  <span className="text-right text-sm whitespace-nowrap tabular-nums">
                    {line.quantity !== null && formatQuantity(line.quantity)}
                    {line.purchasePrice !== null && ` × ${formatPrice(line.purchasePrice)} zł`}
                  </span>
                  {itm8 && <ArticleStatsButton article={{ itm8, name: line.name, ean: line.ean, brand: line.brand }} />}
                  <Button
                    size="sm"
                    className="w-22"
                    onClick={() => pick({ itm8, ean: line.articleEan ?? '' })}
                    loading={pending === itm8}
                    disabled={pending !== null && pending !== itm8}
                  >
                    Przypisz
                  </Button>
                </li>
              )
            })}
          </ul>
        </div>
      )}

      <div className="max-h-[50svh] min-h-32 overflow-y-auto rounded-xl border">
        {suggestions.isError ? (
          <p className="px-4 py-6 text-center text-sm text-destructive">Nie udało się wczytać propozycji.</p>
        ) : suggestions.isPending ? (
          <LoadingPanel className="m-3 h-24 rounded-lg" />
        ) : list.length === 0 ? (
          <p className="px-4 py-6 text-center text-sm text-muted-foreground">
            Brak podobnych artykułów. Poszukaj w liście towarów.
          </p>
        ) : (
          <ul className="divide-y">
            {list.map((item) => {
              const current = row.known && row.itm8 === item.itm8
              return (
                <li key={item.itm8} className={cn('flex items-center gap-4 px-4 py-2.5', current && 'bg-muted/60')}>
                  <span className="min-w-0 flex-1">
                    <span className="flex items-baseline gap-2">
                      <span className="truncate text-sm font-medium">{item.name}</span>
                      {item.subfamilyCode && (
                        <span
                          className="shrink-0 text-xs text-muted-foreground tabular-nums"
                          title={item.subfamilyName ?? undefined}
                        >
                          {displayCode(item.subfamilyCode)}
                        </span>
                      )}
                    </span>
                    <span className="block truncate text-xs text-muted-foreground tabular-nums">
                      {[item.brand, `EAN ${item.ean}`, item.supplier].filter(Boolean).join(' · ')}
                    </span>
                  </span>
                  <span className="text-right text-xs text-muted-foreground tabular-nums">
                    {item.purchasePrice !== null && (
                      <span className="block text-sm text-foreground" title="Cena zakupu netto z kartoteki">
                        zakup {formatPrice(item.purchasePrice)} zł
                      </span>
                    )}
                    {(item.stock !== null || item.rotation !== null) && (
                      <span className="block whitespace-nowrap">
                        {[
                          item.stock !== null && `stan ${formatQuantity(item.stock)}`,
                          item.rotation !== null && `rotacja ${formatQuantity(item.rotation)}`,
                        ]
                          .filter(Boolean)
                          .join(' · ')}
                      </span>
                    )}
                  </span>
                  {/* Za liczbami, przy przycisku stałej szerokości: ikona stoi w każdym wierszu w tym samym miejscu. */}
                  <ArticleStatsButton article={item} />
                  <Button
                    size="sm"
                    className="w-22"
                    variant={current ? 'outline' : 'default'}
                    onClick={() => pick(item)}
                    loading={pending === item.itm8}
                    disabled={current || (pending !== null && pending !== item.itm8)}
                  >
                    {current ? 'Przypięte' : 'Przypisz'}
                  </Button>
                </li>
              )
            })}
          </ul>
        )}
      </div>

      {creating && choice?.newArticle && (
        <NewArticleForm
          storeId={storeId}
          initialEan={choice.newArticle.initialEan ?? ''}
          usedEans={choice.newArticle.usedEans ?? []}
          onCancel={() => setCreating(false)}
          onSubmit={async (ean) => {
            setError(null)
            try {
              await choice.newArticle?.create(row, ean)
            } catch (failure) {
              setError(failure instanceof ApiError ? failure.message : 'Nie udało się dodać nowego artykułu')
            }
          }}
        />
      )}

      <DialogFooter>
        {choice?.newArticle && !creating && (
          <Button variant="outline" onClick={() => setCreating(true)} disabled={pending !== null}>
            <PlusIcon />
            Nowy artykuł
          </Button>
        )}
        <Button variant="outline" onClick={() => setCatalogOpen(true)}>
          <SearchIcon />
          Szukaj w liście towarów
        </Button>
      </DialogFooter>

      <CatalogListDialog
        storeId={storeId}
        open={catalogOpen}
        onOpenChange={setCatalogOpen}
        inTable={inTable}
        title="Wybierz artykuł do przypisania"
        initialQuery={searchFilter(text)}
        onPick={(item) => {
          setCatalogOpen(false)
          void pick(item)
        }}
        lastSaleDate={lastSaleDate}
      />
    </>
  )
}

/** Artykuł z kodu 24 (towar na wagę): pierwsze 6 cyfr, inaczej null. */
function scaleCode24(ean: string | null) {
  const plain = (ean ?? '').replace(/^0+/, '')
  return /^24\d{10,11}$/.test(plain) ? plain.slice(0, 6) : null
}

/**
 * EAN nowego artykułu: wpisany albo zeskanowany z opakowania (skaner kończy Enterem), a towar na wagę bez kodu
 * z opakowania dostaje wolny kod 24 (pierwszy z serwera, bez kodów innych pozycji). Sprawdzanie kodu (cyfra
 * kontrolna, czy nie ma go w kartotece, czy nie wzięła go inna pozycja) robi serwer.
 */
function NewArticleForm({
  storeId,
  initialEan,
  usedEans,
  onSubmit,
  onCancel,
}: {
  storeId: string
  initialEan: string
  usedEans: (string | null)[]
  onSubmit: (ean: string) => Promise<void>
  onCancel: () => void
}) {
  const [ean, setEan] = useState(initialEan)
  const [saving, setSaving] = useState(false)
  const [scaleError, setScaleError] = useState<string | null>(null)
  const code = ean.replace(/\s/g, '')
  const freeCodes = useFreeScaleCodes(storeId, true)
  const used = new Set(usedEans.map(scaleCode24).filter((value) => value !== null))
  const nextScaleCode = freeCodes.data?.find((free) => !used.has(free.slice(0, 6))) ?? null
  const isScale = scaleCode24(code) !== null

  const takeScaleCode = () => {
    if (nextScaleCode) {
      setEan(nextScaleCode)
      setScaleError(null)
    } else {
      setScaleError('Nie ma wolnych kodów 240001–242999')
    }
  }

  return (
    <form
      className="space-y-3 rounded-xl border px-4 py-3"
      onSubmit={(event) => {
        event.preventDefault()
        if (!/^\d{8,14}$/.test(code)) return
        setSaving(true)
        void onSubmit(code).finally(() => setSaving(false))
      }}
    >
      <div>
        <p className="text-sm font-medium">Nowy artykuł</p>
        <p className="text-sm text-muted-foreground">
          Zeskanuj albo przepisz kod kreskowy z opakowania. Towar na wagę bez kodu z opakowania (ser, wędlina z lady)
          dostaje wolny kod 24. AI zaproponuje nazwę i podrodzinę, poprawisz je w podglądzie.
        </p>
      </div>
      <div className="flex flex-wrap items-start gap-2">
        <TextField
          label={isScale ? 'Kod 24 (towar na wagę)' : 'EAN z opakowania'}
          inputMode="numeric"
          autoFocus
          autoComplete="off"
          value={ean}
          onChange={(event) => {
            setEan(event.target.value)
            setScaleError(null)
          }}
          className="min-w-56 flex-1"
        />
        <Button
          type="button"
          size="lg"
          variant="outline"
          onClick={takeScaleCode}
          loading={freeCodes.isFetching && !freeCodes.data}
          disabled={saving || freeCodes.isError}
          title="Pierwszy wolny kod 240001–242999, którego nie ma w kartotece, wśród wprowadzonych ani w tej dostawie"
        >
          <WeightIcon />
          Wolny kod 24
        </Button>
        <Button type="submit" size="lg" loading={saving} disabled={!/^\d{8,14}$/.test(code)}>
          Dodaj nowy artykuł
        </Button>
        <Button type="button" size="lg" variant="ghost" onClick={onCancel} disabled={saving}>
          Anuluj
        </Button>
      </div>
      {isScale && (
        <p className="text-sm text-muted-foreground">
          Kod 24 trzeba założyć w Mercalys z kodem PLU, żeby waga drukowała etykiety.
        </p>
      )}
      {(scaleError || freeCodes.isError) && (
        <p className="text-sm text-destructive">{scaleError ?? 'Nie udało się pobrać wolnych kodów 24'}</p>
      )}
    </form>
  )
}

/** Słowa nazwy do porównania (bez polskich znaków, od 3 liter). */
function words(text: string | null) {
  return (text ?? '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/ł/g, 'l')
    .split(/[^a-z0-9]+/)
    .filter((word) => word.length >= 3)
}

/** Ile słów nazwy z faktury zaczyna się tak samo (3 litery) jak któreś słowo artykułu: kartoteka skraca nazwy. */
function similarity(invoiceWords: string[], item: PendingArticle) {
  const own = words(`${item.name ?? ''} ${item.brand ?? ''}`).map((word) => word.slice(0, 3))
  return invoiceWords.filter((word) => own.includes(word.slice(0, 3))).length
}

/**
 * Artykuły wprowadzone do programu sklepu (plik nowych artykułów wczytany, potwierdził pracownik albo makro), których nie
 * ma jeszcze w kartotece, bo raport przyjdzie później. Najpierw podobne do nazwy z faktury, reszta po rozwinięciu.
 */
function PendingArticles({
  storeId,
  text,
  currentEan,
  pending,
  onPick,
}: {
  storeId: string
  text: string | null
  currentEan: string | null
  pending: string | null
  onPick: (ean: string) => void
}) {
  const articles = usePendingArticles(storeId, true)
  const [all, setAll] = useState(false)
  const list = articles.data ?? []
  if (list.length === 0) return null
  const invoiceWords = words(text)
  const scored = list.map((item) => ({ item, score: similarity(invoiceWords, item) })).sort((a, b) => b.score - a.score)
  const similar = scored.filter((entry) => entry.score > 0)
  const shown = all ? scored : similar

  return (
    <div className="max-h-[30svh] overflow-y-auto rounded-xl border">
      <div className="sticky top-0 flex items-center justify-between gap-3 bg-popover px-4 py-2">
        <p className="text-xs font-medium text-muted-foreground">
          Wprowadzone, czekają na raport kartoteki ({list.length})
        </p>
        {similar.length < list.length && (
          <Button variant="ghost" size="xs" onClick={() => setAll((value) => !value)}>
            {all ? 'Tylko podobne' : 'Pokaż wszystkie'}
          </Button>
        )}
      </div>
      {shown.length === 0 ? (
        <p className="px-4 pb-3 text-sm text-muted-foreground">Brak podobnych nazw.</p>
      ) : (
        <ul className="divide-y">
          {shown.map(({ item }) => {
            const current = currentEan !== null && currentEan.replace(/^0+/, '') === item.ean
            const key = `ean:${item.ean}`
            return (
              <li key={item.ean} className={cn('flex items-center gap-4 px-4 py-2.5', current && 'bg-muted/60')}>
                <span className="min-w-0 flex-1">
                  <span className="flex items-baseline gap-2">
                    <span className="truncate text-sm font-medium">{item.name ?? item.ean}</span>
                    {item.subfamilyCode && (
                      <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
                        {displayCode(item.subfamilyCode)}
                      </span>
                    )}
                  </span>
                  <span className="block truncate text-xs text-muted-foreground tabular-nums">
                    {[
                      item.brand,
                      `EAN ${item.ean}`,
                      item.supplierName,
                      item.invoiceNumber && `faktura ${item.invoiceNumber}`,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </span>
                </span>
                {item.purchasePrice !== null && (
                  <span className="text-right text-sm whitespace-nowrap tabular-nums" title="Cena zakupu netto z pliku">
                    zakup {formatPrice(item.purchasePrice)} zł
                  </span>
                )}
                <Button
                  size="sm"
                  className="w-22"
                  variant={current ? 'outline' : 'default'}
                  onClick={() => onPick(item.ean)}
                  loading={pending === key}
                  disabled={current || (pending !== null && pending !== key)}
                >
                  {current ? 'Przypięte' : 'Przypisz'}
                </Button>
              </li>
            )
          })}
        </ul>
      )}
    </div>
  )
}
