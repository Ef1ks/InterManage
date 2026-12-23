import { useState, type ReactNode } from 'react'
import {
  CheckIcon,
  CopyIcon,
  DownloadIcon,
  FileTextIcon,
  FolderInputIcon,
  ImageOffIcon,
  LoaderCircleIcon,
  PrinterIcon,
  XIcon,
} from 'lucide-react'
import { Navigate, Route, Routes } from 'react-router'
import { toast } from 'sonner'

import { DateField, SelectField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { HowTo } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { SubNavLink } from '@/components/SubNavLink'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { CATEGORIES, CATEGORY_LIST } from '@/features/delivery-intake/categories'
import { DeliveryProgressPanel } from '@/features/delivery-intake/DeliveryProgressPanel'
import { duplicateText } from '@/features/delivery-intake/duplicate'
import { IntakeSettingsView } from '@/features/delivery-intake/IntakeSettingsView'
import { PHOTO_KINDS } from '@/features/delivery-intake/photo-kinds'
import { PhotoViewer } from '@/features/delivery-intake/PhotoViewer'
import {
  intakePaths,
  useDeliveryAction,
  useIntakeDeliveryPages,
  useMoveDelivery,
  type DeliveryFilters,
  useTemperatureRegister,
  useTemperatureRegisterPdf,
} from '@/features/delivery-intake/api'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { addDays, todayIso } from '@/lib/dates'
import type {
  DeliveryCategory,
  DeliveryPage,
  DeliveryStage,
  DeliveryView,
  IntakeDelivery,
  StoreSummary,
} from '@/lib/types'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

/**
 * Przyjęcie dostaw: dostawy zgłoszone telefonem przez magazyniera (zdjęcia, dostawca, rozbieżności, temperatura)
 * czekają tu na potwierdzenie drugiej linii; obok rejestr temperatur przyjęć z wydrukiem. Tylko sklep w trybie testowym.
 */
export function DeliveryIntakePage() {
  const store = useCurrentStore()
  if (!store || !store.testMode) {
    return (
      <>
        <PageHeader title="Przyjęcie dostaw" />
        <FullPageMessage
          title="Sklep nie jest w trybie testowym"
          description="Przyjęcie dostaw działa na razie tylko w sklepie w trybie testowym. Włącza go właściciel w Ustawieniach, w sklepach."
          inline
        />
      </>
    )
  }
  return <StoreDeliveryIntake key={store.id} store={store} />
}

function StoreDeliveryIntake({ store }: { store: StoreSummary }) {
  return (
    <>
      <PageHeader title="Przyjęcie dostaw" description={storeLabel(store)} />
      <nav aria-label="Przyjęcie dostaw" className="mb-6 flex gap-1 overflow-x-auto rounded-xl bg-muted p-1 sm:w-fit">
        <SubNavLink to={intakePaths.deliveries} end>
          Nowe dostawy
        </SubNavLink>
        <SubNavLink to={intakePaths.temperatures}>Rejestr temperatur</SubNavLink>
        <SubNavLink to={intakePaths.settings}>Ustawienia</SubNavLink>
      </nav>
      <Routes>
        <Route index element={<DeliveriesView store={store} />} />
        <Route path="warzywa-i-mieso" element={<Navigate to="/kontrola-cen-swiezych" replace />} />
        <Route path="temperatury" element={<TemperatureRegister store={store} />} />
        <Route path="ustawienia" element={<IntakeSettingsView storeId={store.id} />} />
        <Route path="*" element={<Navigate to={intakePaths.deliveries} replace />} />
      </Routes>
    </>
  )
}

const VIEWS: { view: DeliveryView; label: string; count: keyof DeliveryPage['counts']; empty: string }[] = [
  {
    view: 'NEW',
    label: 'Do potwierdzenia',
    count: 'newCount',
    empty: 'Nie ma dostaw do potwierdzenia. Magazynier zgłasza dostawę w aplikacji na telefonie.',
  },
  { view: 'OPEN', label: 'Do wprowadzenia', count: 'open', empty: 'Wszystkie potwierdzone dostawy są wprowadzone.' },
  { view: 'ENTERED', label: 'Wprowadzone', count: 'entered', empty: 'Serwer nie wprowadził jeszcze żadnej dostawy.' },
  { view: 'COST', label: 'Kosztowe', count: 'cost', empty: 'Nie ma dostaw kosztowych.' },
  { view: 'FREE', label: 'Gratis', count: 'free', empty: 'Nie ma gratisów.' },
  { view: 'BASE', label: 'Baza', count: 'base', empty: 'Nie ma dostaw z bazy.' },
  { view: 'CANCELLED', label: 'Anulowane', count: 'cancelled', empty: 'Nie ma anulowanych dostaw.' },
]

const KIND_OPTIONS = [
  { value: 'ALL', label: 'Wszystkie' },
  { value: 'DOCUMENT', label: 'Z dokumentem' },
  { value: 'COURIER', label: 'Kurier' },
  { value: 'INVOICE', label: 'Z faktury KSeF' },
]

const STAGE_OPTIONS = [
  { value: 'ALL', label: 'Wszystkie etapy' },
  { value: 'WAITING_INVOICE', label: 'Czeka na fakturę' },
  { value: 'READY', label: 'Z fakturą, do wprowadzenia' },
  { value: 'PREVIEW', label: 'Podgląd do akceptacji' },
  { value: 'IN_PROGRESS', label: 'Zapis i zamykanie' },
  { value: 'PROBLEM', label: 'Błąd albo ręcznie' },
]

const NO_FILTERS = { from: '', to: '', kind: '', discrepancy: false, temperatureAlert: false, stage: '' } as const

const countFormat = new Intl.NumberFormat('pl-PL')

function DeliveriesView({ store }: { store: StoreSummary }) {
  const [view, setView] = useState<DeliveryView>('NEW')
  const search = useSearchParamText('szukaj')
  const [rest, setRest] = useState<Omit<DeliveryFilters, 'query'>>(NO_FILTERS)
  const filters: DeliveryFilters = { ...rest, query: search.debounced }
  const set = <K extends keyof typeof rest>(key: K, value: (typeof rest)[K]) =>
    setRest((current) => ({ ...current, [key]: value }))
  const filtered =
    search.text.trim() !== '' ||
    rest.from !== '' ||
    rest.to !== '' ||
    rest.kind !== '' ||
    rest.discrepancy ||
    rest.temperatureAlert ||
    (view === 'OPEN' && rest.stage !== '')

  const { data, isPending, isError, refetch, fetchNextPage, hasNextPage, isFetchingNextPage, isPlaceholderData } =
    useIntakeDeliveryPages(store.id, view, filters)
  const loadMoreRef = useLoadMore<HTMLDivElement>(
    () => fetchNextPage(),
    Boolean(hasNextPage) && !isFetchingNextPage,
    data?.pages.length ?? 0,
  )
  const counts = data?.pages[0]?.counts
  const deliveries = data?.pages.flatMap((page) => page.deliveries) ?? []
  const current = VIEWS.find((item) => item.view === view)!

  return (
    <div className="space-y-5">
      <HowTo
        id="delivery-intake"
        title="Jak działa przyjęcie dostaw"
        steps={[
          'Magazynier w aplikacji na telefonie robi zdjęcia dokumentu (każdej strony) i palet. AI odczytuje dostawcę z dokumentu.',
          'Przy kurierze bez dokumentu robi zdjęcie otwartej paczki i wpisuje, co przyszło.',
          'Gdy ilości się nie zgadzają, zaznacza, czy dostawca wystawi korektę, czy fakturę z mniejszą ilością.',
          'Przy towarze chłodzonym i mrożonym wpisuje temperaturę; trafia ona do rejestru temperatur.',
          'Tu druga osoba sprawdza zdjęcia (kliknięcie otwiera podgląd z obrotem i drukiem) i potwierdza dostawę. Serwer sam szuka jej faktury w KSeF.',
          'Kosztowe, gratisy i dostawy z bazy mają osobne zakładki i nie idą do wprowadzenia. Kategorię wybiera magazynier w telefonie, a tu zmienisz ją przyciskiem „Przenieś”.',
          '„Wprowadź” pokazuje podgląd: ceny zakupu, nowe ceny sprzedaży (sugerowana tylko w górę) i pozycje do sprawdzenia.',
          'Po zatwierdzeniu agent zapisuje plik faktury i zmianę cen, a makro zamyka dostawę z wydrukiem.',
        ]}
      />

      <div
        role="radiogroup"
        aria-label="Stan dostaw"
        className="flex gap-1 overflow-x-auto rounded-xl bg-muted p-1 sm:w-fit"
      >
        {VIEWS.map((item) => (
          <button
            key={item.view}
            type="button"
            role="radio"
            aria-checked={view === item.view}
            onClick={() => setView(item.view)}
            className={cn(
              'flex shrink-0 items-center gap-2 rounded-lg px-3.5 py-1.5 text-sm font-medium whitespace-nowrap text-muted-foreground transition-[background-color,color,box-shadow] duration-150 outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50',
              view === item.view && 'bg-background text-foreground shadow-[0_1px_2px_rgb(0_0_0/0.08)]',
            )}
          >
            {item.label}
            {counts && (
              <span className="text-muted-foreground tabular-nums">{countFormat.format(counts[item.count])}</span>
            )}
          </button>
        ))}
      </div>

      <section aria-label="Filtry dostaw" className="space-y-3 rounded-xl border bg-card p-4">
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-[minmax(0,1fr)_auto_auto_auto_auto] xl:items-end">
          <SearchInput
            value={search.text}
            onChange={search.setText}
            placeholder="Szukaj: dostawca, NIP, numer dokumentu, opis, kto zgłosił"
            className="md:col-span-2 xl:col-span-1"
          />
          <DateField
            label="Zgłoszone od"
            value={rest.from}
            onChange={(value) => set('from', value)}
            max={rest.to || undefined}
            shortcuts={[
              { label: 'Dziś', value: todayIso() },
              { label: 'Tydzień temu', value: addDays(todayIso(), -7) },
              { label: 'Miesiąc temu', value: addDays(todayIso(), -30) },
            ]}
            className="xl:w-48"
          />
          <DateField
            label="Zgłoszone do"
            value={rest.to}
            onChange={(value) => set('to', value)}
            min={rest.from || undefined}
            shortcuts={[
              { label: 'Dziś', value: todayIso() },
              { label: 'Wczoraj', value: addDays(todayIso(), -1) },
            ]}
            className="xl:w-48"
          />
          <SelectField
            label="Rodzaj"
            options={KIND_OPTIONS}
            value={rest.kind || 'ALL'}
            onChange={(value) => set('kind', value === 'ALL' ? '' : (value as DeliveryFilters['kind']))}
            className="xl:w-44"
          />
          {view === 'OPEN' && (
            <SelectField
              label="Etap"
              options={STAGE_OPTIONS}
              value={rest.stage || 'ALL'}
              onChange={(value) => set('stage', value === 'ALL' ? '' : (value as DeliveryFilters['stage']))}
              className="xl:w-56"
            />
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <FilterToggle pressed={rest.discrepancy} onChange={(value) => set('discrepancy', value)}>
            Z rozbieżnością
          </FilterToggle>
          <FilterToggle pressed={rest.temperatureAlert} onChange={(value) => set('temperatureAlert', value)}>
            Temperatura poza normą
          </FilterToggle>
          {filtered && (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => {
                search.setText('')
                setRest(NO_FILTERS)
              }}
            >
              <XIcon />
              Wyczyść filtry
            </Button>
          )}
        </div>
      </section>

      {isPending && <LoadingPanel className="h-72 rounded-xl" />}
      {isError && !data && (
        <p className="rounded-xl border bg-card px-5 py-8 text-center text-sm text-muted-foreground">
          Nie udało się wczytać dostaw.{' '}
          <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
            Spróbuj ponownie
          </Button>
        </p>
      )}
      {data && deliveries.length === 0 && (
        <p className="rounded-xl border bg-card px-5 py-10 text-center text-sm text-muted-foreground">
          {filtered ? 'Żadna dostawa nie pasuje do filtrów.' : current.empty}
        </p>
      )}
      {deliveries.length > 0 && (
        <ul
          className={cn('space-y-3 transition-opacity duration-150', isPlaceholderData && 'opacity-60')}
          aria-busy={isPlaceholderData}
        >
          {deliveries.map((delivery) => (
            <DeliveryCard key={delivery.id} storeId={store.id} delivery={delivery} />
          ))}
        </ul>
      )}

      {/* Dojechanie tu dociąga kolejne dostawy. */}
      <div
        ref={loadMoreRef}
        aria-live="polite"
        className="flex min-h-12 items-center justify-center text-sm text-muted-foreground"
      >
        {isFetchingNextPage ? (
          <span className="inline-flex items-center gap-2">
            <LoaderCircleIcon aria-hidden className="size-4 animate-spin" />
            Wczytuję kolejne dostawy…
          </span>
        ) : (
          deliveries.length > 20 && !hasNextPage && `To wszystkie dostawy (${countFormat.format(deliveries.length)}).`
        )}
      </div>
    </div>
  )
}

function FilterToggle({
  pressed,
  onChange,
  children,
}: {
  pressed: boolean
  onChange: (pressed: boolean) => void
  children: ReactNode
}) {
  return (
    <button
      type="button"
      aria-pressed={pressed}
      onClick={() => onChange(!pressed)}
      className={cn(
        'flex h-8 items-center gap-1.5 rounded-lg border px-3 text-sm font-medium transition-[background-color,border-color,color] duration-150 outline-none focus-visible:ring-3 focus-visible:ring-ring/50',
        pressed
          ? 'border-primary bg-primary text-primary-foreground hover:bg-primary-hover'
          : 'border-input bg-background text-muted-foreground hover:bg-muted hover:text-foreground dark:bg-input/30',
      )}
    >
      {pressed && <CheckIcon aria-hidden className="size-3.5" />}
      {children}
    </button>
  )
}

const dateTime = new Intl.DateTimeFormat('pl-PL', {
  weekday: 'short',
  day: 'numeric',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
})
const shortDate = new Intl.DateTimeFormat('pl-PL', { day: '2-digit', month: '2-digit', year: 'numeric' })

const formatTemperature = (value: number) => `${value.toLocaleString('pl-PL', { minimumFractionDigits: 1 })} °C`

function supplierLabel(delivery: IntakeDelivery) {
  return (
    delivery.supplier?.name ?? delivery.supplierName ?? (delivery.kind === 'COURIER' ? 'Kurier' : 'Nieznany dostawca')
  )
}

/** Wprowadzanie trwa albo się skończyło: faktura może już być w programie sklepu, więc kategorii nie zmieniamy. */
const NOT_MOVABLE: DeliveryStage[] = [
  'SAVING',
  'WAITING_ARTICLES',
  'WAITING_PRICES',
  'CLOSE_QUEUED',
  'CLOSING',
  'ENTERED',
]

function DeliveryCard({ storeId, delivery }: { storeId: string; delivery: IntakeDelivery }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const action = useDeliveryAction(storeId)
  const move = useMoveDelivery(storeId)
  const [viewer, setViewer] = useState<string | null>(null)
  const pending = action.isPending ? action.variables?.action : null

  const run = (kind: 'confirm' | 'cancel' | 'restore') =>
    action.mutate(
      { id: delivery.id, action: kind },
      {
        onSuccess: () => {
          if (kind === 'confirm') toast.success(`Potwierdzono dostawę: ${supplierLabel(delivery)}`)
          if (kind === 'restore') toast.success('Przywrócono dostawę')
          if (kind === 'cancel') {
            toast.success('Anulowano dostawę', {
              action: { label: 'Przywróć', onClick: () => run('restore') },
            })
          }
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany'),
      },
    )

  const moveTo = (category: DeliveryCategory, undo?: DeliveryCategory) =>
    move.mutate(
      { id: delivery.id, category },
      {
        onSuccess: () =>
          toast.success(
            CATEGORIES[category].moved,
            undo && { action: { label: 'Cofnij', onClick: () => moveTo(undo) } },
          ),
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się przenieść dostawy'),
      },
    )

  const photos = delivery.photos
  const supplierNip = delivery.supplier?.nip ?? delivery.supplierNip

  return (
    <li className="flex flex-col gap-4 rounded-xl border bg-card p-4 sm:flex-row sm:p-5">
      <div className="flex shrink-0 gap-2">
        {photos.length === 0 && (
          <div className="flex size-24 flex-col items-center justify-center gap-1 rounded-lg bg-muted px-2 text-center text-[0.65rem] text-muted-foreground">
            {delivery.kind === 'INVOICE' ? (
              <>
                <FileTextIcon className="size-5" aria-hidden />
                Faktura z KSeF
              </>
            ) : (
              <ImageOffIcon className="size-5" aria-hidden />
            )}
          </div>
        )}
        {photos.slice(0, 3).map((photo, index) => (
          <button
            key={photo.id}
            type="button"
            onClick={() => photo.path && setViewer(photo.id)}
            disabled={!photo.path}
            aria-label={`Zdjęcie ${index + 1}: ${PHOTO_KINDS[photo.kind]}`}
            className="relative size-24 overflow-hidden rounded-lg bg-muted outline-none focus-visible:ring-3 focus-visible:ring-ring/50 disabled:cursor-default"
          >
            {photo.path ? (
              <img
                src={photo.path}
                alt=""
                loading="lazy"
                className="size-full object-cover"
                style={photo.rotation ? { transform: `rotate(${photo.rotation}deg)` } : undefined}
              />
            ) : (
              <span className="flex size-full flex-col items-center justify-center gap-1 px-2 text-center text-[0.65rem] text-muted-foreground">
                <ImageOffIcon className="size-4" aria-hidden />
                Usunięte po 60 dniach
              </span>
            )}
            {index === 2 && photos.length > 3 && (
              <span className="absolute inset-0 flex items-center justify-center bg-black/55 text-sm font-semibold text-white">
                +{photos.length - 3}
              </span>
            )}
          </button>
        ))}
      </div>

      <div className="min-w-0 flex-1 space-y-2">
        <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
          <h3 className="text-base font-semibold">{supplierLabel(delivery)}</h3>
          {supplierNip && <span className="text-sm text-muted-foreground tabular-nums">NIP {supplierNip}</span>}
          {delivery.supplierRecognized && (
            <span className="text-xs text-muted-foreground">rozpoznany przez AI z dokumentu</span>
          )}
        </div>
        <p className="flex flex-wrap items-center gap-x-2 text-sm text-muted-foreground">
          {delivery.kind === 'COURIER' ? (
            <span>Kurier bez dokumentu</span>
          ) : (
            <span className="flex items-center gap-1.5">
              <FileTextIcon className="size-3.5" aria-hidden />
              {delivery.kind === 'INVOICE' && 'Faktura '}
              {delivery.documentNumber ?? 'Dokument bez odczytanego numeru'}
              {delivery.documentDate && <span>z {shortDate.format(new Date(delivery.documentDate))}</span>}
            </span>
          )}
          <span aria-hidden>·</span>
          <span>
            {delivery.kind === 'INVOICE' ? 'z KSeF' : delivery.createdBy},{' '}
            {dateTime.format(new Date(delivery.createdAt))}
          </span>
        </p>
        {delivery.description && <p className="text-sm">{delivery.description}</p>}

        <div className="flex flex-wrap gap-2">
          {delivery.category !== 'STANDARD' && <Tag tone="info">{CATEGORIES[delivery.category].label}</Tag>}
          {delivery.kind === 'INVOICE' ? (
            <Tag>Bez zgłoszenia: dostawca z faktur (WZ na bieżąco, faktura za całość)</Tag>
          ) : delivery.quantitiesMatch ? (
            <Tag>Ilości zgodne z dokumentem</Tag>
          ) : (
            <Tag tone="warning">
              Rozbieżność:{' '}
              {delivery.discrepancyResolution === 'CORRECTION'
                ? 'dostawca wystawi korektę'
                : 'faktura z mniejszą ilością'}
            </Tag>
          )}
          {delivery.chilledTemperature !== null && (
            <Tag tone={delivery.chilledTemperature > 8 ? 'danger' : undefined}>
              Chłodzone {formatTemperature(delivery.chilledTemperature)}
            </Tag>
          )}
          {delivery.status === 'NEW' && delivery.progress.duplicate && (
            <Tag tone="danger">
              <CopyIcon aria-hidden className="mr-1 inline size-3 align-[-0.1em]" />
              Zgłoszona drugi raz: {duplicateText(delivery.progress.duplicate)}
            </Tag>
          )}
          {delivery.frozenTemperature !== null && (
            <Tag tone={delivery.frozenTemperature > -15 ? 'danger' : undefined}>
              Mrożone {formatTemperature(delivery.frozenTemperature)}
            </Tag>
          )}
        </div>
        {!delivery.quantitiesMatch && delivery.discrepancyNote && (
          <p className="text-sm text-muted-foreground">{delivery.discrepancyNote}</p>
        )}
        {delivery.status === 'CONFIRMED' && delivery.confirmedBy && delivery.confirmedAt && (
          <p className="text-sm text-muted-foreground">
            Potwierdził(a) {delivery.confirmedBy}, {dateTime.format(new Date(delivery.confirmedAt))}
          </p>
        )}
        {delivery.status === 'CONFIRMED' && delivery.category === 'STANDARD' && (
          <DeliveryProgressPanel storeId={storeId} delivery={delivery} />
        )}
        {delivery.category !== 'STANDARD' && delivery.progress.invoice && (
          <p className="text-sm text-muted-foreground">Faktura {delivery.progress.invoice.invoiceNumber}</p>
        )}
        {delivery.status === 'CANCELLED' && delivery.cancelledBy && delivery.cancelledAt && (
          <p className="text-sm text-muted-foreground">
            Anulował(a) {delivery.cancelledBy}, {dateTime.format(new Date(delivery.cancelledAt))}
          </p>
        )}
      </div>

      {canEdit && (
        <div className="flex shrink-0 flex-col gap-2 sm:w-44">
          {delivery.status === 'NEW' && (
            <>
              <Button
                size="lg"
                disabled={!delivery.canConfirm || action.isPending}
                loading={pending === 'confirm'}
                onClick={() => run('confirm')}
              >
                Potwierdź dostawę
              </Button>
              {!delivery.canConfirm && (
                <p className="text-xs text-muted-foreground">Potwierdza inna osoba niż ta, która zgłosiła dostawę.</p>
              )}
              <Button
                variant="outline"
                disabled={action.isPending}
                loading={pending === 'cancel'}
                onClick={() => run('cancel')}
              >
                Anuluj
              </Button>
            </>
          )}
          {delivery.status === 'CONFIRMED' && delivery.progress.stage !== 'ENTERED' && (
            <Button
              variant="outline"
              disabled={action.isPending}
              loading={pending === 'cancel'}
              onClick={() => run('cancel')}
              title="Usuwa dostawę razem z rozpoczętym wprowadzaniem; można ją przywrócić"
            >
              Anuluj dostawę
            </Button>
          )}
          {delivery.status !== 'CANCELLED' && !NOT_MOVABLE.includes(delivery.progress.stage) && (
            <DropdownMenu>
              <DropdownMenuTrigger
                render={
                  <Button variant="outline" disabled={action.isPending} loading={move.isPending}>
                    <FolderInputIcon />
                    Przenieś
                  </Button>
                }
              />
              <DropdownMenuContent align="end" className="w-48">
                {CATEGORY_LIST.filter((category) => category !== delivery.category).map((category) => (
                  <DropdownMenuItem key={category} onClick={() => moveTo(category, delivery.category)}>
                    {CATEGORIES[category].label}
                  </DropdownMenuItem>
                ))}
              </DropdownMenuContent>
            </DropdownMenu>
          )}
          {delivery.status === 'CANCELLED' && (
            <Button variant="outline" loading={pending === 'restore'} onClick={() => run('restore')}>
              Przywróć
            </Button>
          )}
        </div>
      )}

      <PhotoViewer
        storeId={storeId}
        delivery={delivery}
        title={supplierLabel(delivery)}
        photoId={viewer}
        onPhotoChange={setViewer}
        onClose={() => setViewer(null)}
      />
    </li>
  )
}

function Tag({ tone, children }: { tone?: 'info' | 'warning' | 'danger'; children: ReactNode }) {
  return (
    <span
      className={cn(
        'rounded-md px-2 py-0.5 text-xs font-medium',
        tone === undefined && 'bg-muted text-foreground',
        tone === 'info' && 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-50',
        tone === 'warning' && 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-50',
        tone === 'danger' && 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-50',
      )}
    >
      {children}
    </span>
  )
}

function TemperatureRegister({ store }: { store: StoreSummary }) {
  const [from, setFrom] = useState(() => addDays(todayIso(), -30))
  const [to, setTo] = useState(todayIso)
  const { data: rows, isPending, isError, refetch } = useTemperatureRegister(store.id, from, to)
  const pdf = useTemperatureRegisterPdf(store.id)
  const onError = (error: Error) =>
    toast.error(error instanceof ApiError ? error.message : 'Nie udało się utworzyć wydruku')

  return (
    <section className="space-y-3">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <h2 className="text-base font-semibold">
          Temperatury przyjęć{' '}
          {rows && <span className="font-normal text-muted-foreground tabular-nums">{rows.length}</span>}
        </h2>
        <div className="grid w-full gap-2 sm:flex sm:w-auto sm:items-end">
          <DateField label="Od" value={from} onChange={setFrom} max={to} className="sm:w-56" />
          <DateField label="Do" value={to} onChange={setTo} min={from} className="sm:w-56" />
          <Button
            variant="outline"
            size="lg"
            loading={pdf.print.isPending}
            onClick={() => pdf.print.mutate({ from, to }, { onError })}
          >
            <PrinterIcon />
            Drukuj
          </Button>
          <Button
            variant="outline"
            size="lg"
            loading={pdf.download.isPending}
            onClick={() => pdf.download.mutate({ from, to }, { onError })}
            aria-label="Pobierz PDF"
          >
            <DownloadIcon />
            PDF
          </Button>
        </div>
      </div>
      <p className="text-sm text-muted-foreground">Norma przyjęcia: towar chłodzony do 8 °C, mrożony do -15 °C.</p>

      <div className="overflow-hidden rounded-xl border bg-card">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead className="w-44">Data i godzina</TableHead>
              <TableHead>Dostawca</TableHead>
              <TableHead>Dokument</TableHead>
              <TableHead className="text-right">Chłodzone</TableHead>
              <TableHead className="text-right">Mrożone</TableHead>
              <TableHead>Przyjął(a)</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {isPending && <TableSkeletonRows columns={6} />}
            {isError && (
              <TableRow>
                <TableCell colSpan={6} className="py-8 text-center text-sm text-muted-foreground">
                  Nie udało się wczytać rejestru.{' '}
                  <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
                    Spróbuj ponownie
                  </Button>
                </TableCell>
              </TableRow>
            )}
            {rows?.length === 0 && (
              <TableRow>
                <TableCell colSpan={6} className="py-10 text-center text-sm text-muted-foreground">
                  W tym okresie nie zapisano temperatur dostaw.
                </TableCell>
              </TableRow>
            )}
            {rows?.map((row) => (
              <TableRow key={row.id}>
                <TableCell className="tabular-nums">{dateTime.format(new Date(row.createdAt))}</TableCell>
                <TableCell className="font-medium">{supplierLabel(row)}</TableCell>
                <TableCell className="tabular-nums">{row.documentNumber ?? '–'}</TableCell>
                <TemperatureCell value={row.chilledTemperature} alert={(row.chilledTemperature ?? -100) > 8} />
                <TemperatureCell value={row.frozenTemperature} alert={(row.frozenTemperature ?? -100) > -15} />
                <TableCell>{row.createdBy}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </section>
  )
}

function TemperatureCell({ value, alert }: { value: number | null; alert: boolean }) {
  return (
    <TableCell className="text-right tabular-nums">
      {value === null ? (
        '–'
      ) : alert ? (
        <span className="rounded-md bg-red-200 px-1.5 py-0.5 font-semibold text-red-950 dark:bg-red-900/70 dark:text-red-50">
          {formatTemperature(value)} poza normą
        </span>
      ) : (
        formatTemperature(value)
      )}
    </TableCell>
  )
}
