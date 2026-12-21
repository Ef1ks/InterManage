import { ChevronRightIcon, EraserIcon, LockIcon, MinusIcon, PlusIcon, SendIcon, TagIcon } from 'lucide-react'
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent, type RefObject } from 'react'
import { useParams } from 'react-router'
import { toast } from 'sonner'

import { BackLink } from '@/components/BackLink'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { ProductPhoto } from '@/features/inventory/ProductPhoto'
import { ArticleStatsButton, useCanSeeArticleStats } from '@/features/sales/ArticleStatsButton'
import { useSalesReportsOverview } from '@/features/sales/api'
import { ArticleSalesPanel } from '@/features/sales/SalesChartDialog'
import { useCurrentStore } from '@/features/stores/current-store'
import { addDays, todayIso } from '@/lib/dates'
import { marginOf } from '@/lib/margin'
import type { MeaDocument, MeaDocumentLine, StoreSummary } from '@/lib/types'
import { cn } from '@/lib/utils'
import { useAppDispatch, useAppSelector } from '@/store'
import {
  clearMeaDraft,
  EMPTY_LINE,
  meaDraftKey,
  restoreMeaDraft,
  setMeaMultiplier,
  setMeaQuantity,
  setMeaStandQuantity,
  type MeaLineDraft,
  type MeaOrderDraft,
} from '@/store/meaOrderDraftSlice'

import { useMeaArticleSalesBlocks, useMeaDocument } from './api'
import { averagePrice, salesWeeks, type SalesWeek } from './article-sales'
import { MeaArticleDeliveries } from './MeaArticleDeliveries'
import { MeaLeafletsDialog } from './MeaLeafletsDialog'
import { isCardOnly, promoPricing } from './promo-pricing'
import { reservationClosed } from './reservation'
import { standsOf } from './stands'
import { SendToAthosDialog } from './SendToAthosDialog'
import { meaOnlinePath } from './paths'

const EMPTY_DRAFT: MeaOrderDraft = {}

const money = (value: number | null | undefined) =>
  value == null ? '' : value.toLocaleString('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })

const plain = (value: number | null | undefined, digits = 2) =>
  value == null ? '' : value.toLocaleString('pl-PL', { maximumFractionDigits: digits })

const shortDate = (iso: string | null) =>
  iso
    ? new Date(`${iso}T00:00:00`).toLocaleDateString('pl-PL', { day: '2-digit', month: '2-digit', year: 'numeric' })
    : '—'

const weekday = (iso: string) => new Date(`${iso}T00:00:00`).toLocaleDateString('pl-PL', { weekday: 'long' })

/** Sztuki w zamówionym kartonie (COLI) po mnożniku. */
const piecesPerColi = (line: MeaDocumentLine, draft: MeaLineDraft) => (line.unitsPerPack ?? 0) * draft.multiplier

/** Kartony ze wszystkich rozrzutów. */
const coliOf = (draft: MeaLineDraft) => draft.quantities.reduce((sum, value) => sum + Math.max(0, value), 0)

/** Wartość zakupu jak w eMEA: kartony × sztuk w COLI × mnożnik × cena zakupu (MEA albo CAD). */
const valueOf = (line: MeaDocumentLine, draft: MeaLineDraft, price: number | null) =>
  coliOf(draft) * piecesPerColi(line, draft) * (price ?? 0)

export function MeaDocumentPage() {
  const store = useCurrentStore()
  const { number = '' } = useParams()
  if (!store) {
    return <FullPageMessage title="Brak sklepu" description="MEA wczytuje się osobno dla każdego sklepu." inline />
  }
  return <StoreMeaDocument key={`${store.id}:${number}`} store={store} number={number} />
}

function StoreMeaDocument({ store, number }: { store: StoreSummary; number: string }) {
  const document = useMeaDocument(store.id, number)

  return (
    // Od lg strona ma wysokość okna (data-fit-page), a przewijają się tylko tabela i panel artykułu.
    <div data-wide-page data-fit-page className="flex min-h-0 flex-1 flex-col">
      <BackLink to={meaOnlinePath} className="mb-3 shrink-0">
        Moduł MEA
      </BackLink>
      {document.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" label={`Wczytuję dokument MEA ${number} z portalu…`} />
      ) : document.isError ? (
        <FullPageMessage
          title={`Nie udało się wczytać MEA ${number}`}
          description={document.error instanceof Error ? document.error.message : 'Spróbuj ponownie za chwilę.'}
          inline
          action={{ label: 'Spróbuj ponownie', onClick: () => void document.refetch() }}
        />
      ) : (
        <MeaDocumentView store={store} document={document.data} />
      )}
    </div>
  )
}

/** Pozycji w jednym zapytaniu o sprzedaż (adres zostaje krótki, wynik szybki). */
const SALES_BLOCK = 40

/**
 * Paczki pozycji (po SALES_BLOCK), które były już blisko widoku tabeli: zapas 800 px w dół i w górę, żeby sprzedaż
 * zdążyła przyjść, zanim pracownik do niej przewinie. Raz widziana paczka zostaje (jej dane są w pamięci zapytań).
 */
function useVisibleBlocks(rootRef: RefObject<HTMLElement | null>) {
  const [visibleBlocks, setVisibleBlocks] = useState<ReadonlySet<number>>(() => new Set([0]))
  const observer = useRef<IntersectionObserver | null>(null)
  // Wiersze zgłoszone przed utworzeniem obserwatora (dzieci montują się przed efektem rodzica).
  const waiting = useRef(new Set<HTMLElement>())

  useEffect(() => {
    const io = new IntersectionObserver(
      (entries) => {
        const seen = entries
          .filter((entry) => entry.isIntersecting)
          .map((entry) => Math.floor(Number((entry.target as HTMLElement).dataset.row) / SALES_BLOCK))
        if (seen.length === 0) return
        setVisibleBlocks((current) =>
          seen.every((block) => current.has(block)) ? current : new Set([...current, ...seen]),
        )
      },
      { root: rootRef.current, rootMargin: '800px 0px' },
    )
    observer.current = io
    waiting.current.forEach((element) => io.observe(element))
    waiting.current.clear()
    return () => {
      io.disconnect()
      observer.current = null
    }
  }, [rootRef])

  // Ref z porządkiem (React 19): null przychodzi tylko bez zwróconego sprzątania, więc go pomijamy.
  const observeRow = useCallback((element: HTMLElement | null) => {
    if (!element) return
    if (observer.current) observer.current.observe(element)
    else waiting.current.add(element)
    return () => {
      observer.current?.unobserve(element)
      waiting.current.delete(element)
    }
  }, [])

  return { visibleBlocks, observeRow }
}

function MeaDocumentView({ store, document }: { store: StoreSummary; document: MeaDocument }) {
  const dispatch = useAppDispatch()
  const key = meaDraftKey(store.id, document.number)
  const draft = useAppSelector((state) => state.meaOrderDraft.drafts[key] ?? EMPTY_DRAFT)
  const stands = useMemo(() => standsOf(document.lines), [document.lines])
  // Rozwinięte standy (na start zwinięte: ich towary idą za standem, więc nic się przy nich nie wpisuje).
  const [openStands, setOpenStands] = useState<Set<string>>(() => new Set())
  const toggleStand = (itm8: string) =>
    setOpenStands((current) => {
      const next = new Set(current)
      if (!next.delete(itm8)) next.add(itm8)
      return next
    })
  const [selected, setSelected] = useState<string | null>(document.lines[0]?.meaItm8 ?? null)
  const inputs = useRef(new Map<string, HTMLInputElement>())
  // Po terminie „rezerwacja do” portal nie przyjmie już ilości, więc dokument jest tylko do podglądu.
  const readOnly = reservationClosed(document.reservationTo)
  // Kolumny tylko dla rozrzutów z datą (co najmniej jedna), żeby tabela zmieściła się na 2/3 ekranu.
  const dispatchColumns = Array.from({ length: Math.max(1, document.dispatches.length) }, (_, index) => index)

  const lineDraft = (itm8: string) => draft[itm8] ?? EMPTY_LINE

  // Sprzedaż w tygodniach czwartek-środa pod każdą pozycją z artykułem z kartoteki i dni w panelu artykułu. Pozycje
  // idą paczkami po SALES_BLOCK w kolejności formularza, a paczka wczytuje się, gdy jej pozycje zbliżają się do
  // widoku tabeli (i paczka zaznaczonej pozycji, dla panelu). Gazetka ma do ~600 pozycji, a serwer przyjmuje
  // najwyżej 300 artykułów naraz.
  const rowOf = useMemo(() => new Map(document.lines.map((line, row) => [line.meaItm8, row])), [document.lines])
  const blockItm8s = useMemo(() => {
    const blocks: string[][] = []
    document.lines.forEach((line, row) => {
      const block = (blocks[Math.floor(row / SALES_BLOCK)] ??= [])
      if (line.product?.itm8 && !block.includes(line.product.itm8)) block.push(line.product.itm8)
    })
    return blocks
  }, [document.lines])
  const scrollRef = useRef<HTMLDivElement>(null)
  const { visibleBlocks, observeRow } = useVisibleBlocks(scrollRef)
  const selectedRow = selected == null ? undefined : rowOf.get(selected)
  const requestedBlocks = useMemo(() => {
    const blocks = new Set(visibleBlocks)
    if (selectedRow !== undefined) blocks.add(Math.floor(selectedRow / SALES_BLOCK))
    return [...blocks].sort((a, b) => a - b)
  }, [visibleBlocks, selectedRow])
  const salesBlocks = useMeaArticleSalesBlocks(
    store.id,
    requestedBlocks.map((block) => blockItm8s[block] ?? []),
  )
  const salesOf = (line: MeaDocumentLine) => {
    const row = rowOf.get(line.meaItm8)
    const index = row === undefined ? -1 : requestedBlocks.indexOf(Math.floor(row / SALES_BLOCK))
    return index < 0 ? undefined : salesBlocks[index]
  }
  const weeksOf = (line: MeaDocumentLine) => {
    const data = salesOf(line)?.data
    return data && line.product?.itm8 ? salesWeeks(data, line.product.itm8) : null
  }
  // Paczka jeszcze nie zamówiona (poza widokiem) też liczy się jako wczytywanie: zaraz po przewinięciu przyjdzie.
  const weeksLoadingOf = (line: MeaDocumentLine) => !!line.product?.itm8 && (salesOf(line)?.isPending ?? true)
  const [selectedWeek, setSelectedWeek] = useState<string | null>(null)
  // Kolumny tabeli; wiersz tygodni zajmuje wszystkie poza Lp. i kodem.
  const columnCount = 11 + dispatchColumns.length

  const totals = useMemo(() => {
    let coli = 0
    let value = 0
    let cadValue = 0
    let ordered = 0
    for (const line of document.lines) {
      const current = draft[line.meaItm8] ?? EMPTY_LINE
      const lineColi = coliOf(current)
      if (lineColi > 0) ordered += 1
      coli += lineColi
      value += valueOf(line, current, line.purchasePrice)
      cadValue += valueOf(line, current, line.parallelPurchasePrice || line.purchasePrice)
    }
    const difference = cadValue ? (value / cadValue - 1) * 100 : 0
    return { coli, value, cadValue, difference, ordered }
  }, [document.lines, draft])

  // Wiersze bez pola (towary standu) przeskakujemy w kierunku ruchu.
  const focusCell = (row: number, column: number, step = 1) => {
    for (let index = row; index >= 0 && index < document.lines.length; index += step) {
      const input = inputs.current.get(`${document.lines[index].meaItm8}:${column}`)
      if (input) {
        input.focus()
        input.select()
        return
      }
    }
  }

  const onCellKey = (event: KeyboardEvent<HTMLInputElement>, row: number, column: number) => {
    if (event.key === 'Enter' || event.key === 'ArrowDown') {
      event.preventDefault()
      focusCell(event.shiftKey ? row - 1 : row + 1, column, event.shiftKey ? -1 : 1)
    } else if (event.key === 'ArrowUp') {
      event.preventDefault()
      focusCell(row - 1, column, -1)
    }
  }

  const clear = () => {
    const previous = draft
    dispatch(clearMeaDraft(key))
    toast('Wyczyszczono ilości', {
      action: { label: 'Przywróć', onClick: () => dispatch(restoreMeaDraft({ key, draft: previous })) },
    })
  }

  const selectedLine = document.lines.find((line) => line.meaItm8 === selected) ?? null
  const [sendOpen, setSendOpen] = useState(false)
  const [leafletsOpen, setLeafletsOpen] = useState(false)

  return (
    <>
      <DocumentHeader
        document={document}
        totals={totals}
        onClear={totals.coli > 0 && !readOnly ? clear : undefined}
        onSend={readOnly ? undefined : () => setSendOpen(true)}
        onLeaflets={() => setLeafletsOpen(true)}
      />
      <MeaLeafletsDialog storeId={store.id} open={leafletsOpen} onOpenChange={setLeafletsOpen} />
      <SendToAthosDialog
        storeId={store.id}
        document={document}
        draft={draft}
        totals={totals}
        open={sendOpen}
        onOpenChange={setSendOpen}
      />
      {readOnly && (
        <p
          role="status"
          className="mb-4 flex shrink-0 items-center gap-2 rounded-lg bg-amber-200 px-4 py-2.5 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-50"
        >
          <LockIcon className="size-4 shrink-0" />
          Rezerwacja zakończyła się {shortDate(document.reservationTo)}. Dokument jest tylko do podglądu, ilości nie
          można już zmieniać.
        </p>
      )}

      {/* Od xl tabela na 2/3 szerokości, a statystyki zaznaczonego artykułu obok na 1/3, każde z własnym przewijaniem
          w wysokości okna, żeby pracownik wpisując ilości widział od razu stan i sprzedaż. Od lg do xl jedno pod
          drugim, też każde z własnym przewijaniem. */}
      <div className="grid min-h-0 flex-1 gap-4 lg:grid-rows-[minmax(0,3fr)_minmax(0,2fr)] xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] xl:grid-rows-1">
        <Card className="flex min-h-0 flex-col overflow-clip p-0">
          <div ref={scrollRef} className="max-h-[70dvh] min-h-0 flex-1 overflow-auto lg:max-h-none">
            <table className="w-full border-separate border-spacing-0 text-sm">
              <thead className="sticky top-0 z-10 bg-card text-xs text-muted-foreground">
                <tr className="[&>th]:border-b [&>th]:px-2 [&>th]:py-2 [&>th]:text-left [&>th]:align-bottom [&>th]:leading-tight [&>th]:font-medium [&>th]:whitespace-nowrap">
                  <th className="w-10">Lp.</th>
                  <th>
                    Kod MEA
                    <br />
                    EAN
                  </th>
                  <th className="min-w-48">
                    Nazwa
                    <br />
                    Marka
                  </th>
                  <th className="text-right!" title="Sztuk w kartonie (COLI), pod spodem kartonów na palecie">
                    Szt./COLI
                    <br />
                    COLI/paleta
                  </th>
                  <th className="text-right!">
                    VAT
                    <br />
                    DLV
                  </th>
                  <th className="text-right!">
                    Zakup netto
                    <br />
                    MEA / CAD
                  </th>
                  <th
                    className="text-right!"
                    title="Cena dla klienta z opisu gazetki (bez opisu półka MEA), pod nią cena zwykła i rabat"
                  >
                    Cena promo
                    <br />
                    zwykła · rabat
                  </th>
                  <th className="text-right!">
                    Marża %
                    <br />
                    MEA / CAD
                  </th>
                  {dispatchColumns.map((index) => (
                    <th key={index} className="text-center!">
                      R{index + 1}
                      <br />
                      <span className="font-normal tabular-nums">
                        {document.dispatches[index] ? shortDate(document.dispatches[index]).slice(0, 5) : ''}
                      </span>
                    </th>
                  ))}
                  <th className="text-right!">
                    Stan
                    <br />
                    Rotacja
                  </th>
                  <th className="text-right!">
                    Wartość
                    <br />
                    R1–R4
                  </th>
                  <th className="text-center!" title="Mnożnik sztuk w kartonie (COLI) do wartości zamówienia">
                    Mnożnik
                    <br />
                    COLI
                  </th>
                </tr>
              </thead>
              {document.lines.map((line, row) => {
                const stand = stands.standOf.get(line.meaItm8)
                if (stand && !openStands.has(stand.meaItm8)) return null
                return (
                  <MeaLineRow
                    key={line.meaItm8}
                    line={line}
                    row={row}
                    observeRow={observeRow}
                    standItems={stands.items.get(line.meaItm8)?.length ?? null}
                    standOpen={openStands.has(line.meaItm8)}
                    onToggleStand={() => toggleStand(line.meaItm8)}
                    inStand={stands.standOf.get(line.meaItm8)?.name ?? null}
                    stripe={row % 2 === 0}
                    columnCount={columnCount}
                    weeks={weeksOf(line)}
                    weeksLoading={weeksLoadingOf(line)}
                    selectedWeek={line.meaItm8 === selected ? selectedWeek : null}
                    onWeek={(week) => {
                      setSelected(line.meaItm8)
                      setSelectedWeek(week)
                    }}
                    draft={lineDraft(line.meaItm8)}
                    dispatchColumns={dispatchColumns}
                    readOnly={readOnly}
                    selected={line.meaItm8 === selected}
                    onSelect={() => setSelected(line.meaItm8)}
                    registerInput={(column, element) => {
                      const id = `${line.meaItm8}:${column}`
                      if (element) inputs.current.set(id, element)
                      else inputs.current.delete(id)
                    }}
                    onCellKey={(event, column) => onCellKey(event, row, column)}
                    onQuantity={(column, value) => {
                      // Stand (jak w eMEA): ta sama liczba kartonów każdemu jego towarowi w tym rozrzucie.
                      const items = stands.items.get(line.meaItm8)
                      dispatch(
                        items
                          ? setMeaStandQuantity({ key, itm8: line.meaItm8, items, dispatch: column, value })
                          : setMeaQuantity({ key, itm8: line.meaItm8, dispatch: column, value }),
                      )
                    }}
                    onMultiplier={(value) => dispatch(setMeaMultiplier({ key, itm8: line.meaItm8, value }))}
                  />
                )
              })}
            </table>
          </div>
        </Card>

        <aside aria-label="Statystyki artykułu" className="min-w-0 lg:min-h-0 lg:overflow-y-auto">
          {selectedLine ? (
            <ArticleDetails
              store={store}
              line={selectedLine}
              meaNumber={document.number}
              weeks={weeksOf(selectedLine)}
              weeksLoading={weeksLoadingOf(selectedLine)}
              selectedWeek={selectedWeek}
            />
          ) : (
            <Card className="px-5 py-6 text-sm text-muted-foreground">
              Kliknij pozycję, a zobaczysz stan, sprzedaż i dostawy artykułu.
            </Card>
          )}
        </aside>
      </div>
    </>
  )
}

function DocumentHeader({
  document,
  totals,
  onClear,
  onSend,
  onLeaflets,
}: {
  document: MeaDocument
  totals: { coli: number; value: number; cadValue: number; difference: number; ordered: number }
  /** Okno opisów gazetek (wgranie pliku z centrali). */
  onLeaflets: () => void
  onClear?: () => void
  /** „Wyślij do ATHOS”; bez niego (rezerwacja zamknięta) przycisku nie ma. */
  onSend?: () => void
}) {
  return (
    <Card className="mb-4 grid shrink-0 gap-4 px-5 py-4 lg:grid-cols-[auto_1fr_auto]">
      <dl className="grid grid-cols-2 gap-x-6 gap-y-1 text-sm sm:grid-cols-4 lg:grid-cols-2 xl:grid-cols-4">
        {[0, 1, 2, 3].map((index) => {
          const date = document.dispatches[index]
          return (
            <div key={index} className="flex gap-2">
              <dt className="font-semibold">R{index + 1}:</dt>
              <dd className={cn('tabular-nums', !date && 'text-muted-foreground')}>
                {date ? (
                  <>
                    {shortDate(date)}
                    <span className="block text-xs text-muted-foreground">
                      {index === 0 && document.dispatchFromPromo ? 'początek gazetki' : weekday(date)}
                    </span>
                  </>
                ) : (
                  '—'
                )}
              </dd>
            </div>
          )
        })}
      </dl>

      <div className="min-w-0">
        <h1 className="truncate text-xl font-semibold tracking-tight text-blue-700 dark:text-blue-300">
          {document.title ?? `MEA ${document.number}`}
        </h1>
        <p className="mt-1 flex flex-wrap gap-x-5 gap-y-1 text-sm">
          <span>
            Numer: <strong className="tabular-nums">{document.number}</strong>
          </span>
          <span>
            Pozycji: <strong className="tabular-nums">{document.lines.length}</strong>
            {totals.ordered > 0 && <span className="text-muted-foreground"> (zamówione {totals.ordered})</span>}
          </span>
          <span>
            Promocja:{' '}
            <strong className="tabular-nums">
              {shortDate(document.promoFrom)} – {shortDate(document.promoTo)}
            </strong>
          </span>
          <span>
            Rezerwacja do: <strong className="tabular-nums">{shortDate(document.reservationTo)}</strong>
          </span>
          {document.leaflets.length > 0 ? (
            <button
              type="button"
              onClick={onLeaflets}
              className="underline-offset-2 hover:underline"
              title="Opisy gazetek z centrali"
            >
              Opis gazetki: <strong className="tabular-nums">{document.leaflets.join(', ')}</strong>
            </button>
          ) : (
            <button
              type="button"
              onClick={onLeaflets}
              className="rounded bg-amber-200 px-1.5 font-medium text-amber-950 hover:bg-amber-300 dark:bg-amber-900/70 dark:text-amber-50"
            >
              Brak opisu gazetki · centrala jeszcze go nie dała
            </button>
          )}
        </p>
        <AthosSendNote document={document} totals={totals} />
      </div>

      <div className="flex items-start gap-4">
        <dl className="grid grid-cols-[auto_auto] gap-x-3 gap-y-0.5 text-sm">
          <dt className="text-muted-foreground">Suma COLI</dt>
          <dd className="text-right font-semibold tabular-nums">{totals.coli}</dd>
          <dt className="text-muted-foreground">Wartość</dt>
          <dd className="text-right font-semibold tabular-nums">{money(totals.value)} zł</dd>
          <dt className="text-muted-foreground">CAD</dt>
          <dd className="text-right tabular-nums">
            {money(totals.cadValue)} zł
            <span
              className={cn(
                'ml-2 text-xs',
                totals.difference < 0 ? 'text-emerald-700 dark:text-emerald-300' : 'text-muted-foreground',
              )}
            >
              {plain(totals.difference)}%
            </span>
          </dd>
        </dl>
        <div className="grid gap-2">
          {onSend && (
            <Button
              onClick={onSend}
              className="bg-orange-500 text-white hover:bg-orange-600 dark:bg-orange-600 dark:hover:bg-orange-500"
            >
              <SendIcon />
              Wyślij do ATHOS
            </Button>
          )}
          {onClear && (
            <Button variant="outline" size="sm" onClick={onClear}>
              <EraserIcon />
              Wyczyść ilości
            </Button>
          )}
        </div>
      </div>
    </Card>
  )
}

/**
 * Wysyłka z ATHOS (najnowsza z dziennika Histo.Log): kiedy, ile pozycji i COLI. Gdy w aplikacji są wpisane ilości,
 * różne liczby są na czerwono, jak w eMEA (zamówienie wysłane z ATHOS nie zgadza się z formularzem).
 */
function AthosSendNote({ document, totals }: { document: MeaDocument; totals: { coli: number; ordered: number } }) {
  const [latest, ...older] = document.athosSends
  const [order] = document.orders
  const { queued } = document
  // Plik czeka w kolejce sklepu na „Wyślij wszystkie” z komputera z dostępem do ATHOS.
  const queuedNote = queued && (
    <span className="mr-2 rounded bg-amber-200 px-1.5 py-0.5 font-medium text-amber-950 dark:bg-amber-900/70 dark:text-amber-50">
      W kolejce do ATHOS od{' '}
      {new Date(queued.queuedAt).toLocaleString('pl-PL', {
        day: '2-digit',
        month: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
      })}{' '}
      · {queued.colis} COLI
      {queued.createdBy && ` · ${queued.createdBy}`}
    </span>
  )
  // Zapisane z aplikacji, a dziennik ATHOS jeszcze nie pokazał wysyłki (albo nie jest czytany).
  const orderNote = order && (!latest || new Date(latest.sentAt) < new Date(order.savedAt)) && (
    <span className="mr-2 rounded bg-sky-200 px-1.5 py-0.5 font-medium text-sky-950 dark:bg-sky-900 dark:text-sky-50">
      Zapisano do ATHOS{' '}
      {new Date(order.savedAt).toLocaleString('pl-PL', {
        day: '2-digit',
        month: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
      })}{' '}
      · {order.colis} COLI
      {order.createdBy && ` · ${order.createdBy}`}
    </span>
  )
  if (!latest) {
    return (
      <p className="mt-1 text-sm text-muted-foreground">
        {queuedNote}
        {orderNote || (!queuedNote && 'Nie wysłano jeszcze do ATHOS.')}
      </p>
    )
  }
  const compare = totals.coli > 0
  const mismatch = (sent: number, entered: number) =>
    compare && sent !== entered ? 'font-semibold text-red-700 dark:text-red-300' : 'font-semibold'
  const sentAt = new Date(latest.sentAt).toLocaleString('pl-PL', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
  return (
    <p className="mt-1 text-sm">
      {queuedNote}
      {orderNote}
      <span className="rounded bg-emerald-200 px-1.5 py-0.5 font-medium text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50">
        Wysłano z ATHOS {sentAt}
      </span>{' '}
      <span className={mismatch(latest.positions, totals.ordered)}>{latest.positions} poz.</span> ·{' '}
      <span className={mismatch(latest.colis, totals.coli)}>{latest.colis} COLI</span>
      {older.length > 0 && <span className="text-muted-foreground"> · wcześniej wysyłane {older.length}×</span>}
    </p>
  )
}

function MeaLineRow({
  line,
  row,
  observeRow,
  standItems,
  standOpen,
  onToggleStand,
  inStand,
  stripe,
  columnCount,
  weeks,
  weeksLoading,
  selectedWeek,
  onWeek,
  draft,
  dispatchColumns,
  readOnly,
  selected,
  onSelect,
  registerInput,
  onCellKey,
  onQuantity,
  onMultiplier,
}: {
  line: MeaDocumentLine
  /** Numer pozycji w formularzu (od 0); po nim strona wie, którą paczkę sprzedaży wczytać. */
  row: number
  /** Obserwuje pozycję: zbliżenie do widoku wczytuje sprzedaż jej paczki. */
  observeRow: (element: HTMLElement | null) => (() => void) | undefined
  /** Pozycja jest standem z tyloma towarami (null = nie stand). */
  standItems: number | null
  /** Towary standu są widoczne. */
  standOpen: boolean
  onToggleStand: () => void
  /** Nazwa standu, do którego należy towar (null = poza standem). */
  inStand: string | null
  /** Co druga pozycja na tle; pozycja ma dwa wiersze tabeli (dane i tygodnie), więc `odd:` tu nie działa. */
  stripe: boolean
  columnCount: number
  /** Tygodnie czwartek-środa; null = artykułu nie ma w kartotece albo sprzedaż się wczytuje. */
  weeks: SalesWeek[] | null
  weeksLoading: boolean
  selectedWeek: string | null
  onWeek: (from: string) => void
  draft: MeaLineDraft
  dispatchColumns: number[]
  /** Rezerwacja zamknięta: ilości i mnożnik tylko jako tekst. */
  readOnly: boolean
  selected: boolean
  onSelect: () => void
  registerInput: (column: number, element: HTMLInputElement | null) => void
  onCellKey: (event: KeyboardEvent<HTMLInputElement>, column: number) => void
  onQuantity: (column: number, value: number) => void
  onMultiplier: (value: number) => void
}) {
  const coli = coliOf(draft)
  const value = valueOf(line, draft, line.purchasePrice)
  const product = line.product

  const withWeeks = weeks != null || weeksLoading
  // Oba wiersze pozycji mają wspólne tło i znacznik zaznaczenia przy lewej krawędzi.
  const rowTone = cn(
    'cursor-default',
    coli > 0 ? 'bg-emerald-200/70 dark:bg-emerald-900/50' : cn(stripe && 'bg-muted/40', 'group-hover:bg-accent/60'),
    selected && '[&>td:first-child]:shadow-[inset_3px_0_0_var(--color-blue-500)]',
  )

  return (
    <tbody ref={observeRow} data-row={row} className="group">
      <tr
        onClick={onSelect}
        className={cn(
          'align-top [&>td]:px-2',
          withWeeks ? '[&>td]:pt-1.5 [&>td]:pb-1' : '[&>td]:border-b [&>td]:py-1.5',
          rowTone,
        )}
      >
        <td className="tabular-nums text-muted-foreground">{line.lp}</td>
        <td className="tabular-nums">
          {line.meaItm8}
          <span className="block text-xs text-muted-foreground">{line.ean}</span>
          {line.parallelItm8 && <span className="block text-xs text-muted-foreground">CAD {line.parallelItm8}</span>}
        </td>
        <td>
          <span className="flex items-start gap-1">
            <span className="min-w-0">
              <span className="block font-medium">{line.name}</span>
              <span className="block text-xs text-muted-foreground">{line.brand}</span>
              {standItems !== null && (
                <button
                  type="button"
                  aria-expanded={standOpen}
                  onClick={(event) => {
                    event.stopPropagation()
                    onToggleStand()
                  }}
                  className="mt-0.5 inline-flex items-center gap-1 rounded text-xs font-medium text-violet-800 hover:underline dark:text-violet-200"
                >
                  <ChevronRightIcon
                    aria-hidden
                    className={cn('size-3.5 transition-transform duration-150', standOpen && 'rotate-90')}
                  />
                  {standOpen ? 'Zwiń' : 'Pokaż'} {standItems} towarów standu (tyle samo kartonów co stand)
                </button>
              )}
              {inStand && (
                <span className="mt-0.5 block text-xs text-violet-800 dark:text-violet-200">
                  w standzie {inStand}: kartony ze standu
                </span>
              )}
              {line.note && (
                <span className="mt-0.5 block text-xs text-amber-800 dark:text-amber-200">{line.note}</span>
              )}
              <PromoBadges line={line} />
            </span>
            {product?.itm8 && (
              <ArticleStatsButton
                skipTab
                article={{ itm8: product.itm8, name: product.name, ean: product.catalogEan, brand: product.brand }}
              />
            )}
          </span>
        </td>
        <td className="text-right tabular-nums">
          {line.unitsPerPack}
          <span className="block text-muted-foreground">{line.packsPerPallet}</span>
        </td>
        <td className="text-right tabular-nums">
          {line.vatPercent != null ? `${line.vatPercent}%` : ''}
          <span className="block text-muted-foreground">{line.guaranteedDays}</span>
        </td>
        <PurchasePriceCell line={line} />
        <PromoPriceCell line={line} />
        <td className="text-right tabular-nums">
          {money(line.margin)}
          <span className="block text-muted-foreground">{line.parallelMargin ? money(line.parallelMargin) : ''}</span>
        </td>
        {dispatchColumns.map((column) => (
          <td key={column} className="text-center">
            {readOnly ? (
              <span className="font-semibold tabular-nums">{draft.quantities[column] || '—'}</span>
            ) : inStand ? (
              // Towar standu: kartony tylko ze standu (zmienia się je przy standzie).
              <span
                className="font-semibold text-violet-800 tabular-nums dark:text-violet-200"
                title={`Kartony ze standu ${inStand}: zmień je przy standzie`}
              >
                {draft.quantities[column] || '—'}
              </span>
            ) : (
              <QuantityStepper
                label={`R${column + 1} ${line.name ?? line.meaItm8}`}
                value={draft.quantities[column] ?? 0}
                inputRef={(element) => registerInput(column, element)}
                onKeyDown={(event) => onCellKey(event, column)}
                onChange={(next) => onQuantity(column, next)}
                onFocus={onSelect}
              />
            )}
            {line.unitsPerPack != null && (
              <span className="mt-0.5 block text-xs text-muted-foreground tabular-nums">
                po {piecesPerColi(line, draft)} szt.
              </span>
            )}
          </td>
        ))}
        <td className="text-right tabular-nums">
          {product ? (
            <>
              <span className={cn(product.stock != null && product.stock < 0 && 'text-red-700 dark:text-red-300')}>
                {plain(product.stock, 3)}
              </span>
              <span className="block text-muted-foreground">{plain(product.rotation)}</span>
            </>
          ) : (
            <span className="text-xs text-muted-foreground">brak w kartotece</span>
          )}
        </td>
        <td className="min-w-20 text-right font-medium tabular-nums">
          {money(value)}
          {/* Krótko i w stałej szerokości kolumny, żeby wpisanie COLI nie przesuwało tabeli. */}
          {coli > 0 && (
            <span className="block text-xs font-normal whitespace-nowrap text-muted-foreground">
              {coli * piecesPerColi(line, draft)} szt.
            </span>
          )}
        </td>
        <td className="text-center">
          {readOnly ? (
            <span className="tabular-nums">{String(draft.multiplier).replace('.', ',')}</span>
          ) : (
            <input
              aria-label={`Mnożnik ${line.name ?? line.meaItm8}`}
              inputMode="decimal"
              defaultValue={draft.multiplier === 1 ? '1' : String(draft.multiplier).replace('.', ',')}
              key={draft.multiplier}
              onFocus={(event) => {
                onSelect()
                event.target.select()
              }}
              onBlur={(event) => {
                const parsed = Number(event.target.value.replace(',', '.'))
                onMultiplier(Number.isFinite(parsed) && parsed > 0 ? parsed : 1)
              }}
              className="h-8 w-14 rounded-md border border-input bg-background px-2 text-right tabular-nums dark:bg-input/30"
            />
          )}
        </td>
      </tr>
      {withWeeks && (
        <tr onClick={onSelect} className={cn('[&>td]:border-b [&>td]:px-2 [&>td]:pb-1.5', rowTone)}>
          <td colSpan={2} />
          <td colSpan={columnCount - 2}>
            <WeeksStrip weeks={weeks} selectedWeek={selected ? selectedWeek : null} onWeek={onWeek} />
          </td>
        </tr>
      )}
    </tbody>
  )
}

const dayMonth = (iso: string) => `${iso.slice(8, 10)}.${iso.slice(5, 7)}`

const weekRange = (week: SalesWeek) => `${dayMonth(week.from)}–${dayMonth(week.to)}`

const promoTone =
  'border-orange-400 bg-orange-200 text-orange-950 dark:border-orange-700 dark:bg-orange-900/70 dark:text-orange-50'

/**
 * Sprzedaż artykułu w tygodniach czwartek-środa pod pozycją, od najstarszego; tydzień z promocją (lista, kasa,
 * gazetka, MEA albo cena niższa o ponad 15%) na pomarańczowo. Klik pokazuje dni tygodnia w panelu artykułu.
 */
function WeeksStrip({
  weeks,
  selectedWeek,
  onWeek,
}: {
  weeks: SalesWeek[] | null
  selectedWeek: string | null
  onWeek: (from: string) => void
}) {
  if (!weeks) {
    return <span className="loading-shimmer block h-9 w-full max-w-xl rounded-md" aria-label="Wczytuję sprzedaż" />
  }
  return (
    <span className="flex flex-wrap items-center gap-1">
      <span className="mr-1 text-[0.6875rem] leading-tight text-muted-foreground">
        Sprzedaż
        <br />
        czw.–śr.
      </span>
      {weeks.map((week) => {
        const promo = week.promos.length > 0
        const average = averagePrice(week.gross, week.quantity)
        return (
          <button
            key={week.from}
            type="button"
            tabIndex={-1}
            onClick={(event) => {
              event.stopPropagation()
              onWeek(week.from)
            }}
            title={[
              `${weekRange(week)}${week.partial ? ' (tydzień w toku)' : ''}`,
              `Ilość: ${plain(week.quantity, 3) || '0'}`,
              `Sprzedaż brutto: ${money(week.gross)} zł`,
              average != null && `Średnia cena brutto: ${money(average)} zł`,
              promo && `Promocja: ${week.promos.join(', ')}`,
            ]
              .filter(Boolean)
              .join('\n')}
            className={cn(
              'flex min-w-15 flex-col items-center rounded-md border px-1.5 py-0.5 leading-tight tabular-nums hover:brightness-95',
              promo ? promoTone : 'bg-background dark:bg-input/30',
              week.partial && 'border-dashed',
              selectedWeek === week.from && 'ring-2 ring-blue-500',
            )}
          >
            <span className="text-[0.625rem] opacity-75">{weekRange(week)}</span>
            <span className="flex items-center gap-0.5 font-semibold">
              {promo && <TagIcon className="size-3" aria-label="promocja" />}
              {plain(week.quantity, 3) || '0'}
            </span>
          </button>
        )
      })}
    </span>
  )
}

const weekdayShort = (iso: string) => new Date(`${iso}T00:00:00`).toLocaleDateString('pl-PL', { weekday: 'short' })

/**
 * Sprzedaż dzienna artykułu: tygodnie czwartek-środa od najnowszego, każdy z sumą (ilość, średnia cena brutto,
 * sprzedaż brutto) i dniami pod spodem, na dole suma całego okresu. Tydzień kliknięty pod pozycją jest podświetlony.
 */
function DailySales({
  weeks,
  loading,
  selectedWeek,
  bare = false,
}: {
  weeks: SalesWeek[] | null
  loading: boolean
  selectedWeek: string | null
  /** Wewnątrz karty artykułu: bez własnej karty. */
  bare?: boolean
}) {
  const sections = useRef(new Map<string, HTMLTableSectionElement>())
  useEffect(() => {
    if (selectedWeek) sections.current.get(selectedWeek)?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  }, [selectedWeek])

  if (!weeks) {
    return loading ? <LoadingPanel className="h-72 rounded-xl" /> : null
  }
  const quantity = weeks.reduce((sum, week) => sum + week.quantity, 0)
  const gross = weeks.reduce((sum, week) => sum + week.gross, 0)
  const cell = '[&>td]:px-2 [&>td]:py-1 [&>td]:text-right [&>td:first-child]:text-left'

  const Wrapper = bare ? 'section' : Card
  return (
    <Wrapper className={bare ? 'grid gap-3 text-sm' : 'gap-3 px-5 py-4 text-sm'}>
      <div className="flex items-baseline justify-between gap-3">
        <h2 className="font-semibold">Sprzedaż dzienna</h2>
        <span className="text-xs text-muted-foreground">
          {weeks.length} tyg. czw.–śr. · <TagIcon className="inline size-3 text-orange-600" /> promocja
        </span>
      </div>
      <div className="max-h-[26rem] overflow-auto rounded-md border">
        <table className="w-full border-separate border-spacing-0 tabular-nums">
          <thead className="sticky top-0 z-10 bg-card text-xs text-muted-foreground">
            <tr className="[&>th]:border-b [&>th]:px-2 [&>th]:py-1.5 [&>th]:text-right [&>th]:font-medium [&>th:first-child]:text-left">
              <th>Dzień</th>
              <th>Ilość</th>
              <th>Śr. cena brutto</th>
              <th>Sprzedaż brutto</th>
            </tr>
          </thead>
          {[...weeks].reverse().map((week) => {
            const promo = week.promos.length > 0
            return (
              <tbody
                key={week.from}
                ref={(element) => {
                  if (element) sections.current.set(week.from, element)
                  else sections.current.delete(week.from)
                }}
              >
                <tr
                  className={cn(
                    cell,
                    'font-semibold [&>td]:border-b',
                    selectedWeek === week.from ? 'bg-blue-200 dark:bg-blue-900/70' : promo ? promoTone : 'bg-muted',
                  )}
                  title={promo ? `Promocja: ${week.promos.join(', ')}` : undefined}
                >
                  <td className="whitespace-nowrap">
                    {promo && <TagIcon className="mr-1 inline size-3.5" aria-label="promocja" />}
                    {weekRange(week)}
                    {week.partial && <span className="ml-1 text-xs font-normal">w toku</span>}
                  </td>
                  <td>{plain(week.quantity, 3) || '0'}</td>
                  <td>{money(averagePrice(week.gross, week.quantity))}</td>
                  <td>{money(week.gross)}</td>
                </tr>
                {[...week.days].reverse().map((day) => (
                  <tr key={day.date} className={cn(cell, '[&>td]:border-b [&>td]:border-border/50')}>
                    <td
                      className={cn(
                        'whitespace-nowrap',
                        day.promos.length > 0 && 'font-medium text-orange-700 dark:text-orange-300',
                      )}
                      title={day.promos.length > 0 ? `Promocja: ${day.promos.join(', ')}` : undefined}
                    >
                      {/* Stałe kolumny: dzień tygodnia („niedz.” najdłuższy), data i miejsce na znak promocji. */}
                      <span className="inline-grid grid-cols-[3.25rem_auto_0.75rem] items-center gap-x-1.5">
                        <span className="text-muted-foreground">{weekdayShort(day.date)}</span>
                        <span>{dayMonth(day.date)}</span>
                        {day.promos.length > 0 ? <TagIcon className="size-3" aria-label="promocja" /> : <span />}
                      </span>
                    </td>
                    {day.quantity == null ? (
                      <td colSpan={3} className="text-xs text-muted-foreground">
                        brak danych
                      </td>
                    ) : (
                      <>
                        <td className={cn(!day.quantity && 'text-muted-foreground')}>
                          {plain(day.quantity, 3) || '0'}
                        </td>
                        <td>{money(averagePrice(day.gross, day.quantity))}</td>
                        <td className={cn(!day.gross && 'text-muted-foreground')}>{money(day.gross)}</td>
                      </>
                    )}
                  </tr>
                ))}
              </tbody>
            )
          })}
          <tfoot className="sticky bottom-0 bg-card font-semibold">
            <tr className={cn(cell, '[&>td]:border-t')}>
              <td>Razem</td>
              <td>{plain(quantity, 3) || '0'}</td>
              <td>{money(averagePrice(gross, quantity))}</td>
              <td>{money(gross)}</td>
            </tr>
          </tfoot>
        </table>
      </div>
    </Wrapper>
  )
}

/** Ile oznaczeń z FORMA PROMOCJI pokazujemy w wierszu; resztę w podpowiedzi i w panelu artykułu. */
const VISIBLE_MARKS = 2

/**
 * Plakietki z opisu gazetki pod nazwą: mechanizm megapromocji, limit na klienta, rabat tylko z kartą i pierwsze
 * oznaczenia z FORMA PROMOCJI (całość w podpowiedzi i w panelu artykułu).
 */
function PromoBadges({ line }: { line: MeaDocumentLine }) {
  const leaflet = line.leaflet
  if (!leaflet) return null
  const { mechanism } = promoPricing(line)
  const card = leaflet.promoForm.some(isCardOnly)
  const marks = leaflet.promoForm.filter((mark) => !isCardOnly(mark))
  const hidden = marks.length - VISIBLE_MARKS
  return (
    <span className="mt-1 flex flex-wrap gap-1 text-[0.6875rem] leading-4" title={leaflet.promoForm.join('\n')}>
      {mechanism && (
        <span className="rounded bg-violet-200 px-1.5 font-semibold text-violet-950 dark:bg-violet-900 dark:text-violet-50">
          {mechanism}
        </span>
      )}
      {leaflet.clientLimit != null && (
        <span className="rounded bg-red-200 px-1.5 font-semibold text-red-950 dark:bg-red-900 dark:text-red-50">
          limit {leaflet.clientLimit} szt.
        </span>
      )}
      {card && (
        <span className="rounded bg-sky-200 px-1.5 font-medium text-sky-950 dark:bg-sky-900 dark:text-sky-50">
          z kartą / aplikacją
        </span>
      )}
      {marks.slice(0, VISIBLE_MARKS).map((mark) => (
        <span key={mark} className="max-w-56 truncate rounded bg-muted px-1.5 text-muted-foreground">
          {mark}
        </span>
      ))}
      {hidden > 0 && <span className="px-0.5 text-muted-foreground">+{hidden}</span>}
    </span>
  )
}

/**
 * Zakup netto MEA nad zakupem CAD i obniżka MEA względem CAD w %, jak rabat przy cenie promocyjnej. Różnica, która po
 * zaokrągleniu daje 0%, nie jest pokazywana.
 */
function PurchasePriceCell({ line }: { line: MeaDocumentLine }) {
  const mea = line.purchasePrice
  const cad = line.parallelPurchasePrice
  const percent = mea != null && cad ? (1 - mea / cad) * 100 : null
  const rounded = percent != null ? Math.round(Math.abs(percent)) : 0
  const lower = percent != null && percent > 0
  return (
    <td
      className="text-right tabular-nums"
      title={rounded > 0 ? `Zakup MEA ${lower ? 'niższy' : 'wyższy'} od zakupu CAD o ${rounded}%` : undefined}
    >
      {money(mea)}
      <span className="block whitespace-nowrap text-muted-foreground">
        {cad ? money(cad) : ''}
        {rounded > 0 && (
          <span
            className={cn(
              'ml-1.5 rounded px-1 text-xs font-semibold',
              lower
                ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50'
                : 'bg-red-200 text-red-950 dark:bg-red-900 dark:text-red-50',
            )}
          >
            {lower ? '−' : '+'}
            {rounded}%
          </span>
        )}
      </span>
    </td>
  )
}

/** Cena promocyjna (dla klienta) nad ceną zwykłą i rabat w %; przy megapromocji cena sztuki przy pełnej promocji. */
function PromoPriceCell({ line }: { line: MeaDocumentLine }) {
  const pricing = promoPricing(line)
  const showPerUnit = pricing.perUnit != null && pricing.perUnit.toFixed(2) !== pricing.promo?.toFixed(2)
  return (
    <td
      className="text-right tabular-nums"
      title={[
        line.leaflet ? 'Cena dla klienta z opisu gazetki' : 'Półka MEA z formularza (brak opisu gazetki)',
        pricing.standardSource && `Cena zwykła: ${pricing.standardSource}`,
        showPerUnit && `Sztuka przy pełnej promocji: ${money(pricing.perUnit)} zł`,
      ]
        .filter(Boolean)
        .join('\n')}
    >
      <span className="font-semibold text-orange-700 dark:text-orange-300">
        {pricing.promo != null ? money(pricing.promo) : showPerUnit ? '' : '—'}
      </span>
      {showPerUnit && (
        <span className="block text-xs text-orange-700 dark:text-orange-300">{money(pricing.perUnit)}/szt.</span>
      )}
      <span className="block whitespace-nowrap text-muted-foreground">
        {pricing.standard != null && <span className="line-through">{money(pricing.standard)}</span>}
        {pricing.percent != null && Math.round(Math.abs(pricing.percent)) > 0 && (
          <span
            className={cn(
              'ml-1.5 rounded px-1 text-xs font-semibold no-underline',
              pricing.percent > 0
                ? 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900 dark:text-emerald-50'
                : 'bg-red-200 text-red-950 dark:bg-red-900 dark:text-red-50',
            )}
          >
            {pricing.percent > 0 ? '−' : '+'}
            {Math.abs(pricing.percent).toLocaleString('pl-PL', { maximumFractionDigits: 0 })}%
          </span>
        )}
      </span>
    </td>
  )
}

/** Opis pozycji z gazetki w panelu artykułu: wszystkie oznaczenia, mechanizm, ceny, limit, dostawa, okres. */
function LeafletDetails({ line }: { line: MeaDocumentLine }) {
  const leaflet = line.leaflet
  const pricing = promoPricing(line)
  if (!leaflet) {
    return (
      <Card className="px-5 py-4 text-sm text-muted-foreground">
        Tej pozycji nie ma w żadnym wgranym opisie gazetki, więc nie znamy formy promocji ani ceny dla klienta.
      </Card>
    )
  }
  return (
    <Card className="gap-3 px-5 py-4 text-sm">
      <div className="flex items-baseline justify-between gap-3">
        <h2 className="font-semibold">Promocja w gazetce {`${leaflet.week}/${leaflet.year}`}</h2>
        {leaflet.section && <span className="text-xs text-muted-foreground">{leaflet.section}</span>}
      </div>
      <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
        <span className="text-2xl font-semibold text-orange-700 tabular-nums dark:text-orange-300">
          {pricing.promo != null ? `${money(pricing.promo)} zł` : '—'}
        </span>
        {pricing.standard != null && (
          <span className="text-muted-foreground tabular-nums">
            zwykła <span className="line-through">{money(pricing.standard)} zł</span>
          </span>
        )}
        {pricing.percent != null && Math.abs(pricing.percent) >= 0.05 && (
          <span className="rounded bg-emerald-200 px-1.5 font-semibold text-emerald-950 tabular-nums dark:bg-emerald-900 dark:text-emerald-50">
            {pricing.percent > 0 ? '−' : '+'}
            {Math.abs(pricing.percent).toLocaleString('pl-PL', { maximumFractionDigits: 1 })}%
          </span>
        )}
      </div>
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 tabular-nums">
        {(leaflet.megaKind || pricing.mechanism) && (
          <>
            <dt className="text-muted-foreground">Mechanizm</dt>
            <dd>
              {pricing.mechanism ?? leaflet.megaKind}
              {pricing.perUnit != null && pricing.perUnit.toFixed(2) !== pricing.promo?.toFixed(2) && (
                <span className="text-muted-foreground"> · sztuka {money(pricing.perUnit)} zł</span>
              )}
            </dd>
          </>
        )}
        <dt className="text-muted-foreground">Limit</dt>
        <dd>{leaflet.clientLimit != null ? `${leaflet.clientLimit} szt. na klienta` : 'bez limitu'}</dd>
        <dt className="text-muted-foreground">Cena cesji</dt>
        <dd>{leaflet.purchasePrice != null ? `${money(leaflet.purchasePrice)} zł netto` : '—'}</dd>
        <dt className="text-muted-foreground">Okres</dt>
        <dd>
          {shortDate(leaflet.dateFrom)} – {shortDate(leaflet.dateTo)}
        </dd>
        <dt className="text-muted-foreground">Dostawa</dt>
        <dd>{leaflet.deliveryForm ?? '—'}</dd>
        {pricing.standardSource && (
          <>
            <dt className="text-muted-foreground">Cena zwykła z</dt>
            <dd className="text-muted-foreground">{pricing.standardSource}</dd>
          </>
        )}
      </dl>
      {leaflet.promoForm.length > 0 && (
        <ul className="grid gap-1">
          {leaflet.promoForm.map((mark) => (
            <li
              key={mark}
              className={cn(
                'rounded px-2 py-1',
                isCardOnly(mark)
                  ? 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50'
                  : /uwaga|błęd/i.test(mark)
                    ? 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-50'
                    : 'bg-muted',
              )}
            >
              {mark}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

/** Pole ilości kartonów z przyciskami − / + jak w eMEA. */
function QuantityStepper({
  label,
  value,
  inputRef,
  onKeyDown,
  onChange,
  onFocus,
}: {
  label: string
  value: number
  inputRef: (element: HTMLInputElement | null) => void
  onKeyDown: (event: KeyboardEvent<HTMLInputElement>) => void
  onChange: (value: number) => void
  onFocus: () => void
}) {
  return (
    <span className="inline-flex items-center gap-0.5">
      <button
        type="button"
        tabIndex={-1}
        aria-label={`Mniej: ${label}`}
        disabled={value <= 0}
        onClick={(event) => {
          event.stopPropagation()
          onChange(value - 1)
        }}
        className="grid size-7 place-items-center rounded-md border bg-background hover:bg-accent disabled:opacity-40 dark:bg-input/30"
      >
        <MinusIcon className="size-3.5" />
      </button>
      <input
        ref={inputRef}
        aria-label={label}
        inputMode="numeric"
        value={value === 0 ? '' : String(value)}
        placeholder="0"
        onFocus={(event) => {
          onFocus()
          event.target.select()
        }}
        onKeyDown={onKeyDown}
        onChange={(event) => {
          const digits = event.target.value.replace(/\D/g, '')
          onChange(digits === '' ? 0 : Number(digits))
        }}
        className="h-8 w-12 rounded-md border border-input bg-background text-center font-semibold tabular-nums placeholder:font-normal placeholder:text-muted-foreground dark:bg-input/30"
      />
      <button
        type="button"
        tabIndex={-1}
        aria-label={`Więcej: ${label}`}
        onClick={(event) => {
          event.stopPropagation()
          onChange(value + 1)
        }}
        className="grid size-7 place-items-center rounded-md border bg-background hover:bg-accent dark:bg-input/30"
      >
        <PlusIcon className="size-3.5" />
      </button>
    </span>
  )
}

/** Dolny panel jak w eMEA: artykuł z kartoteki sklepu dla zaznaczonej pozycji i jego sprzedaż. */
function ArticleDetails({
  store,
  line,
  meaNumber,
  weeks,
  weeksLoading,
  selectedWeek,
}: {
  store: StoreSummary
  line: MeaDocumentLine
  meaNumber: string
  weeks: SalesWeek[] | null
  weeksLoading: boolean
  selectedWeek: string | null
}) {
  const canSeeStats = useCanSeeArticleStats()
  const overview = useSalesReportsOverview(store.id, canSeeStats)
  const yesterday = addDays(todayIso(), -1)
  const savedUntil = overview.data?.lastSaleDate ?? null
  const lastSaleDate = savedUntil && savedUntil < yesterday ? savedUntil : yesterday
  const product = line.product
  const vat = product?.catalogVat ?? product?.vatPercent ?? line.vatPercent
  const margin =
    product?.salePrice && product.purchasePrice != null && vat != null
      ? marginOf(product.salePrice, vat, product.purchasePrice)
      : null
  // Karta artykułu ma nazwę, kody, ceny, marżę, VAT, stan i rotację; bez niej te dane pokazuje krótka karta.
  const withArticleCard = canSeeStats && !!product?.itm8

  return (
    <div className="grid gap-4">
      <Card className="flex-row items-center gap-4 px-5 py-4 text-sm">
        <ProductPhoto storeId={store.id} ean={line.ean} itm8={product?.itm8} name={line.name ?? product?.name ?? ''} />
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{line.name}</p>
          <p className="tabular-nums text-muted-foreground">
            EAN {line.ean ?? '—'} · ITM8 MEA {line.meaItm8}
          </p>
          <p className="mt-1 text-xs text-muted-foreground">Zdjęcie z portalu Grupy Muszkieterów, klik powiększa.</p>
        </div>
        {/* Stan na górze: przy zamawianiu na gazetkę liczy się najpierw to, co jest w sklepie. */}
        <div className="shrink-0 text-right">
          <p className="text-xs text-muted-foreground">Stan</p>
          <p
            className={cn(
              'text-2xl font-semibold tabular-nums',
              product?.stock != null && product.stock < 0 && 'text-red-700 dark:text-red-300',
            )}
          >
            {product ? plain(product.stock, 3) || '—' : '—'}
          </p>
        </div>
      </Card>
      {/* Opis z gazetki pod zdjęciem, przed zamówieniami na poprzednie gazetki. */}
      <LeafletDetails line={line} />
      {canSeeStats && product?.itm8 && (
        <MeaArticleDeliveries storeId={store.id} itm8={product.itm8} current={meaNumber} lastSaleDate={lastSaleDate} />
      )}
      {!withArticleCard && (
        <Card className="gap-3 px-5 py-4 text-sm">
          {product ? (
            <>
              <div>
                <p className="tabular-nums text-muted-foreground">{product.catalogEan ?? product.ean}</p>
                <p className="font-semibold text-red-700 dark:text-red-300">{product.name}</p>
                <p className="text-muted-foreground">{product.brand}</p>
              </div>
              <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 tabular-nums">
                <dt className="text-muted-foreground">ITM8</dt>
                <dd>{product.itm8?.replace(/^0+/, '')}</dd>
                <dt className="text-muted-foreground">Cena sprzedaży</dt>
                <dd>
                  {money(product.salePrice)} zł
                  {product.promoPrice != null && (
                    <span className="ml-2 text-orange-700 dark:text-orange-300">
                      promocja {money(product.promoPrice)} zł
                    </span>
                  )}
                </dd>
                <dt className="text-muted-foreground">Cena zakupu</dt>
                <dd>{money(product.purchasePrice)} zł</dd>
                <dt className="text-muted-foreground">Marża / VAT</dt>
                <dd>
                  {margin != null ? `${plain(margin)}%` : '—'} / {vat != null ? `${vat}%` : '—'}
                </dd>
                <dt className="text-muted-foreground">Stan</dt>
                <dd>{plain(product.stock, 3)}</dd>
                <dt className="text-muted-foreground">Rotacja</dt>
                <dd>{plain(product.rotation)}</dd>
              </dl>
            </>
          ) : (
            <p className="text-muted-foreground">
              Artykułu {line.name} (ITM8 {line.meaItm8}, EAN {line.ean}) nie ma w kartotece sklepu.
            </p>
          )}
        </Card>
      )}
      {product?.itm8 && !withArticleCard && (
        <DailySales weeks={weeks} loading={weeksLoading} selectedWeek={selectedWeek} />
      )}
      {withArticleCard && product?.itm8 && (
        <Card className="gap-5 px-5 py-5 sm:px-6">
          <ArticleSalesPanel
            storeId={store.id}
            target={{
              kind: 'article',
              itm8: product.itm8,
              name: product.name,
              ean: product.catalogEan,
              brand: product.brand,
            }}
            lastSaleDate={lastSaleDate}
            hideUpcomingMea
            afterFacts={<DailySales bare weeks={weeks} loading={weeksLoading} selectedWeek={selectedWeek} />}
          />
        </Card>
      )}
    </div>
  )
}
