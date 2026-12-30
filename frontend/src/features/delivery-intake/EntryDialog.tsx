import { useMemo, useState } from 'react'
import { AlertTriangleIcon, ChefHatIcon, Link2Icon, SparklesIcon } from 'lucide-react'
import { toast } from 'sonner'

import { SubfamilyTreePicker } from '@/components/form'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { useDepositKinds } from '@/features/data-entry/api'
import { DepositSelect } from '@/features/data-entry/DepositSelect'
import { parseNumber } from '@/features/data-entry/grid-values'
import { LinkArticleDialog, type LinkChoice, type LinkRow } from '@/features/data-entry/LinkArticleDialog'
import {
  fetchEntryLinePrice,
  useAcceptEntry,
  useEntryAction,
  useEntryProposal,
  useIntakeSettings,
  useNewEntryArticle,
  usePickEntryArticle,
} from '@/features/delivery-intake/api'
import { HIGH_MARGIN_FLAG, liveFlags, liveHeader } from '@/features/delivery-intake/entry-live'
import { formatPrice, formatQuantity } from '@/features/documents/format'
import { useSalesNomenclatures } from '@/features/sales/api'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import { isLooseGoods, withoutMeasure } from '@/lib/loose-goods'
import { marginOf } from '@/lib/margin'
import type { EntryLineEdit, EntryLinePrice, EntryProposalLine, IntakeDelivery } from '@/lib/types'
import { cn } from '@/lib/utils'

type Draft = {
  salePrice?: string
  packSize?: string
  subfamilyCode?: string
  name?: string
  brand?: string
  /** Potwierdzone, że nowy EAN to artykuł wskazany przez AI. */
  sameArticle?: boolean
  /** Przełącznik „Na kuchnię”. */
  kitchen?: boolean
  /** 0 = bez kaucji. */
  depositCode?: number
  /** Cena przeliczona po zmianie podrodziny albo opakowania (zastępuje sugerowaną z podglądu). */
  price?: EntryLinePrice
}

/** Pozycja podglądu w oknie przypisania artykułu (to samo okno co we Wprowadzaniu danych). */
type PickRow = LinkRow & { no: number }

const pickRow = (line: EntryProposalLine): PickRow => ({
  no: line.no,
  id: String(line.no),
  link: null,
  ean: line.linkCode ?? line.invoiceName ?? '',
  invoiceName: line.invoiceName,
  name: line.name ?? line.invoiceName ?? '',
  unitNet: line.invoiceUnitNet,
  invoiceUnit: line.invoiceUnit,
  known: line.known,
  itm8: line.itm8,
  before: null,
})

/**
 * Pozycja, której artykuł da się zmienić (jak `DeliveryEntryService.changeable`): bez EAN-u połączona przez AI albo
 * człowieka, nowy kod EAN uznany za artykuł z kartoteki i nowy artykuł. Pozycja z EAN-em z kartoteki zostaje.
 */
const repickable = (line: EntryProposalLine) =>
  !line.manual && (line.linkCode !== null || line.extraEan !== null || !line.known)

/** Nowy EAN uznany przez AI za artykuł z kartoteki (jak `DeliveryEntryService.matchedByAi`): wymaga potwierdzenia. */
const matchedByAi = (line: EntryProposalLine) =>
  line.known && !line.picked && line.extraEan !== null && !/^0*2\d{12}$/.test(line.extraEan)

/** EAN z faktury do podpowiedzi przy nowym artykule (z nazwy pozycji nie bierzemy). */
const invoiceEan = (line: EntryProposalLine) =>
  line.extraEan ?? (!line.known && line.ean && /^\d{8,14}$/.test(line.ean) ? line.ean : null)

/** Podrodzina produktów na kuchnię (jak `KitchenArticles.SUBFAMILY`). */
const KITCHEN_SUBFAMILY = '366006'

/** Najdłuższa nazwa artykułu w programie sklepu. */
const NAME_LIMIT = 30

const inputClass =
  'h-8 rounded-md border border-input bg-background px-2 text-right tabular-nums outline-none focus-visible:ring-3 focus-visible:ring-ring/40 dark:bg-input/30'

const percent = (value: number | null) =>
  value === null ? '–' : `${value.toLocaleString('pl-PL', { maximumFractionDigits: 1 })}%`

/**
 * Podgląd zmian „Wprowadź”: pozycje faktury z artykułami, cenami zakupu po podziale opakowań, cenami sprzedaży
 * (sugerowana tylko w górę), kaucjami do ustawienia na kartach artykułów i uwagami. Nowy artykuł ma nazwę i markę do
 * poprawienia. Zmiany wpisane tu liczą się do trafności automatu dla dostawcy.
 */
export function EntryDialog({
  storeId,
  delivery,
  onClose,
}: {
  storeId: string
  delivery: IntakeDelivery
  onClose: () => void
}) {
  const proposal = useEntryProposal(storeId, delivery.id)
  const accept = useAcceptEntry(storeId)
  const nomenclatures = useSalesNomenclatures(storeId)
  const reset = useEntryAction(storeId)
  const depositKinds = useDepositKinds(storeId, true)
  const priceDrop = useIntakeSettings(storeId).data?.priceDropPercent
  const [drafts, setDrafts] = useState<Record<number, Draft>>({})
  const [onlyFlagged, setOnlyFlagged] = useState(false)
  const data = proposal.data
  const pickArticle = usePickEntryArticle(storeId)
  const newArticle = useNewEntryArticle(storeId)
  const [picking, setPicking] = useState<number | null>(null)
  // Pozycje bez artykułu: okno przypisania otwiera się samo na pierwszej, jak we Wprowadzaniu danych.
  const [autoPicked, setAutoPicked] = useState(false)
  if (data && !autoPicked) {
    setAutoPicked(true)
    const first = data.lines.find((line) => line.manual)
    if (first) setPicking(first.no)
  }

  const lines = useMemo(() => {
    if (!data) return []
    return data.lines.map((line) => withDraft(line, drafts[line.no], data.fresh, priceDrop))
  }, [data, drafts, priceDrop])
  // Nagłówek liczy się z pozycji po zmianach, nie ze stanu z chwili utworzenia podglądu.
  const header = useMemo(
    () =>
      data
        ? liveHeader(
            data,
            lines.map((line) => ({ ...line, depositCode: drafts[line.no]?.depositCode ?? line.depositCode })),
            depositKinds.data,
            Object.values(drafts).some((draft) => draft.depositCode !== undefined || draft.packSize !== undefined),
          )
        : null,
    [data, lines, drafts, depositKinds.data],
  )

  const flagged = lines.filter((line) => line.flags.length > 0 || line.manual).length
  // Filtr patrzy też na uwagi z serwera: poprawiana pozycja nie znika w trakcie wpisywania.
  const shown = onlyFlagged
    ? lines.filter((line) => line.flags.length > 0 || line.serverFlags.length > 0 || line.manual)
    : lines
  const invalid = lines.some((line) => line.invalid)
  const unconfirmed = lines.filter((line) => matchedByAi(line) && !drafts[line.no]?.sameArticle).length
  const tableEans = useMemo(
    () => new Set(lines.map((line) => line.ean?.replace(/^0+/, '') ?? '').filter(Boolean)),
    [lines],
  )
  const kitchenCount = lines.filter((line) => line.forKitchen).length
  const priceChanges = lines.filter(
    (line) => line.known && line.salePrice !== null && line.salePrice !== line.currentSalePrice,
  ).length

  const edit = (no: number, change: Draft) =>
    setDrafts((current) => ({ ...current, [no]: { ...current[no], ...change } }))

  const [pricing, setPricing] = useState<number | null>(null)

  /**
   * Przelicza cenę pozycji dla podrodziny i ceny zakupu sztuki. {@code apply}: wpisuje cenę do pola; bez niego tylko
   * wtedy, gdy pole jest puste i nikt w nim nie pisał.
   */
  const recalcPrice = (
    line: ReturnType<typeof withDraft>,
    subfamily: string | null,
    apply: boolean,
    kitchen = line.forKitchen,
  ) => {
    setPricing(line.no)
    fetchEntryLinePrice(storeId, delivery.id, line.no, subfamily, line.unitNet, kitchen)
      .then((price) => {
        setDrafts((current) => {
          const draft = current[line.no] ?? {}
          const fill = price.salePrice !== null && (apply || (draft.salePrice === undefined && line.salePrice === null))
          return {
            ...current,
            [line.no]: { ...draft, price, ...(fill ? { salePrice: formatPrice(price.salePrice) } : {}) },
          }
        })
        if (apply && price.salePrice === null)
          toast.warning('Brak ceny sugerowanej', {
            description: 'Dostawca ani podrodzina nie mają ustawionej marży. Wpisz cenę ręcznie.',
          })
      })
      .catch((error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się policzyć ceny'))
      .finally(() => setPricing((current) => (current === line.no ? null : current)))
  }

  /**
   * „Na kuchnię” przy nowym artykule ustawia podrodzinę kuchni i cenę z jej marży, a po zdjęciu wraca podrodzina z
   * podglądu (bez niej do wyboru). Artykuł z kartoteki dostaje samo oznaczenie.
   */
  const setKitchen = (line: ReturnType<typeof withDraft>, kitchen: boolean) => {
    if (line.known) {
      edit(line.no, { kitchen })
      return
    }
    const before = data?.lines.find((item) => item.no === line.no)?.subfamilyCode ?? ''
    const subfamilyCode = kitchen ? KITCHEN_SUBFAMILY : before === KITCHEN_SUBFAMILY ? '' : before
    // Bez podrodziny nie ma z czego policzyć ceny: cena kuchni nie może zostać przy zwykłym towarze.
    edit(line.no, {
      kitchen,
      subfamilyCode,
      ...(subfamilyCode ? {} : { salePrice: '', price: { suggestedPrice: null, salePrice: null, source: null } }),
    })
    if (subfamilyCode) recalcPrice(line, subfamilyCode, true, kitchen)
  }

  const submit = () => {
    const edits: EntryLineEdit[] = []
    for (const line of lines) {
      const draft = drafts[line.no]
      if (!draft) continue
      const item: EntryLineEdit = { no: line.no }
      const price = draft.salePrice === undefined ? undefined : parseNumber(draft.salePrice)
      const pack = draft.packSize === undefined ? undefined : parseNumber(draft.packSize)
      if (typeof price === 'number') item.salePrice = price
      if (typeof pack === 'number') item.packSize = Math.round(pack)
      if (draft.subfamilyCode?.trim()) item.subfamilyCode = draft.subfamilyCode.trim()
      if (!line.known && draft.name !== undefined) item.name = draft.name.trim()
      if (!line.known && draft.brand !== undefined) item.brand = draft.brand.trim()
      if (draft.depositCode !== undefined) item.depositCode = draft.depositCode
      if (draft.sameArticle) item.sameArticle = true
      if (draft.kitchen !== undefined) item.kitchen = draft.kitchen
      if (Object.keys(item).length > 1) edits.push(item)
    }
    accept.mutate(
      { id: delivery.id, lines: edits },
      {
        onSuccess: () => {
          toast.success('Dostawa zatwierdzona', {
            description:
              'Agent zapisze plik faktury i zmianę cen, makra wczytają nowe artykuły, dopiszą nowe kody EAN i ustawią kaucje, potem zamkną dostawę z wydrukiem.',
          })
          onClose()
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zatwierdzić'),
      },
    )
  }

  const pickLine = data?.lines.find((line) => line.no === picking) ?? null
  /** Po zmianie artykułu: poprawki wpisane przy starym artykule znikają, okno idzie do następnej pozycji bez artykułu. */
  const afterChange = (no: number) => {
    setDrafts((current) => {
      const next = { ...current }
      delete next[no]
      return next
    })
    const rest = lines.filter((line) => line.manual && line.no !== no)
    setPicking((rest.find((line) => line.no > no) ?? rest[0])?.no ?? null)
  }
  const choice: LinkChoice<PickRow> = {
    description: `Przypięcie kodu zapisze się po zatwierdzeniu dostawy, a kolejne faktury ${data?.sellerName ?? 'tego dostawcy'} wczytają ten artykuł od razu.`,
    current:
      pickLine && !pickLine.manual
        ? `${pickLine.name ?? pickLine.invoiceName}${pickLine.known ? '' : ' (nowy artykuł)'}`
        : null,
    choose: async (row, item) => {
      await pickArticle.mutateAsync(
        item.itm8 ? { id: delivery.id, no: row.no, itm8: item.itm8 } : { id: delivery.id, no: row.no, ean: item.ean },
      )
      afterChange(row.no)
    },
    pendingArticles: true,
    newArticle: {
      initialEan: pickLine ? invoiceEan(pickLine) : null,
      usedEans: lines.filter((line) => line.no !== pickLine?.no).map((line) => line.ean),
      create: async (row, ean) => {
        await newArticle.mutateAsync({ id: delivery.id, no: row.no, ean })
        afterChange(row.no)
      },
    },
  }

  /** AI się pomyliło: towar z faktury to nowy artykuł z EAN-em z faktury. */
  const notSameArticle = (line: EntryProposalLine) =>
    newArticle.mutate(
      { id: delivery.id, no: line.no, ean: line.extraEan ?? '' },
      {
        onSuccess: () => afterChange(line.no),
        onError: (error) =>
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się dodać nowego artykułu'),
      },
    )

  const discard = () =>
    reset.mutate(
      { id: delivery.id, action: 'reset' },
      {
        onSuccess: () => {
          toast.success('Odrzucono podgląd')
          onClose()
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się'),
      },
    )

  return (
    <Dialog open onOpenChange={(next) => !next && onClose()}>
      <DialogContent className="flex flex-col overflow-hidden sm:max-w-7xl">
        <DialogHeader>
          <DialogTitle>
            Podgląd zmian · {data?.sellerName ?? delivery.supplier?.name ?? 'dostawa'} {data?.invoiceNumber}
          </DialogTitle>
          <DialogDescription>
            Cena sprzedaży rośnie do sugerowanej, wyższa obecna zostaje. Zmienione ceny trafią do cenówek. Warzywa
            zostają w starej cenie: po wprowadzeniu ustalisz ją w Kontroli cen zakupów świeżych.
          </DialogDescription>
        </DialogHeader>

        {proposal.isPending && <LoadingPanel className="h-96 rounded-xl" />}
        {proposal.isError && <p className="text-sm text-destructive">Nie udało się wczytać podglądu.</p>}
        {data && header && (
          <div className="flex min-h-0 flex-1 flex-col gap-3">
            {(header.flags.length > 0 || data.skippedDeposits > 0) && (
              <ul className="space-y-1 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
                {header.flags.map((flag) => (
                  <li key={flag} className="flex gap-2">
                    <AlertTriangleIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
                    {flag}
                  </li>
                ))}
                {data.skippedDeposits > 0 && (
                  <li className="pl-6">
                    Pozycje kaucji ({data.skippedDeposits}) pominięte: program sklepu dolicza kaucję sam z kart
                    artykułów.
                  </li>
                )}
              </ul>
            )}
            <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
              <span>Pozycje: {lines.length}</span>
              <span>Z uwagami: {flagged}</span>
              <span>Zmiany cen: {priceChanges}</span>
              {kitchenCount > 0 && <span>Na kuchnię: {kitchenCount}</span>}
              {data.invoiceNet !== null && <span>Netto faktury: {formatPrice(data.invoiceNet)} zł</span>}
              {data.invoiceDeposit !== null && (data.invoiceDeposit !== 0 || header.expectedDeposit !== 0) && (
                <span>
                  Kaucja: faktura {formatPrice(data.invoiceDeposit)} zł · karty artykułów{' '}
                  {formatPrice(header.expectedDeposit)} zł
                </span>
              )}
              <label className="ml-auto flex items-center gap-2 text-foreground">
                <input
                  type="checkbox"
                  checked={onlyFlagged}
                  onChange={(event) => setOnlyFlagged(event.target.checked)}
                />
                Tylko z uwagami
              </label>
            </div>
            <div className="min-h-0 flex-1 overflow-auto rounded-lg border">
              <table className="w-full text-sm">
                <thead className="sticky top-0 z-10 bg-muted text-left text-xs text-muted-foreground">
                  <tr>
                    <th className="px-2 py-2 font-medium">Nr</th>
                    <th className="px-2 py-2 font-medium">Artykuł</th>
                    <th className="px-2 py-2 text-right font-medium">Ilość</th>
                    <th className="px-2 py-2 text-right font-medium">Zakup netto</th>
                    <th className="px-2 py-2 text-right font-medium">Cena sprzedaży</th>
                    <th className="px-2 py-2 text-right font-medium">Marża</th>
                    <th className="px-2 py-2 font-medium">Uwagi</th>
                  </tr>
                </thead>
                <tbody>
                  {shown.map((line) => {
                    const draft = drafts[line.no] ?? {}
                    // Według jednostki z faktury, nie bieżącej liczby: wpisane „1” (np. w trakcie poprawiania 13 na 10) nie chowa pola.
                    const packEditable = line.invoiceUnit !== null && !isPieceOrKg(line.invoiceUnit)
                    return (
                      <tr
                        key={line.no}
                        className={cn(
                          'border-t align-top',
                          (line.flags.length > 0 || line.manual) && 'bg-amber-100/70 dark:bg-amber-950/40',
                        )}
                      >
                        <td className="px-2 py-2 text-muted-foreground tabular-nums">{line.no}</td>
                        <td className="max-w-80 px-2 py-2">
                          <span className="flex items-start gap-1">
                            <span className="min-w-0">
                              <span className="block font-medium">{line.name ?? line.invoiceName}</span>
                              <span className="block text-xs text-muted-foreground">
                                {line.known ? 'z kartoteki' : line.manual ? 'bez artykułu' : 'nowy artykuł'}
                                {line.known && line.linkCode && line.picked && ' · wybrany ręcznie'}
                                {!line.known && !line.manual && line.picked && ' · dodany ręcznie'}
                                {line.known && line.linkCode && !line.picked && (
                                  <>
                                    {' · '}
                                    <SparklesIcon className="inline size-3" aria-hidden /> połączony przez AI
                                  </>
                                )}
                                {line.ean && ` · EAN ${line.ean}`}
                              </span>
                              {line.name !== line.invoiceName && (
                                <span className="block text-xs text-muted-foreground">Faktura: {line.invoiceName}</span>
                              )}
                              {line.extraEan && (
                                <span className="block text-xs text-muted-foreground">
                                  <SparklesIcon className="inline size-3" aria-hidden /> nowy kod tego artykułu: EAN{' '}
                                  {line.extraEan}
                                </span>
                              )}
                            </span>
                            {line.itm8 && <ArticleStatsButton article={{ itm8: line.itm8, name: line.name ?? '' }} />}
                          </span>
                          {matchedByAi(line) &&
                            (draft.sameArticle ? (
                              <span className="mt-1.5 flex flex-wrap items-center gap-2 text-xs font-medium">
                                Potwierdzone: ten sam towar
                                <Button variant="ghost" size="xs" onClick={() => edit(line.no, { sameArticle: false })}>
                                  Cofnij
                                </Button>
                              </span>
                            ) : (
                              <span className="mt-1.5 block text-xs">
                                <span className="block font-medium">
                                  Czy to ten sam towar? Sprawdź postać i opakowanie (plastry, kubek, kostka).
                                </span>
                                <span className="mt-1 flex flex-wrap gap-1.5">
                                  <Button
                                    size="xs"
                                    disabled={newArticle.isPending}
                                    onClick={() => edit(line.no, { sameArticle: true })}
                                  >
                                    Tak, ten sam
                                  </Button>
                                  <Button
                                    variant="outline"
                                    size="xs"
                                    loading={newArticle.isPending && newArticle.variables?.no === line.no}
                                    disabled={newArticle.isPending}
                                    onClick={() => notSameArticle(line)}
                                  >
                                    Nie, nowy artykuł
                                  </Button>
                                </span>
                              </span>
                            ))}
                          {!line.manual && line.ean && (
                            <span className="mt-1.5 flex flex-wrap items-center gap-1.5 text-xs">
                              <Button
                                variant="outline"
                                size="xs"
                                aria-pressed={line.forKitchen}
                                onClick={() => setKitchen(line, !line.forKitchen)}
                                className={cn(
                                  line.forKitchen &&
                                    'border-violet-400 bg-violet-200 text-violet-950 hover:bg-violet-300 hover:text-violet-950 dark:border-violet-600 dark:bg-violet-800 dark:text-violet-50 dark:hover:bg-violet-700 dark:hover:text-violet-50',
                                )}
                              >
                                <ChefHatIcon />
                                Na kuchnię
                              </Button>
                              {line.forKitchen && draft.kitchen === undefined && line.kitchen?.reason && (
                                <span className="text-muted-foreground">{line.kitchen.reason}</span>
                              )}
                              {draft.kitchen !== undefined && (
                                <span className="text-muted-foreground">Zapamiętamy dla tego dostawcy</span>
                              )}
                            </span>
                          )}
                          {line.manual && (
                            <Button size="sm" className="mt-1.5" onClick={() => setPicking(line.no)}>
                              <Link2Icon />
                              Przypisz artykuł
                            </Button>
                          )}
                          {repickable(line) && (
                            <Button variant="outline" size="xs" className="mt-1.5" onClick={() => setPicking(line.no)}>
                              <Link2Icon />
                              Zmień artykuł
                            </Button>
                          )}
                          {!line.known && !line.manual && (
                            <span className="mt-1 flex flex-wrap items-center gap-1 text-xs">
                              <input
                                value={draft.name ?? line.name ?? ''}
                                maxLength={NAME_LIMIT}
                                aria-label={`Nazwa nowego artykułu ${line.no}`}
                                aria-invalid={line.nameInvalid || undefined}
                                onChange={(event) => edit(line.no, { name: event.target.value.toUpperCase() })}
                                className={cn(
                                  inputClass,
                                  'w-60 text-left',
                                  line.nameInvalid && 'border-destructive ring-3 ring-destructive/20',
                                )}
                              />
                              <input
                                value={draft.brand ?? line.brand ?? ''}
                                maxLength={100}
                                placeholder="Marka"
                                aria-label={`Marka nowego artykułu ${line.no}`}
                                onChange={(event) => edit(line.no, { brand: event.target.value.toUpperCase() })}
                                className={cn(inputClass, 'w-32 text-left')}
                              />
                            </span>
                          )}
                          {!line.manual && (!line.known || line.depositCode !== null) && depositKinds.data && (
                            <span className="mt-1 flex items-center gap-1 text-xs">
                              Kaucja
                              <DepositSelect
                                kinds={depositKinds.data}
                                value={draft.depositCode !== undefined ? draft.depositCode || null : line.depositCode}
                                onChange={(code) => edit(line.no, { depositCode: code ?? 0 })}
                                noneLabel="Bez kaucji"
                                className="w-56"
                                aria-label={`Kaucja ${line.name ?? line.no}`}
                              />
                            </span>
                          )}
                          {line.known && line.depositCode === null && line.catalogDepositCode !== null && (
                            <span className="mt-1 block text-xs text-muted-foreground">
                              Kaucja {line.catalogDepositCode} z kartoteki
                            </span>
                          )}
                          {!line.known && !line.manual && (
                            <span className="mt-1 flex items-center gap-1 text-xs">
                              Podrodzina
                              <SubfamilyTreePicker
                                options={nomenclatures.data}
                                loading={nomenclatures.isPending}
                                value={(draft.subfamilyCode ?? line.subfamilyCode ?? '') || null}
                                onChange={(code) => {
                                  // Towar na luz nie ma gramatury w nazwie.
                                  const name = draft.name ?? line.name
                                  const loose = name && isLooseGoods(code, line.invoiceUnit, name, line.invoiceName)
                                  // Inna podrodzina niż kuchni zdejmuje „Na kuchnię”.
                                  const kitchen = line.forKitchen && code === KITCHEN_SUBFAMILY
                                  edit(line.no, {
                                    subfamilyCode: code,
                                    ...(line.forKitchen && !kitchen ? { kitchen: false } : {}),
                                    ...(loose ? { name: withoutMeasure(name) } : {}),
                                  })
                                  recalcPrice(
                                    line,
                                    code,
                                    (line.forKitchen && !kitchen) || draft.salePrice === '',
                                    kitchen,
                                  )
                                }}
                                proposals={line.subfamilyProposals}
                                invalid={!line.subfamilyCode}
                                aria-label={`Podrodzina ${line.name ?? line.no}`}
                                className="w-72"
                              />
                            </span>
                          )}
                        </td>
                        <td className="px-2 py-2 text-right whitespace-nowrap tabular-nums">
                          {line.quantity === null ? '–' : formatQuantity(line.quantity)}
                          {packEditable && (
                            <span className="mt-1 flex items-center justify-end gap-1 text-xs text-muted-foreground">
                              {line.invoiceQuantity !== null &&
                                `${formatQuantity(line.invoiceQuantity)} ${line.invoiceUnit} ×`}
                              <input
                                inputMode="numeric"
                                value={draft.packSize ?? (line.packSize === null ? '' : String(line.packSize))}
                                aria-label={`Sztuk w opakowaniu ${line.name ?? line.no}`}
                                onChange={(event) => edit(line.no, { packSize: event.target.value })}
                                className={cn(inputClass, 'w-14', line.packSize === null && 'border-destructive')}
                              />
                            </span>
                          )}
                          {line.packSource && (
                            <span className="block text-xs text-muted-foreground">{line.packSource}</span>
                          )}
                        </td>
                        <td className="px-2 py-2 text-right whitespace-nowrap tabular-nums">
                          <span className="flex items-center justify-end gap-1.5">
                            <PriceChange
                              from={line.previousPurchase}
                              to={line.unitNet}
                              label="Cena zakupu względem poprzedniej"
                            />
                            {line.unitNet === null ? '–' : formatPrice(line.unitNet)}
                          </span>
                          <PreviousPurchase line={line} />
                        </td>
                        <td className="px-2 py-2 text-right whitespace-nowrap">
                          {isVegetable(line, data.fresh) ? (
                            <span className="tabular-nums">{formatPrice(line.currentSalePrice)}</span>
                          ) : (
                            <input
                              inputMode="decimal"
                              value={draft.salePrice ?? (line.salePrice === null ? '' : formatPrice(line.salePrice))}
                              aria-label={`Cena sprzedaży ${line.name ?? line.no}`}
                              aria-invalid={line.invalid || undefined}
                              onFocus={(event) => event.target.select()}
                              onChange={(event) => edit(line.no, { salePrice: event.target.value })}
                              className={cn(
                                inputClass,
                                'w-24',
                                line.salePrice !== line.currentSalePrice && 'font-semibold',
                                line.invalid && 'border-destructive ring-3 ring-destructive/20',
                              )}
                            />
                          )}
                          <span className="block text-xs text-muted-foreground tabular-nums">
                            {line.currentSalePrice !== null && `było ${formatPrice(line.currentSalePrice)}`}
                            {line.suggestedPrice !== null &&
                              `${line.currentSalePrice !== null ? ' · ' : ''}sugerowana ${formatPrice(line.suggestedPrice)}`}
                            <PriceChange
                              from={line.currentSalePrice}
                              to={line.suggestedPrice}
                              label="Cena sugerowana względem obecnej"
                              className="ml-1.5"
                            />
                          </span>
                          {line.priceSource && (
                            <span className="block max-w-48 text-xs whitespace-normal text-muted-foreground">
                              {line.priceSource}
                            </span>
                          )}
                          {!isVegetable(line, data.fresh) && !line.manual && (
                            <Button
                              type="button"
                              variant="ghost"
                              size="xs"
                              className="mt-0.5"
                              loading={pricing === line.no}
                              disabled={pricing === line.no}
                              onClick={() => recalcPrice(line, line.subfamilyCode, true)}
                            >
                              Ustaw sugerowaną
                            </Button>
                          )}
                        </td>
                        <td className="px-2 py-2 text-right tabular-nums">
                          <span
                            className={cn(
                              line.liveMargin !== null && line.liveMargin < 0 && 'font-semibold text-destructive',
                              line.highMargin && 'rounded bg-red-500 px-1 font-medium text-white dark:bg-red-700',
                            )}
                            title={
                              line.highMargin ? 'Za wysoka marża: sprawdź cenę zakupu i ilość w opakowaniu' : undefined
                            }
                          >
                            {percent(line.liveMargin)}
                          </span>
                        </td>
                        <td className="max-w-72 px-2 py-2 text-xs">
                          {line.manual && <p className="font-medium text-destructive">Brak artykułu w kartotece</p>}
                          {line.flags.map((flag) => (
                            <p key={flag}>{flag}</p>
                          ))}
                          {(line.notes ?? []).map((note) => (
                            <p key={note} className="flex gap-1 text-muted-foreground">
                              <SparklesIcon className="mt-0.5 size-3 shrink-0" aria-hidden />
                              {note}
                            </p>
                          ))}
                        </td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
          </div>
        )}

        <DialogFooter className="items-center">
          {lines.some((line) => line.manual) && (
            <p className="mr-auto text-sm text-muted-foreground">
              Przypisz artykuł albo dodaj nowy pozycjom bez artykułu ({lines.filter((line) => line.manual).length}),
              żeby zatwierdzić.
            </p>
          )}
          {unconfirmed > 0 && !lines.some((line) => line.manual) && (
            <p className="mr-auto text-sm text-muted-foreground">
              Potwierdź artykuł pozycjom z nowym kodem EAN ({unconfirmed}), żeby zatwierdzić.
            </p>
          )}
          <Button variant="outline" loading={reset.isPending} disabled={accept.isPending} onClick={discard}>
            Odrzuć podgląd
          </Button>
          <Button
            size="lg"
            loading={accept.isPending}
            disabled={!data || invalid || unconfirmed > 0 || newArticle.isPending || lines.some((line) => line.manual)}
            onClick={submit}
          >
            Zatwierdź i wprowadź
          </Button>
        </DialogFooter>

        <LinkArticleDialog<PickRow>
          storeId={storeId}
          target={
            pickLine
              ? { row: pickRow(pickLine), sellerNip: data?.sellerNip ?? null, sellerName: data?.sellerName ?? null }
              : null
          }
          onClose={() => setPicking(null)}
          onLinked={() => setPicking(null)}
          onUnlinked={() => setPicking(null)}
          inTable={tableEans}
          lastSaleDate={null}
          choice={choice}
        />
      </DialogContent>
    </Dialog>
  )
}

/** Zmiana ceny w procentach: wzrost na czerwono, spadek na zielono; bez ceny do porównania i bez zmiany nic. */
function PriceChange({
  from,
  to,
  label,
  className,
}: {
  from: number | null
  to: number | null
  label: string
  className?: string
}) {
  if (from === null || to === null || from <= 0) return null
  const change = Math.round((to / from - 1) * 1000) / 10
  if (change === 0) return null
  const text = `${change > 0 ? '+' : '−'}${percent(Math.abs(change))}`
  return (
    <span
      title={`${label} (${formatPrice(from)} zł): ${text}`}
      className={cn(
        'inline-block rounded px-1 text-xs font-semibold whitespace-nowrap tabular-nums',
        change > 0
          ? 'bg-red-200 text-red-950 dark:bg-red-800 dark:text-red-50'
          : 'bg-green-200 text-green-950 dark:bg-green-800 dark:text-green-50',
        className,
      )}
    >
      {text}
    </span>
  )
}

/**
 * Cena zakupu do porównania pod ceną z faktury: ceny z ostatnich przyjęć (od najnowszego, z datą i dostawcą w
 * podpowiedzi), a bez przyjęć cena z kartoteki. Podgląd sprzed 11.12.2026 nie ma listy przyjęć.
 */
function PreviousPurchase({ line }: { line: EntryProposalLine }) {
  const recent = line.recentPurchases
  if (recent && recent.length > 0) {
    const day = (date: string | null) => (date ? `${date.slice(8, 10)}.${date.slice(5, 7)}` : '–')
    return (
      <span
        className="block text-xs text-muted-foreground"
        title={recent
          .map(
            (item) => `${day(item.date)} · ${item.supplierName ?? 'dostawca nieznany'} · ${formatPrice(item.price)} zł`,
          )
          .join('\n')}
      >
        ostatnio {recent.map((item) => formatPrice(item.price)).join(' · ')}
      </span>
    )
  }
  if (line.previousPurchase === null) return null
  return (
    <span
      className="block text-xs text-muted-foreground"
      title={recent ? 'Bez przyjęć z ostatnich 6 miesięcy: cena zakupu z kartoteki' : undefined}
    >
      {recent ? 'kartoteka' : 'było'} {formatPrice(line.previousPurchase)}
    </span>
  )
}

/** Pozycja po zmianach z podglądu: ilość i cena po nowym opakowaniu, marża wpisanej ceny. */
/** Jednostki, w których faktura podaje sztuki (jak `DeliveryEntryService.pieceOrKg`): bez pola sztuk w opakowaniu. */
const PIECE_OR_KG = new Set([
  '',
  'szt',
  'sztuka',
  'sztuki',
  'sztuk',
  'h87',
  'c62',
  'pcs',
  'pc',
  'st',
  'kg',
  'kgm',
  'kilogram',
])

function isPieceOrKg(unit: string) {
  return PIECE_OR_KG.has(unit.trim().toLowerCase().replace(/\.$/, ''))
}

function withDraft(line: EntryProposalLine, draft: Draft | undefined, fresh: boolean, priceDrop: number | undefined) {
  let { quantity, unitNet, salePrice, packSize, subfamilyCode } = line
  let invalid = false
  let packInvalid = false
  if (draft?.packSize !== undefined) {
    const pack = parseNumber(draft.packSize)
    if (typeof pack === 'number' && pack >= 1 && line.invoiceQuantity !== null && line.invoiceUnitNet !== null) {
      packSize = Math.round(pack)
      quantity = line.invoiceQuantity * packSize
      unitNet = line.invoiceUnitNet / packSize
    } else {
      invalid = true
      packInvalid = true
    }
  }
  if (draft?.salePrice !== undefined) {
    const price = parseNumber(draft.salePrice)
    if (typeof price === 'number' && price > 0) salePrice = price
    else invalid = true
  }
  if (draft?.subfamilyCode !== undefined) subfamilyCode = draft.subfamilyCode.trim() || null
  const suggestedPrice = draft?.price ? draft.price.suggestedPrice : line.suggestedPrice
  const priceSource = draft?.price ? draft.price.source : line.priceSource
  const name = draft?.name !== undefined ? draft.name.trim() : line.name
  const nameInvalid = !line.known && !line.manual && (!name || name.length > NAME_LIMIT)
  if (nameInvalid) invalid = true
  const liveMargin =
    salePrice !== null && unitNet !== null && line.vatPercent !== null
      ? marginOf(salePrice, line.vatPercent, unitNet)
      : line.margin
  // Za wysoką marżę liczy serwer (marża wymagana, promocja z kasy); czerwień zostaje, póki marża nie spadła.
  const highMargin =
    line.flags.some((flag) => flag.startsWith(HIGH_MARGIN_FLAG)) &&
    liveMargin !== null &&
    (line.margin === null || liveMargin >= line.margin - 0.01)
  const forKitchen = draft?.kitchen ?? line.kitchen?.marked ?? false
  const flags = liveFlags(
    line,
    {
      packSize: draft?.packSize !== undefined && !packInvalid,
      pack: packSize,
      subfamily: draft?.subfamilyCode !== undefined,
      kitchen: forKitchen,
      unitNet,
      salePrice,
      subfamilyCode,
      margin: liveMargin,
      highMargin,
      keepsPrice: isVegetable(line, fresh),
    },
    priceDrop,
  )
  return {
    ...line,
    flags,
    serverFlags: line.flags,
    quantity,
    unitNet,
    salePrice,
    packSize,
    subfamilyCode,
    suggestedPrice,
    priceSource,
    liveMargin,
    highMargin,
    forKitchen,
    invalid,
    nameInvalid,
  }
}

/**
 * Warzywa (rejon 14) i mięso z lady (24, 46) z kartoteki, a u dostawcy „z faktur” (`fresh`, piekarnia) każdy artykuł
 * z kartoteki: cena zostaje, ustala ją pracownik w Kontroli cen zakupów świeżych.
 */
function isVegetable(line: { known: boolean; subfamilyCode: string | null }, fresh: boolean) {
  const code = line.subfamilyCode ?? ''
  return line.known && (fresh || ['14', '24', '46'].some((region) => code.startsWith(region)))
}
