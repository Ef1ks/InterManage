import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react'
import { ChevronDownIcon, FileImageIcon, PlusIcon, SparklesIcon, Trash2Icon, XIcon } from 'lucide-react'
import { toast } from 'sonner'

import { DateField, SegmentedField, TextField } from '@/components/form'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import {
  fetchBakeryArticle,
  useAssignScanLine,
  useAttachWzScan,
  useDeleteWz,
  useDetachWzScan,
  useReadWzScan,
  useRestoreWz,
  useRestoreWzScan,
  useSaveWz,
  useSetWzReturn,
  wzScanUrl,
  type WzPayload,
} from '@/features/bakery-check/api'
import { DAYS, dayIndex, SETTLEMENTS, settlementByRule } from '@/features/bakery-check/returns'
import { ScanLinesPanel, type ScanPick } from '@/features/bakery-check/ScanLinesPanel'
import { CatalogListDialog } from '@/features/data-entry/CatalogListDialog'
import { formatQuantity } from '@/features/documents/format'
import { prepareScan } from '@/features/meat/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import { formatShortDate } from '@/lib/dates'
import { matchesSearch } from '@/lib/search'
import type { BakeryArticle, BakeryReturnRule, BakeryReturnSettlement, BakeryScanLine, BakeryWz } from '@/lib/types'
import { cn } from '@/lib/utils'

const SAVE_DELAY = 600

const quantityInput =
  'h-8 w-20 shrink-0 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none transition-[border-color,box-shadow] duration-150 focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/30 aria-invalid:border-destructive dark:bg-input/30'

/** Ilość z pola: przecinek albo kropka, do 3 miejsc; `undefined` = nie liczba, `null` = puste. */
function parseQuantity(text: string): number | null | undefined {
  const value = text.trim().replace(',', '.')
  if (value === '') return null
  return /^\d{1,9}(\.\d{1,3})?$/.test(value) ? Number(value) : undefined
}

const errorText = (failure: unknown, fallback: string) => (failure instanceof ApiError ? failure.message : fallback)

/** Pola z liczbami z serwera jako tekst do pól. */
const textValues = (lines: BakeryWz['lines'], pick: (line: BakeryWz['lines'][number]) => number | null) =>
  Object.fromEntries(
    lines.filter((line) => pick(line) !== null).map((line) => [line.article.productId, String(pick(line))]),
  )

const numberValues = (lines: BakeryWz['lines'], pick: (line: BakeryWz['lines'][number]) => number | null) =>
  Object.fromEntries(
    lines.filter((line) => pick(line) !== null).map((line) => [line.article.productId, pick(line) as number]),
  )

type ScanTotal = { quantity: number | null; returned: number | null }

const round = (value: number) => Math.round(value * 1000) / 1000

/** Ilości ze skanu zsumowane na artykuł (dwie pozycje WZ bywają tym samym artykułem). */
function scanTotals(lines: BakeryScanLine[]) {
  const totals = new Map<string, ScanTotal>()
  for (const line of lines) {
    if (!line.article) continue
    const total = totals.get(line.article.productId) ?? { quantity: null, returned: null }
    if (line.quantity !== null) total.quantity = round((total.quantity ?? 0) + line.quantity)
    if (line.returnQuantity !== null) total.returned = round((total.returned ?? 0) + line.returnQuantity)
    totals.set(line.article.productId, total)
  }
  return totals
}

/** Skan i artykuły jego pozycji: zmiana z serwera (skan kilku WZ, nazwa przypięta na innym WZ) odświeża kafelek. */
const scanSignature = (scanId: string | null, lines: BakeryScanLine[]) =>
  `${scanId}|${lines.map((line) => `${line.id}:${line.article?.productId ?? ''}`).join()}`

const sumOf = (values: Record<string, string>) =>
  Object.values(values).reduce((sum, value) => sum + (parseQuantity(value) ?? 0), 0)

/**
 * Kafelek jednego WZ. Ilości są tu, a nie w danych z serwera: zapisują się same chwilę po wpisaniu, a odświeżenie
 * weryfikacji nie może przerwać pisania. Układ jak kartka: artykuły alfabetycznie w dwóch kolumnach, przy każdym ilość
 * i zwrot dopisany długopisem; Enter idzie w dół tej samej kolumny pól.
 */
export function WzCard({
  storeId,
  checkId,
  wz,
  articles,
  scanReading,
  returnRule,
  defaultOpen,
}: {
  storeId: string
  checkId: string
  wz: BakeryWz
  articles: BakeryArticle[]
  scanReading: boolean
  returnRule: BakeryReturnRule
  defaultOpen: boolean
}) {
  const [open, setOpen] = useState(defaultOpen)
  const [returnOverride, setReturnOverride] = useState(wz.returnSettlement)
  const [number, setNumber] = useState(wz.number ?? '')
  const [date, setDate] = useState(wz.deliveryDate ?? '')
  const [estimated, setEstimated] = useState(wz.dateEstimated)
  const [quantities, setQuantities] = useState<Record<string, string>>(() =>
    textValues(wz.lines, (line) => line.quantity),
  )
  const [scanned, setScanned] = useState<Record<string, number>>(() =>
    numberValues(wz.lines, (line) => line.scannedQuantity),
  )
  const [returns, setReturns] = useState<Record<string, string>>(() =>
    textValues(wz.lines, (line) => line.returnQuantity),
  )
  const [scannedReturns, setScannedReturns] = useState<Record<string, number>>(() =>
    numberValues(wz.lines, (line) => line.scannedReturnQuantity),
  )
  const [manual, setManual] = useState<BakeryArticle[]>(() =>
    wz.lines.filter((line) => line.manual).map((line) => line.article),
  )
  const [scan, setScan] = useState({ id: wz.scanId, name: wz.scanFileName })
  const [scanLines, setScanLines] = useState<BakeryScanLine[]>(() => wz.scanLines ?? [])
  const [assigning, setAssigning] = useState<string | null>(null)
  const [filter, setFilter] = useState('')
  const [onlyFilled, setOnlyFilled] = useState(false)
  const [catalogOpen, setCatalogOpen] = useState(false)
  const list = useRef<HTMLDivElement>(null)
  const fileInput = useRef<HTMLInputElement>(null)

  // WZ zmieniony na serwerze poza tym kafelkiem bierze ilości z serwera (zapisane tam razem ze zmianą pozycji skanu).
  const serverSignature = scanSignature(wz.scanId, wz.scanLines ?? [])
  const [seenSignature, setSeenSignature] = useState(serverSignature)
  const [resets, setResets] = useState(0)
  if (seenSignature !== serverSignature) {
    setSeenSignature(serverSignature)
    if (serverSignature !== scanSignature(scan.id, scanLines)) {
      setNumber(wz.number ?? '')
      setDate(wz.deliveryDate ?? '')
      setEstimated(wz.dateEstimated)
      setQuantities(textValues(wz.lines, (line) => line.quantity))
      setScanned(numberValues(wz.lines, (line) => line.scannedQuantity))
      setReturns(textValues(wz.lines, (line) => line.returnQuantity))
      setScannedReturns(numberValues(wz.lines, (line) => line.scannedReturnQuantity))
      setManual(wz.lines.filter((line) => line.manual).map((line) => line.article))
      setScan({ id: wz.scanId, name: wz.scanFileName })
      setScanLines(wz.scanLines ?? [])
      setResets((count) => count + 1)
    }
  }

  const save = useSaveWz(storeId, checkId, wz.id)
  const remove = useDeleteWz(storeId, checkId)
  const restore = useRestoreWz(storeId, checkId)
  const attachScan = useAttachWzScan(storeId, checkId, wz.id)
  const detachScan = useDetachWzScan(storeId, checkId, wz.id)
  const restoreScan = useRestoreWzScan(storeId, checkId, wz.id)
  const readScan = useReadWzScan(storeId, checkId, wz.id)
  const assignLine = useAssignScanLine(storeId, checkId, wz.id)

  const manualIds = useMemo(() => new Set(manual.map((article) => article.productId)), [manual])
  const rows = useMemo(() => {
    const known = new Map(articles.map((article) => [article.productId, article]))
    wz.lines.forEach((line) => known.set(line.article.productId, line.article))
    manual.forEach((article) => known.set(article.productId, article))
    return [...known.values()].sort((a, b) => (a.name ?? '').localeCompare(b.name ?? '', 'pl'))
  }, [articles, wz.lines, manual])

  const invalid = [...Object.values(quantities), ...Object.values(returns)].some(
    (value) => parseQuantity(value) === undefined,
  )
  const filled = Object.entries(quantities).filter(([, value]) => {
    const quantity = parseQuantity(value)
    return quantity !== null && quantity !== undefined && quantity !== 0
  })
  const total = sumOf(quantities)
  const returned = sumOf(returns)

  const payload = (): WzPayload => ({
    number: number.trim() || null,
    deliveryDate: date || null,
    lines: rows
      .filter((row) => manualIds.has(row.productId) || quantities[row.productId] || returns[row.productId])
      .map((row) => ({
        productId: row.productId,
        quantity: parseQuantity(quantities[row.productId] ?? '') ?? null,
        scannedQuantity: scanned[row.productId] ?? null,
        returnQuantity: parseQuantity(returns[row.productId] ?? '') ?? null,
        scannedReturnQuantity: scannedReturns[row.productId] ?? null,
        manual: manualIds.has(row.productId),
      })),
  })

  // Najnowszy zapis do wysłania; wyjście ze strony wysyła go od razu.
  const pending = useRef<WzPayload | null>(null)
  const timer = useRef<number | undefined>(undefined)
  const lastSaved = useRef<string | null>(null)
  const saveRef = useRef(save.mutate)
  saveRef.current = save.mutate

  // Po odświeżeniu z serwera stan kafelka jest już zapisany: punkt odniesienia od nowa (przed efektem zapisu).
  useEffect(() => {
    lastSaved.current = null
  }, [resets])

  useEffect(() => {
    // Bez zmian (wejście na stronę, cofnięcie wpisu) nie ma czego zapisywać.
    const next = payload()
    const serialized = JSON.stringify(next)
    lastSaved.current ??= serialized
    if (invalid || serialized === lastSaved.current) {
      pending.current = null
      window.clearTimeout(timer.current)
      return
    }
    pending.current = next
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(() => {
      if (pending.current) {
        lastSaved.current = JSON.stringify(pending.current)
        saveRef.current(pending.current)
      }
      pending.current = null
    }, SAVE_DELAY)
    // payload() składa się z tych wartości.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [number, date, quantities, scanned, returns, scannedReturns, manual, invalid])

  useEffect(
    () => () => {
      window.clearTimeout(timer.current)
      if (pending.current) saveRef.current(pending.current)
      pending.current = null
    },
    [],
  )

  const visible = rows.filter(
    (row) =>
      matchesSearch([row.name, row.brand, row.ean, row.itm8], filter) &&
      (!onlyFilled || quantities[row.productId] || returns[row.productId]),
  )

  const inputs = (column = 'data-quantity') => [
    ...(list.current?.querySelectorAll<HTMLInputElement>(`input[${column}]`) ?? []),
  ]
  const moveFocus = (event: KeyboardEvent<HTMLInputElement>) => {
    const step =
      event.key === 'ArrowUp' || (event.key === 'Enter' && event.shiftKey)
        ? -1
        : event.key === 'ArrowDown' || event.key === 'Enter'
          ? 1
          : 0
    if (step === 0) return
    event.preventDefault()
    const all = inputs(event.currentTarget.hasAttribute('data-return') ? 'data-return' : 'data-quantity')
    const next = all[all.indexOf(event.currentTarget) + step]
    next?.focus()
    next?.select()
  }

  const addArticle = async (itm8: string) => {
    setCatalogOpen(false)
    try {
      const article = await fetchBakeryArticle(storeId, itm8)
      setManual((current) =>
        current.some((item) => item.productId === article.productId) ? current : [...current, article],
      )
      setOnlyFilled(false)
      setFilter('')
      window.setTimeout(() => {
        const input = list.current?.querySelector<HTMLInputElement>(`input[data-quantity="${article.productId}"]`)
        input?.focus()
      })
    } catch (failure) {
      toast.error(errorText(failure, 'Nie udało się dodać artykułu'))
    }
  }

  const removeArticle = (productId: string) => {
    setManual((current) => current.filter((article) => article.productId !== productId))
    setQuantities(({ [productId]: _removed, ...rest }) => rest)
    setReturns(({ [productId]: _removed, ...rest }) => rest)
  }

  const deleteWz = () => {
    remove.mutate(wz.id, {
      onSuccess: () =>
        toast(`Usunięto WZ ${number || 'bez numeru'}`, {
          action: { label: 'Przywróć', onClick: () => restore.mutate(wz.id) },
        }),
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się usunąć WZ')),
    })
  }

  /** Nowy skan od razu idzie do odczytu (bez klikania), a ilości poprzedniego odczytu ustępują nowym. */
  const uploadScan = async (file: File) => {
    const prepared = await prepareScan(file)
    const previous = scanLines
    attachScan.mutate(prepared, {
      onSuccess: (saved) => {
        setScan({ id: saved.scanId, name: saved.scanFileName })
        if (scanReading) applyReading(previous)
        else applyScanLines(previous, saved.scanLines ?? [])
      },
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się wgrać skanu')),
    })
  }

  const removeScan = () => {
    const previous = scan
    detachScan.mutate(undefined, {
      onSuccess: () => {
        setScan({ id: null, name: null })
        toast('Odpięto skan', {
          action: {
            label: 'Przywróć',
            onClick: () =>
              previous.id &&
              restoreScan.mutate(previous.id, {
                onSuccess: (restored) => {
                  setScan(previous)
                  setScanLines(restored.scanLines ?? [])
                },
              }),
          },
        })
      },
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się odpiąć skanu')),
    })
  }

  /**
   * Ilości ze skanu w polach po zmianie pozycji skanu: artykuł dostaje sumę swoich pozycji, a artykuł, z którego
   * pozycja odeszła, traci ją tylko wtedy, gdy pracownik nie zmienił w nim ilości ze skanu.
   */
  const applyScanLines = (before: BakeryScanLine[], after: BakeryScanLine[]) => {
    const previous = scanTotals(before)
    const next = scanTotals(after)
    const ids = new Set([...previous.keys(), ...next.keys()])
    const update = (
      setText: typeof setQuantities,
      setNumber: typeof setScanned,
      pick: (total: ScanTotal | undefined) => number | null,
    ) => {
      setText((current) => {
        const result = { ...current }
        ids.forEach((id) => {
          const value = pick(next.get(id))
          if (value !== null) result[id] = String(value)
          else if (pick(previous.get(id)) !== null && parseQuantity(current[id] ?? '') === pick(previous.get(id)))
            delete result[id]
        })
        return result
      })
      setNumber((current) => {
        const result = { ...current }
        ids.forEach((id) => {
          const value = pick(next.get(id))
          if (value !== null) result[id] = value
          else delete result[id]
        })
        return result
      })
    }
    update(setQuantities, setScanned, (total) => total?.quantity ?? null)
    update(setReturns, setScannedReturns, (total) => total?.returned ?? null)
    // Artykuł spoza listy WZ (zapamiętany albo z kartoteki) dochodzi jak dopisany ręcznie.
    const known = new Set(rows.map((row) => row.productId))
    const added = after.flatMap((line) => (line.article && !known.has(line.article.productId) ? [line.article] : []))
    if (added.length > 0)
      setManual((current) => [
        ...current,
        ...added.filter(
          (article, index) =>
            added.findIndex((item) => item.productId === article.productId) === index &&
            !current.some((item) => item.productId === article.productId),
        ),
      ])
    setScanLines(after)
  }

  /** Propozycja z odczytu trafia do pól: pracownik ją sprawdza, a zapis idzie jak po wpisaniu ręcznym. */
  const applyReading = (before = scanLines) => {
    readScan.mutate(undefined, {
      onSuccess: (reading) => {
        applyScanLines(before, reading.lines)
        if (!number && reading.number) setNumber(reading.number)
        if (!date && reading.deliveryDate) setDate(reading.deliveryDate)
        const matched = reading.lines.filter((line) => line.article !== null).length
        const missing = reading.lines.length - matched
        toast.success(
          `Odczytano pozycji: ${reading.lines.length}${missing > 0 ? `, bez artykułu: ${missing}` : ''}. Sprawdź je przed podsumowaniem.`,
        )
      },
      onError: (failure) => toast.error(errorText(failure, 'Nie udało się odczytać skanu')),
    })
  }

  const assign = async (line: BakeryScanLine, pick: ScanPick) => {
    setAssigning(line.id)
    try {
      const article = pick && !('productId' in pick) ? await fetchBakeryArticle(storeId, pick.itm8) : pick
      // Serwer oddaje wszystkie pozycje skanu: ta sama nazwa w tym WZ też dostaje wybrany artykuł.
      const saved = await assignLine.mutateAsync({ lineId: line.id, productId: article?.productId ?? null })
      applyScanLines(scanLines, saved.scanLines ?? [])
    } catch (failure) {
      toast.error(errorText(failure, 'Nie udało się przypisać artykułu'))
    } finally {
      setAssigning(null)
    }
  }

  return (
    <article className="rounded-xl border bg-card">
      <div className="flex items-center gap-3 px-3 py-2 sm:px-4">
        <button
          type="button"
          className="flex min-h-10 min-w-0 flex-1 items-center gap-3 rounded-md text-left focus-visible:ring-3 focus-visible:ring-ring/30 focus-visible:outline-none"
          aria-expanded={open}
          onClick={() => setOpen((current) => !current)}
        >
          <ChevronDownIcon
            aria-hidden
            className={cn(
              'size-4 shrink-0 text-muted-foreground transition-transform duration-150 motion-reduce:transition-none',
              !open && '-rotate-90',
            )}
          />
          <span className="min-w-0">
            <span className="block truncate font-medium tabular-nums">WZ {number || 'bez numeru'}</span>
            <span className="block truncate text-xs text-muted-foreground tabular-nums">
              {[
                date ? `${estimated ? 'ok. ' : ''}${formatShortDate(date)}` : 'bez daty',
                filled.length > 0 ? `pozycji ${filled.length} · razem ${formatQuantity(total)}` : 'bez ilości',
                returned > 0 &&
                  `zwrot ${formatQuantity(returned)} ${RETURN_SUMMARY[returnOverride ?? settlementByRule(returnRule, date || null)]}`,
              ]
                .filter(Boolean)
                .join(' · ')}
            </span>
          </span>
        </button>
        <span className="shrink-0 text-xs text-muted-foreground" aria-live="polite">
          {invalid ? (
            <span className="text-destructive">Popraw ilość</span>
          ) : save.isError ? (
            <button type="button" className="text-destructive underline" onClick={() => save.mutate(payload())}>
              Nie zapisano, ponów
            </button>
          ) : save.isPending ? (
            'Zapisywanie…'
          ) : save.isSuccess ? (
            'Zapisano'
          ) : null}
        </span>
        <Button variant="ghost" size="icon" onClick={deleteWz} aria-label={`Usuń WZ ${number}`} title="Usuń WZ">
          <Trash2Icon />
        </Button>
      </div>

      <div hidden={!open} className="border-t px-3 py-3 sm:px-4">
        <div className="grid gap-3 sm:grid-cols-[1fr_16rem]">
          <TextField label="Numer WZ" value={number} onChange={(event) => setNumber(event.target.value)} />
          <DateField
            label="Data dostawy"
            value={date}
            onChange={(value) => {
              setDate(value)
              setEstimated(false)
            }}
            hint={estimated ? 'Szacowana z okresu faktury' : undefined}
            shortcuts={[]}
          />
        </div>

        {returned > 0 && (
          <ReturnSettlement
            storeId={storeId}
            checkId={checkId}
            wzId={wz.id}
            rule={returnRule}
            date={date || null}
            override={returnOverride}
            onChange={setReturnOverride}
          />
        )}

        <div className="mt-3 flex flex-wrap items-center gap-2">
          <SearchInput
            value={filter}
            onChange={setFilter}
            placeholder="Szukaj w tym WZ"
            className="min-w-48 flex-1"
            onEnter={() => inputs()[0]?.focus()}
          />
          <Button variant={onlyFilled ? 'secondary' : 'outline'} size="sm" onClick={() => setOnlyFilled(!onlyFilled)}>
            Tylko wpisane
          </Button>
          <Button variant="outline" size="sm" onClick={() => setCatalogOpen(true)}>
            <PlusIcon />
            Dodaj artykuł
          </Button>
          <input
            ref={fileInput}
            type="file"
            hidden
            accept="image/*,application/pdf"
            onChange={(event) => {
              const file = event.target.files?.[0]
              event.target.value = ''
              if (file) void uploadScan(file)
            }}
          />
          {scan.id ? (
            <span className="flex items-center">
              <Button
                variant="outline"
                size="sm"
                render={<a href={wzScanUrl(storeId, checkId, wz.id)} target="_blank" rel="noreferrer" />}
                nativeButton={false}
              >
                <FileImageIcon />
                Skan
              </Button>
              <Button
                variant="ghost"
                size="icon-sm"
                onClick={removeScan}
                aria-label="Odepnij skan"
                title="Odepnij skan"
              >
                <XIcon />
              </Button>
            </span>
          ) : (
            <Button
              variant="outline"
              size="sm"
              onClick={() => fileInput.current?.click()}
              loading={attachScan.isPending || readScan.isPending}
            >
              <FileImageIcon />
              Dodaj skan
            </Button>
          )}
          {scanReading && scan.id && (
            <Button variant="outline" size="sm" onClick={() => applyReading()} loading={readScan.isPending}>
              <SparklesIcon />
              {scanLines.length > 0 ? 'Odczytaj ponownie' : 'Odczytaj ze skanu'}
            </Button>
          )}
        </div>

        {scan.id && scanLines.length > 0 && (
          <ScanLinesPanel
            // Nowy odczyt otwiera listę od nowa (rozwinięta, gdy są pozycje bez artykułu).
            key={scanLines.map((line) => line.id).join()}
            storeId={storeId}
            lines={scanLines}
            articles={rows}
            pending={assigning}
            onAssign={(line, pick) => void assign(line, pick)}
          />
        )}

        {rows.length === 0 ? (
          <p className="mt-3 rounded-lg border px-3 py-6 text-center text-sm text-muted-foreground">
            Na liście nie ma artykułów. Zaznacz je w „Artykuły na WZ” albo dodaj przyciskiem „Dodaj artykuł”.
          </p>
        ) : visible.length === 0 ? (
          <p className="mt-3 px-3 py-6 text-center text-sm text-muted-foreground">Nic nie pasuje do wyszukiwania.</p>
        ) : (
          <div ref={list} className="mt-3 gap-x-8 lg:columns-2">
            {visible.map((row) => {
              const value = quantities[row.productId] ?? ''
              const returnValue = returns[row.productId] ?? ''
              const fromScan = scanned[row.productId] !== undefined && parseQuantity(value) === scanned[row.productId]
              const returnFromScan =
                scannedReturns[row.productId] !== undefined &&
                parseQuantity(returnValue) === scannedReturns[row.productId]
              return (
                <div key={row.productId} className="flex break-inside-avoid items-center gap-2 border-b py-1">
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm" title={row.name ?? undefined}>
                      {row.name ?? row.ean}
                    </span>
                    <span className="block truncate text-xs text-muted-foreground tabular-nums">
                      {[row.ean, manualIds.has(row.productId) && 'dopisany', (fromScan || returnFromScan) && 'ze skanu']
                        .filter(Boolean)
                        .join(' · ')}
                    </span>
                  </span>
                  <ArticleStatsButton article={row} skipTab />
                  {manualIds.has(row.productId) && (
                    <Button
                      variant="ghost"
                      size="icon-sm"
                      onClick={() => removeArticle(row.productId)}
                      aria-label={`Usuń z WZ: ${row.name}`}
                      title="Usuń z tego WZ"
                    >
                      <XIcon />
                    </Button>
                  )}
                  <input
                    data-quantity={row.productId}
                    inputMode="decimal"
                    aria-label={`Ilość: ${row.name}`}
                    placeholder="ilość"
                    aria-invalid={parseQuantity(value) === undefined ? true : undefined}
                    className={cn(
                      quantityInput,
                      fromScan && 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50',
                    )}
                    value={value}
                    onChange={(event) =>
                      setQuantities((current) => ({ ...current, [row.productId]: event.target.value }))
                    }
                    onKeyDown={moveFocus}
                    onFocus={(event) => event.target.select()}
                  />
                  <input
                    data-return={row.productId}
                    inputMode="decimal"
                    aria-label={`Zwrot: ${row.name}`}
                    placeholder="zwrot"
                    title="Zwrot dopisany długopisem na WZ"
                    aria-invalid={parseQuantity(returnValue) === undefined ? true : undefined}
                    className={cn(
                      quantityInput,
                      'w-16 placeholder:text-faint-foreground',
                      returnValue &&
                        !returnFromScan &&
                        'border-amber-400 bg-amber-200 text-amber-950 dark:border-amber-700 dark:bg-amber-900 dark:text-amber-50',
                      returnFromScan && 'bg-sky-200 text-sky-950 dark:bg-sky-900 dark:text-sky-50',
                    )}
                    value={returnValue}
                    onChange={(event) => setReturns((current) => ({ ...current, [row.productId]: event.target.value }))}
                    onKeyDown={moveFocus}
                    onFocus={(event) => event.target.select()}
                  />
                </div>
              )
            })}
          </div>
        )}
      </div>

      {catalogOpen && (
        <CatalogListDialog
          storeId={storeId}
          open
          onOpenChange={setCatalogOpen}
          inTable={new Set(rows.map((row) => row.ean.replace(/^0+/, '')))}
          title="Dodaj artykuł do WZ"
          onPick={(item) => void addArticle(item.itm8)}
          lastSaleDate={null}
        />
      )}
    </article>
  )
}

const RETURN_SUMMARY: Record<BakeryReturnSettlement, string> = {
  CORRECTION: 'do korekty',
  CURRENT: 'na tej fakturze',
  NEXT: 'na następnej fakturze',
}

/**
 * Jak rozliczono zwrot z tego WZ. Domyślnie z dnia tygodnia w ustawieniach dostawcy; zmiana tutaj to wyjątek (święta,
 * nietypowy tydzień), który da się cofnąć do ustawienia.
 */
function ReturnSettlement({
  storeId,
  checkId,
  wzId,
  rule,
  date,
  override,
  onChange,
}: {
  storeId: string
  checkId: string
  wzId: string
  rule: BakeryReturnRule
  date: string | null
  override: BakeryReturnSettlement | null
  onChange: (override: BakeryReturnSettlement | null) => void
}) {
  const setReturn = useSetWzReturn(storeId, checkId, wzId)
  const byRule = settlementByRule(rule, date)

  const change = (value: BakeryReturnSettlement | null) => {
    const previous = override
    onChange(value)
    setReturn.mutate(value, {
      onError: (failure) => {
        onChange(previous)
        toast.error(errorText(failure, 'Nie udało się zapisać rozliczenia zwrotu'))
      },
    })
  }

  return (
    <div className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1">
      <span className="text-sm text-muted-foreground">Zwrot z tego WZ</span>
      <SegmentedField
        label="Jak rozliczono zwrot z tego WZ"
        options={SETTLEMENTS}
        value={override ?? byRule}
        onChange={(value) => change(value === byRule ? null : value)}
      />
      <span className="text-xs text-muted-foreground">
        {override === null ? (
          `według ustawień dostawcy (${date ? DAYS[dayIndex(date)] : 'WZ bez daty'})`
        ) : (
          <>
            zmienione dla tego WZ ·{' '}
            <button
              type="button"
              className="underline underline-offset-2 hover:text-foreground"
              onClick={() => change(null)}
            >
              wróć do ustawień
            </button>
          </>
        )}
      </span>
    </div>
  )
}
