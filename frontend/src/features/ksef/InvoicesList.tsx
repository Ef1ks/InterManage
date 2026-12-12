import { useId, useState } from 'react'
import {
  CircleAlertIcon,
  CircleCheckIcon,
  DownloadIcon,
  EllipsisIcon,
  EyeOffIcon,
  FileCodeIcon,
  FileTextIcon,
  LinkIcon,
  LoaderCircleIcon,
  PrinterIcon,
  RefreshCwIcon,
  UndoIcon,
  UnlinkIcon,
} from 'lucide-react'
import { Link } from 'react-router'
import { toast } from 'sonner'

import { CopyButton } from '@/components/CopyButton'
import { DateField, SegmentedField, SelectField, TextField } from '@/components/form'
import { parseAmount } from '@/features/documents/format'
import { SearchInput } from '@/components/SearchInput'
import { SortableHead } from '@/components/SortableHead'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Switch } from '@/components/ui/switch'
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { bonNumber, countFormat, documentPaths, formatMoney } from '@/features/documents/format'
import { DocumentPicker } from '@/features/ksef/DocumentPicker'
import { QuantityChangeBadge } from '@/features/ksef/QuantityChangeBadge'
import {
  type EnteredFilter,
  type KindFilter,
  type KsefColumn,
  type KsefFilters,
  useDownloadCompanyDeliveryNote,
  useDownloadInvoice,
  useInvoiceDocumentLinks,
  useKsefInvoices,
  useKsefOverview,
  useKsefSettingsMutations,
  useKsefSync,
  useMarkEntered,
  usePrintInvoice,
  useSyncFollow,
} from '@/features/ksef/api'
import {
  formatDate,
  formatDateTime,
  formatNip,
  invoicesWord,
  invoiceTypeLabel,
  ksefPaths,
} from '@/features/ksef/format'
import { ApiError } from '@/lib/api'
import { addDays, todayIso } from '@/lib/dates'
import { nextSort, type SortState } from '@/lib/table-sort'
import type { KsefInvoice, KsefInvoiceDocument, KsefOverview } from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'
import { useLoadMore } from '@/lib/use-load-more'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

const ENTERED_OPTIONS: { value: EnteredFilter; label: string }[] = [
  { value: 'ALL', label: 'Wszystkie' },
  { value: 'NOT_ENTERED', label: 'Do wprowadzenia' },
  { value: 'ENTERED', label: 'Wprowadzone' },
]

const KIND_OPTIONS: { value: KindFilter; label: string }[] = [
  { value: 'ALL', label: 'Wszystkie' },
  { value: 'INVOICES', label: 'Faktury' },
  { value: 'CORRECTIONS', label: 'Korekty' },
]

const AMOUNT_OPTIONS: { value: KsefFilters['amountOf']; label: string }[] = [
  { value: 'net', label: 'Netto' },
  { value: 'gross', label: 'Brutto' },
]

const EMPTY_FILTERS: Omit<KsefFilters, 'query' | 'amountFrom' | 'amountTo'> = {
  from: '',
  to: '',
  entered: 'ALL',
  kind: 'ALL',
  internalId: 'ALL',
  showSkipped: false,
  myDeliveries: false,
  quantityChanges: false,
  amountOf: 'net',
}

const errorMessage = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

/**
 * Faktury zakupowe z KSeF: sklep bez IDWew widzi wszystkie faktury firmy, sklep z IDWew - ze swoimi IDWew i bez IDWew
 * (albo, po wybraniu, tylko ze swoimi). Filtry (daty wystawienia,
 * status, rodzaj, IDWew, pominięci dostawcy), sortowanie i suma liczą się w bazie; kolejne strony po 100 dochodzą
 * przy przewijaniu. "Wprowadzona" = numer faktury jest w przyjęciu PZ albo ktoś ją oznaczył ręcznie.
 */
export function InvoicesList({ storeId }: { storeId: string }) {
  const { data: overview, isPending: overviewPending } = useKsefOverview(storeId)
  const canEdit = useCan('KSEF_INVOICES', 'EDIT')

  if (overviewPending) {
    return <LoadingPanel className="h-64 rounded-xl" />
  }
  if (!overview?.configured) {
    return (
      <Card className="items-center px-6 py-10 text-center">
        <p className="font-medium">Sklep nie jest jeszcze połączony z KSeF</p>
        <p className="max-w-md text-sm text-muted-foreground">
          {canEdit
            ? 'Wgraj certyfikat KSeF i podaj NIP firmy w ustawieniach - faktury zakupowe pobiorą się same.'
            : 'Połączenie ustawia osoba z uprawnieniem do edycji faktur KSeF w tym sklepie.'}
        </p>
        {canEdit && <Button render={<Link to={ksefPaths.settings} />}>Przejdź do ustawień</Button>}
      </Card>
    )
  }
  return <Invoices storeId={storeId} overview={overview} canEdit={canEdit} />
}

function Invoices({ storeId, overview, canEdit }: { storeId: string; overview: KsefOverview; canEdit: boolean }) {
  const [query, setQuery] = useState('')
  const debouncedQuery = useDebouncedValue(query.trim(), 300)
  const [filters, setFilters] = useState(EMPTY_FILTERS)
  // Kwoty od-do: tekst pola od razu, do zapytania po chwili bez pisania; zła kwota się nie liczy.
  const [amountFromText, setAmountFromText] = useState('')
  const [amountToText, setAmountToText] = useState('')
  const amountFrom = parseAmount(useDebouncedValue(amountFromText, 400)) ?? null
  const amountTo = parseAmount(useDebouncedValue(amountToText, 400)) ?? null
  const [sort, setSort] = useState<SortState<KsefColumn>>({ key: 'issueDate', direction: 'desc' })
  const { data, isPending, isError, refetch, fetchNextPage, hasNextPage, isFetchingNextPage, isPlaceholderData } =
    useKsefInvoices(storeId, { ...filters, query: debouncedQuery, amountFrom, amountTo }, sort)
  const loadMoreRef = useLoadMore<HTMLDivElement>(
    () => fetchNextPage(),
    Boolean(hasNextPage) && !isFetchingNextPage,
    data?.pages.length ?? 0,
  )
  const switchId = useId()

  const set = <K extends keyof typeof filters>(key: K, value: (typeof filters)[K]) =>
    setFilters((current) => ({ ...current, [key]: value }))
  const filtered =
    debouncedQuery !== '' ||
    amountFromText !== '' ||
    amountToText !== '' ||
    JSON.stringify(filters) !== JSON.stringify(EMPTY_FILTERS)
  const invalidAmount = 'Wpisz kwotę, np. 120 albo -2,50'
  const first = data?.pages[0]
  const invoices = data?.pages.flatMap((page) => page.invoices) ?? []
  const toggleSort = (key: KsefColumn) => setSort(nextSort(sort, key))
  const today = todayIso()

  const hasInternalIds = overview.internalIds.length > 0
  const internalIdOptions = [
    { value: 'ALL', label: hasInternalIds ? 'Z IDWew sklepu i bez IDWew' : 'Wszystkie faktury firmy' },
    { value: 'MINE', label: 'Moje i nierozpoznane' },
    ...(hasInternalIds ? [{ value: 'OWN', label: 'Tylko z IDWew sklepu' }] : []),
    // Przy kilku IDWew sklepu można zawęzić do jednego.
    ...(overview.internalIds.length > 1
      ? overview.internalIds.map((item) => ({
          value: item.internalId,
          label: `Tylko ${item.name ? `${item.name} (${item.internalId})` : item.internalId}`,
        }))
      : []),
    ...(hasInternalIds ? [{ value: 'NONE', label: 'Tylko bez IDWew' }] : []),
  ]

  return (
    <section aria-labelledby="ksef-invoices-heading">
      <div className="mb-4 flex flex-wrap items-end justify-between gap-x-4 gap-y-3">
        <div>
          <h2 id="ksef-invoices-heading" className="text-xl font-semibold tracking-tight">
            Faktury zakupowe
          </h2>
          <SyncStatus storeId={storeId} overview={overview} />
        </div>
        {canEdit && <SyncButton storeId={storeId} running={overview.syncRunning} />}
      </div>

      <Card className="mb-4 gap-3 p-4">
        <div className="grid gap-3 md:grid-cols-[minmax(0,1fr)_12rem_12rem]">
          <SearchInput
            value={query}
            onChange={setQuery}
            placeholder="Szukaj: nr faktury, nr WZ, dostawca, NIP, nr KSeF, kwota"
          />
          <DateField
            label="Wystawiona od"
            value={filters.from}
            onChange={(value) => set('from', value)}
            shortcuts={[
              { label: 'Dziś', value: today },
              { label: '7 dni', value: addDays(today, -7) },
              { label: 'Ten miesiąc', value: `${today.slice(0, 8)}01` },
            ]}
          />
          <DateField
            label="Wystawiona do"
            value={filters.to}
            onChange={(value) => set('to', value)}
            min={filters.from || undefined}
            shortcuts={[{ label: 'Dziś', value: today }]}
          />
        </div>
        <div className="grid gap-3 sm:grid-cols-[auto_12rem_12rem] sm:items-start">
          <SegmentedField
            label="Kwota"
            size="field"
            options={AMOUNT_OPTIONS}
            value={filters.amountOf}
            onChange={(value) => set('amountOf', value)}
          />
          <TextField
            label="Kwota od zł"
            inputMode="decimal"
            value={amountFromText}
            onChange={(event) => setAmountFromText(event.target.value)}
            error={parseAmount(amountFromText) === undefined ? invalidAmount : undefined}
          />
          <TextField
            label="Kwota do zł"
            inputMode="decimal"
            value={amountToText}
            onChange={(event) => setAmountToText(event.target.value)}
            error={parseAmount(amountToText) === undefined ? invalidAmount : undefined}
          />
        </div>
        <div className="flex flex-wrap items-center gap-x-4 gap-y-3">
          <SegmentedField
            label="Status"
            options={ENTERED_OPTIONS}
            value={filters.entered}
            onChange={(value) => set('entered', value)}
          />
          <SegmentedField
            label="Rodzaj"
            options={KIND_OPTIONS}
            value={filters.kind}
            onChange={(value) => set('kind', value)}
          />
          <SelectField
            label="Sklep"
            className="w-72"
            options={internalIdOptions}
            value={filters.internalId}
            onChange={(value) => set('internalId', value)}
          />
          <label
            className="flex cursor-pointer items-center gap-2 text-sm text-muted-foreground"
            title="Faktury z przyjęciem PZ w tym sklepie i korekty faktur, które mają tu przyjęcie (także faktur sprzed KSeF)"
          >
            <Switch checked={filters.myDeliveries} onCheckedChange={(value) => set('myDeliveries', value)} />
            Do moich PZ
          </label>
          {filters.kind !== 'INVOICES' && (
            <label
              className="flex cursor-pointer items-center gap-2 text-sm text-muted-foreground"
              title="Bez korekt, które zmieniają tylko kwoty (cena, rabat); korekty jeszcze nieodczytane zostają"
            >
              <Switch checked={filters.quantityChanges} onCheckedChange={(value) => set('quantityChanges', value)} />
              Tylko zmiany ilości
            </label>
          )}
          <label htmlFor={switchId} className="flex cursor-pointer items-center gap-2 text-sm text-muted-foreground">
            <Switch
              id={switchId}
              checked={filters.showSkipped}
              onCheckedChange={(value) => set('showSkipped', value)}
            />
            Pokaż pominiętych dostawców
          </label>
          {filtered && (
            <Button
              variant="link"
              className="h-auto p-0 text-sm"
              onClick={() => {
                setQuery('')
                setAmountFromText('')
                setAmountToText('')
                setFilters(EMPTY_FILTERS)
              }}
            >
              Wyczyść filtry
            </Button>
          )}
        </div>
      </Card>

      {isError && !data ? (
        <Card className="items-center px-6 py-10 text-center">
          <p className="font-medium">Nie udało się wczytać faktur</p>
          <Button variant="outline" onClick={() => refetch()}>
            Spróbuj ponownie
          </Button>
        </Card>
      ) : (
        <Card className="gap-0 py-0">
          {first?.listedSuppliersOnly && (
            <p className="border-b px-4 py-2.5 text-sm text-muted-foreground">
              {first.nipLookup
                ? 'Dostawcy z tym NIP-em nie ma na liście dostawców sklepu: widać najwyżej 3 jego faktury z ostatniego miesiąca.'
                : 'Widzisz faktury dostawców z listy dostawców sklepu. Fakturę innego dostawcy znajdziesz, wpisując jego NIP. Wszystkich widzą Aderon i Księgowość (Aderon może to włączyć innym osobom w ustawieniach KSeF).'}
            </p>
          )}
          <StatusLegend />
          {/*
            Stałe szerokości dla statusu, dat, kwot i akcji; numer i dostawca dzielą resztę i zawijają się albo
            przycinają, więc tabela mieści się w karcie. Przewija się dopiero na wąskim ekranie (poniżej 48rem).
          */}
          <Table
            className={cn(
              'min-w-[48rem] table-fixed transition-opacity duration-150',
              isPlaceholderData && 'opacity-60',
            )}
          >
            <colgroup>
              <col className="w-9" />
              <col />
              <col className="w-24" />
              <col />
              <col className="w-28" />
              <col className="w-28" />
              <col className="w-36" />
              <col className="w-14" />
            </colgroup>
            <TableHeader>
              <TableRow className="hover:bg-transparent">
                <TableHead className="pr-0 pl-4">
                  <span className="sr-only">Status</span>
                </TableHead>
                <SortableHead column="number" sort={sort} onSort={toggleSort}>
                  Nr faktury
                </SortableHead>
                <SortableHead column="issueDate" sort={sort} onSort={toggleSort} className="pr-4">
                  Wystawiona
                </SortableHead>
                <SortableHead column="seller" sort={sort} onSort={toggleSort}>
                  Dostawca
                </SortableHead>
                <SortableHead column="net" sort={sort} onSort={toggleSort} align="right">
                  Netto
                </SortableHead>
                <SortableHead column="gross" sort={sort} onSort={toggleSort} align="right">
                  Brutto
                </SortableHead>
                <TableHead>Dokument</TableHead>
                <TableHead className="pr-4">
                  <span className="sr-only">Akcje</span>
                </TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {isPending ? (
                <TableSkeletonRows columns={8} />
              ) : invoices.length === 0 ? (
                <TableRow className="hover:bg-transparent">
                  <TableCell colSpan={8} className="py-10 text-center text-sm text-muted-foreground">
                    {overview.invoiceCount === 0
                      ? 'Nie ma jeszcze pobranych faktur. Pobieranie rusza samo co pół godziny.'
                      : 'Żadna faktura nie pasuje do filtrów.'}
                  </TableCell>
                </TableRow>
              ) : (
                invoices.map((invoice) => (
                  <InvoiceRow
                    key={invoice.id}
                    storeId={storeId}
                    invoice={invoice}
                    canEdit={canEdit}
                    query={debouncedQuery}
                  />
                ))
              )}
            </TableBody>
            {first && first.matchingCount > 0 && (
              <TableFooter>
                <TableRow className="hover:bg-transparent">
                  <TableCell colSpan={4} className="pl-4 font-medium">
                    Razem{' '}
                    <span className="font-normal text-muted-foreground tabular-nums">
                      ({countFormat.format(first.matchingCount)} {invoicesWord(first.matchingCount)})
                    </span>
                  </TableCell>
                  <TableCell className="text-right font-medium tabular-nums">{formatMoney(first.netTotal)}</TableCell>
                  <TableCell className="text-right font-medium tabular-nums">{formatMoney(first.grossTotal)}</TableCell>
                  <TableCell colSpan={2} />
                </TableRow>
              </TableFooter>
            )}
          </Table>
        </Card>
      )}

      <div
        ref={loadMoreRef}
        aria-live="polite"
        className="flex min-h-12 items-center justify-center text-sm text-muted-foreground"
      >
        {isFetchingNextPage && (
          <span className="inline-flex items-center gap-2">
            <LoaderCircleIcon aria-hidden className="size-4 animate-spin" />
            Wczytuję kolejne faktury…
          </span>
        )}
      </div>
    </section>
  )
}

/**
 * "Pobrano z KSeF 25.10.2026, 14:05 · Brak nowych faktur", błąd ostatniego pobierania albo postęp trwającego
 * (pobieranie czeka na limity KSeF, więc przy wielu fakturach trwa minuty).
 */
function SyncStatus({ storeId, overview }: { storeId: string; overview: KsefOverview }) {
  useSyncFollow(storeId, overview)
  if (overview.syncRunning) {
    return (
      <p aria-live="polite" className="mt-0.5 flex items-center gap-1.5 text-sm text-muted-foreground tabular-nums">
        <LoaderCircleIcon aria-hidden className="size-4 shrink-0 animate-spin" />
        Pobieram faktury z KSeF
        {overview.syncNewInvoices > 0 && ` · nowych: ${countFormat.format(overview.syncNewInvoices)}`}
      </p>
    )
  }
  if (!overview.syncedAt) {
    return <p className="mt-0.5 text-sm text-muted-foreground">Faktury jeszcze nie były pobierane.</p>
  }
  return (
    <p
      className={cn(
        'mt-0.5 flex items-center gap-1.5 text-sm tabular-nums',
        overview.syncOk ? 'text-muted-foreground' : 'text-destructive',
      )}
    >
      {!overview.syncOk && <CircleAlertIcon aria-hidden className="size-4 shrink-0" />}
      Pobrano z KSeF {formatDateTime(overview.syncedAt)}
      {overview.syncMessage && ` · ${overview.syncMessage}`}
    </p>
  )
}

function SyncButton({ storeId, running }: { storeId: string; running: boolean }) {
  const sync = useKsefSync(storeId)
  return (
    <Button
      variant="outline"
      loading={sync.isPending || running}
      onClick={() =>
        sync.mutate(undefined, {
          onError: (error) => toast.error(errorMessage(error, 'Nie udało się zacząć pobierania z KSeF')),
        })
      }
    >
      <RefreshCwIcon />
      {running ? 'Pobieram…' : 'Pobierz z KSeF'}
    </Button>
  )
}

/** Do porównania z wyszukiwaniem jak w bazie: małe litery bez polskich znaków. */
function plainText(value: string) {
  return value.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/ł/g, 'l')
}

/** Numery WZ faktury pasujące do wyszukiwania: pokazują, dlaczego faktura jest na liście. */
function matchingDeliveryNotes(notes: string[], query: string) {
  const words = plainText(query).split(/\s+/).filter(Boolean)
  if (words.length === 0) {
    return []
  }
  return notes.filter((note) => words.some((word) => plainText(note).includes(word)))
}

function InvoiceRow({
  storeId,
  invoice,
  canEdit,
  query,
}: {
  storeId: string
  invoice: KsefInvoice
  canEdit: boolean
  query: string
}) {
  const matchedNotes = matchingDeliveryNotes(invoice.deliveryNotes, query)
  const markEntered = useMarkEntered(storeId)
  const download = useDownloadInvoice(storeId)
  const downloadAs = (format: 'pdf' | 'xml') =>
    download.mutate(
      { invoice, format },
      { onError: (error) => toast.error(errorMessage(error, 'Nie udało się pobrać faktury z KSeF')) },
    )
  const print = usePrintInvoice(storeId)
  const printInvoice = () =>
    print.mutate(invoice, {
      onError: (error) => toast.error(errorMessage(error, 'Nie udało się wydrukować faktury')),
    })
  const settings = useKsefSettingsMutations(storeId)
  const foreign = invoice.currency !== 'PLN'
  // Ręczne oznaczenie cofa sklep, który je zrobił; z innego sklepu firmy widać je tylko jako status.
  const manual = invoice.enteredAt !== null && invoice.enteredStoreId === storeId
  const documentLinks = useInvoiceDocumentLinks(storeId)
  const [picking, setPicking] = useState(false)
  const unlinkDocument = (delivery: KsefInvoiceDocument) =>
    documentLinks.unlink.mutate(
      { invoiceId: invoice.id, documentId: delivery.id },
      {
        onSuccess: () =>
          toast.success(`Odpięto: ${delivery.typeSingular.toLowerCase()} ${delivery.number}`, {
            action: {
              label: 'Przywróć',
              onClick: () => documentLinks.link.mutate({ invoiceId: invoice.id, documentId: delivery.id }),
            },
          }),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się odpiąć dokumentu')),
      },
    )

  const setEntered = (entered: boolean) =>
    markEntered.mutate(
      { id: invoice.id, entered },
      {
        onSuccess: () =>
          toast.success(entered ? `Oznaczono ${invoice.invoiceNumber} jako wprowadzoną` : 'Cofnięto oznaczenie', {
            action: { label: 'Cofnij', onClick: () => markEntered.mutate({ id: invoice.id, entered: !entered }) },
          }),
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się zapisać')),
      },
    )

  const skipSupplier = () =>
    settings.addSkippedSupplier.mutate(
      { nip: invoice.sellerNip, name: invoice.sellerName ?? '' },
      {
        onSuccess: (result) => {
          const added = result.skippedSuppliers.find((supplier) => supplier.nip === invoice.sellerNip)
          toast.success(`Faktury ${invoice.sellerName ?? formatNip(invoice.sellerNip)} będą pomijane`, {
            description: 'Zobaczysz je po włączeniu „Pokaż pominiętych dostawców”.',
            action: added
              ? { label: 'Cofnij', onClick: () => settings.removeSkippedSupplier.mutate(added.id) }
              : undefined,
          })
        },
        onError: (error) => toast.error(errorMessage(error, 'Nie udało się pominąć dostawcy')),
      },
    )

  return (
    <TableRow className={cn('tabular-nums', invoice.supplierSkipped && 'text-muted-foreground')}>
      {/* Szerokości kolumn trzymają tabelę w karcie bez przewijania w bok; długie teksty są skracane z podpowiedzią. */}
      <TableCell className="pr-0 pl-4">
        <EnteredStatus storeId={storeId} invoice={invoice} />
      </TableCell>
      <TableCell className="max-w-56 py-3">
        <div className="flex min-w-0 items-center gap-2 font-medium">
          <span className="truncate" title={invoice.invoiceNumber}>
            {invoice.invoiceNumber}
          </span>
          {invoice.invoiceType !== 'Vat' && (
            <span className="rounded-md bg-muted px-1.5 py-0.5 text-[0.7rem] font-medium text-muted-foreground">
              {invoiceTypeLabel(invoice.invoiceType)}
            </span>
          )}
          <QuantityChangeBadge value={invoice.quantityChange} />
        </div>
        {invoice.correctedInvoices != null && invoice.correctedInvoices.length > 0 && (
          <div
            className="truncate text-xs text-muted-foreground"
            title={`Koryguje: ${invoice.correctedInvoices.join(', ')}`}
          >
            koryguje {invoice.correctedInvoices.join(', ')}
          </div>
        )}
        {matchedNotes.length > 0 && (
          <div
            className="truncate text-xs text-muted-foreground"
            title={`Dokumenty WZ: ${invoice.deliveryNotes.join(', ')}`}
          >
            WZ {matchedNotes.join(', ')}
            {invoice.deliveryNotes.length > matchedNotes.length && ` (z ${invoice.deliveryNotes.length} na fakturze)`}
          </div>
        )}
        {/* Numer KSeF i IDWew to dane techniczne: mniejszy krój o stałej szerokości i plakietka, żeby nie zlewały się
            z dostawcą i kwotami w sąsiednich kolumnach. */}
        <div className="mt-1 flex flex-wrap items-center gap-1.5">
          <span
            className="max-w-full truncate font-mono text-[0.68rem] tracking-tight text-muted-foreground/75"
            title={`Numer KSeF: ${invoice.ksefNumber}`}
          >
            {invoice.ksefNumber}
          </span>
          {invoice.internalIds.map((internalId) => (
            <span
              key={internalId}
              title={`IDWew ${internalId}`}
              className="rounded-md bg-sky-50 px-1.5 py-px text-[0.68rem] font-medium text-sky-800 ring-1 ring-sky-200 dark:bg-sky-950/40 dark:text-sky-200 dark:ring-sky-800"
            >
              IDWew {internalId.slice(internalId.indexOf('-') + 1)}
            </span>
          ))}
        </div>
      </TableCell>
      <TableCell className="pr-4">{formatDate(invoice.issueDate)}</TableCell>
      <TableCell className="max-w-56">
        <div className="truncate" title={invoice.sellerName ?? undefined}>
          {invoice.sellerName ?? 'Bez nazwy'}
        </div>
        <div className="text-xs text-muted-foreground">
          NIP {formatNip(invoice.sellerNip)}
          {invoice.supplierSkipped && ' · pominięty'}
        </div>
      </TableCell>
      <TableCell className="text-right">
        {formatMoney(invoice.netAmount)}
        {foreign && <span className="ml-1 text-xs text-muted-foreground">{invoice.currency}</span>}
      </TableCell>
      <TableCell className="text-right font-medium">
        {formatMoney(invoice.grossAmount)}
        {foreign && <span className="ml-1 text-xs font-normal text-muted-foreground">{invoice.currency}</span>}
      </TableCell>
      <TableCell className="max-w-28">
        <InvoiceDocuments storeId={storeId} invoice={invoice} />
      </TableCell>
      <TableCell className="pr-4 text-right">
        {canEdit && <DocumentPicker storeId={storeId} invoice={invoice} open={picking} onOpenChange={setPicking} />}
        <DropdownMenu>
          <DropdownMenuTrigger
            render={
              <Button
                variant="ghost"
                size="icon-sm"
                aria-label={`Akcje faktury ${invoice.invoiceNumber}`}
                loading={
                  markEntered.isPending ||
                  download.isPending ||
                  print.isPending ||
                  settings.addSkippedSupplier.isPending ||
                  documentLinks.unlink.isPending
                }
              />
            }
          >
            <EllipsisIcon />
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-64">
            {canEdit && !invoice.entered && (
              <DropdownMenuItem onClick={() => setEntered(true)}>
                <CircleCheckIcon />
                Oznacz jako wprowadzoną
              </DropdownMenuItem>
            )}
            {canEdit && manual && (
              <DropdownMenuItem onClick={() => setEntered(false)}>
                <UndoIcon />
                Cofnij ręczne oznaczenie
              </DropdownMenuItem>
            )}
            {canEdit && (
              <DropdownMenuItem onClick={() => setPicking(true)}>
                <LinkIcon />
                Przypnij przyjęcie albo korektę
              </DropdownMenuItem>
            )}
            {canEdit &&
              invoice.deliveries
                .filter((delivery) => delivery.linked && delivery.storeId === storeId)
                .map((delivery) => (
                  <DropdownMenuItem key={delivery.id} onClick={() => unlinkDocument(delivery)}>
                    <UnlinkIcon />
                    Odepnij {delivery.typeSingular.toLowerCase()} {delivery.number}
                  </DropdownMenuItem>
                ))}
            <DropdownMenuItem onClick={printInvoice}>
              <PrinterIcon />
              Drukuj fakturę
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => downloadAs('pdf')}>
              <FileTextIcon />
              Pobierz fakturę (PDF)
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => downloadAs('xml')}>
              <FileCodeIcon />
              Pobierz XML z KSeF
            </DropdownMenuItem>
            {canEdit && !invoice.supplierSkipped && (
              <>
                <DropdownMenuSeparator />
                <DropdownMenuItem onClick={skipSupplier}>
                  <EyeOffIcon />
                  Pomijaj faktury tego dostawcy
                </DropdownMenuItem>
              </>
            )}
          </DropdownMenuContent>
        </DropdownMenu>
      </TableCell>
    </TableRow>
  )
}

/**
 * Dokumenty sklepów firmy z fakturą: przyjęcie z jej numerem albo przypięte przyjęcie lub korekta od dostawcy,
 * z numerem bonu (pełny numer w podpowiedzi). Dokument bieżącego sklepu to link, dokument innego sklepu firmy -
 * nazwa sklepu i pobranie bonu dostawy.
 */
function InvoiceDocuments({ storeId, invoice }: { storeId: string; invoice: KsefInvoice }) {
  const download = useDownloadCompanyDeliveryNote(storeId)
  if (invoice.deliveries.length === 0) {
    return <span className="text-sm text-muted-foreground">-</span>
  }
  return (
    <div className="grid gap-1">
      {invoice.deliveries.map((delivery) =>
        delivery.storeId !== storeId ? (
          <div key={delivery.id} className="grid leading-tight" title={`${delivery.typeSingular} ${delivery.number}`}>
            <span className="truncate text-xs text-muted-foreground">Sklep {delivery.store}</span>
            <span className="flex items-center gap-1 text-sm font-medium">
              <span className="truncate">
                {delivery.type === 'PZ' ? `bon ${bonNumber(delivery.number)}` : delivery.number}
              </span>
              <CopyButton
                value={delivery.type === 'PZ' ? bonNumber(delivery.number) : delivery.number}
                label={`Kopiuj numer ${delivery.type === 'PZ' ? bonNumber(delivery.number) : delivery.number}`}
              />
              {delivery.type === 'PZ' && (
                <button
                  type="button"
                  aria-label={`Pobierz bon ${bonNumber(delivery.number)} (PDF)`}
                  title="Pobierz bon dostawy (PDF)"
                  className="flex size-6 items-center justify-center rounded text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
                  onClick={() =>
                    download.mutate(
                      { invoiceId: invoice.id, document: { id: delivery.id, number: bonNumber(delivery.number) } },
                      { onError: (error) => toast.error(errorMessage(error, 'Nie udało się pobrać bonu')) },
                    )
                  }
                >
                  <DownloadIcon className="size-3.5" />
                </button>
              )}
            </span>
          </div>
        ) : (
          <Link
            key={delivery.id}
            to={documentPaths.document(delivery.type, delivery.id)}
            className="group/doc grid leading-tight"
            title={`${delivery.typeSingular} ${delivery.number}${delivery.linked ? ' · przypięty ręcznie' : ' · numer faktury w przyjęciu'}`}
          >
            <span className="truncate text-xs text-muted-foreground">{delivery.typeSingular}</span>
            <span className="truncate text-sm font-medium underline-offset-2 group-hover/doc:underline">
              {delivery.type === 'PZ' ? `bon ${bonNumber(delivery.number)}` : delivery.number}
            </span>
          </Link>
        ),
      )}
    </div>
  )
}

type EnteredState = 'NOT_ENTERED' | 'DOCUMENT' | 'MANUAL'

/** Kropki statusu: pełna = wprowadzona dokumentem sklepu, pusta = oznaczona ręcznie. */
const ENTERED_STATES: Record<EnteredState, { label: string; dot: string }> = {
  NOT_ENTERED: { label: 'Do wprowadzenia', dot: 'bg-amber-500' },
  DOCUMENT: { label: 'Wprowadzona dokumentem', dot: 'bg-emerald-500' },
  MANUAL: { label: 'Wprowadzona ręcznie', dot: 'ring-[1.5px] ring-inset ring-emerald-500' },
}

const enteredState = (invoice: KsefInvoice): EnteredState =>
  !invoice.entered ? 'NOT_ENTERED' : invoice.deliveries.length > 0 ? 'DOCUMENT' : 'MANUAL'

function StatusDot({ state }: { state: EnteredState }) {
  return <span aria-hidden className={cn('block size-2.5 shrink-0 rounded-full', ENTERED_STATES[state].dot)} />
}

/** Legenda kropek statusu nad tabelą. */
function StatusLegend() {
  return (
    <ul className="flex flex-wrap gap-x-5 gap-y-1 border-b px-4 py-2.5 text-xs text-muted-foreground">
      {(Object.keys(ENTERED_STATES) as EnteredState[]).map((state) => (
        <li key={state} className="inline-flex items-center gap-2">
          <StatusDot state={state} />
          {ENTERED_STATES[state].label}
        </li>
      ))}
    </ul>
  )
}

/** Kropka statusu; szczegóły (skąd wprowadzona, kto i w którym sklepie firmy) w podpowiedzi. */
function EnteredStatus({ storeId, invoice }: { storeId: string; invoice: KsefInvoice }) {
  const state = enteredState(invoice)
  const otherStore =
    state === 'DOCUMENT'
      ? invoice.deliveries.every((delivery) => delivery.storeId !== storeId) && invoice.deliveries[0]?.store
      : state === 'MANUAL' && invoice.enteredStoreId !== storeId && invoice.enteredStore
  const detail = [
    state === 'DOCUMENT'
      ? invoice.deliveries.some((delivery) => delivery.linked)
        ? 'przypięty dokument'
        : 'numer w przyjęciu'
      : state === 'MANUAL'
        ? invoice.enteredBy
        : null,
    otherStore && `w sklepie ${otherStore}`,
  ]
    .filter(Boolean)
    .join(' ')
  const label = detail ? `${ENTERED_STATES[state].label} · ${detail}` : ENTERED_STATES[state].label
  return (
    <span title={label} className="flex size-5 items-center justify-center">
      <StatusDot state={state} />
      <span className="sr-only">{label}</span>
    </span>
  )
}
