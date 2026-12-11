import { useState, type ReactNode } from 'react'
import { ChevronLeftIcon, ChevronRightIcon, FileTextIcon, ImageOffIcon, PrinterIcon, DownloadIcon } from 'lucide-react'
import { Navigate, Route, Routes } from 'react-router'
import { toast } from 'sonner'

import { DateField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { HowTo } from '@/components/HowTo'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SubNavLink } from '@/components/SubNavLink'
import { TableSkeletonRows } from '@/components/TableSkeleton'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { DeliveryProgressPanel } from '@/features/delivery-intake/DeliveryProgressPanel'
import { IntakeSettingsView } from '@/features/delivery-intake/IntakeSettingsView'
import {
  intakePaths,
  useDeliveryAction,
  useIntakeDeliveries,
  useTemperatureRegister,
  useTemperatureRegisterPdf,
} from '@/features/delivery-intake/api'
import { storeLabel, useCurrentStore } from '@/features/stores/current-store'
import { ApiError } from '@/lib/api'
import { addDays, todayIso } from '@/lib/dates'
import type { IntakeDelivery, StoreSummary } from '@/lib/types'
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

type Filter = 'NEW' | 'OPEN' | 'ENTERED' | 'CANCELLED'

const FILTERS: { status: Filter; label: string; empty: string; match: (delivery: IntakeDelivery) => boolean }[] = [
  {
    status: 'NEW',
    label: 'Do potwierdzenia',
    empty: 'Nie ma dostaw do potwierdzenia. Magazynier zgłasza dostawę w aplikacji na telefonie.',
    match: (delivery) => delivery.status === 'NEW',
  },
  {
    status: 'OPEN',
    label: 'Do wprowadzenia',
    empty: 'Wszystkie potwierdzone dostawy są wprowadzone.',
    match: (delivery) => delivery.status === 'CONFIRMED' && delivery.progress.stage !== 'ENTERED',
  },
  {
    status: 'ENTERED',
    label: 'Wprowadzone',
    empty: 'W ostatnich 30 dniach serwer nie wprowadził dostaw.',
    match: (delivery) => delivery.status === 'CONFIRMED' && delivery.progress.stage === 'ENTERED',
  },
  {
    status: 'CANCELLED',
    label: 'Anulowane',
    empty: 'Nie ma anulowanych dostaw.',
    match: (delivery) => delivery.status === 'CANCELLED',
  },
]

function DeliveriesView({ store }: { store: StoreSummary }) {
  const { data: deliveries, isPending, isError, refetch } = useIntakeDeliveries(store.id)
  const [status, setStatus] = useState<Filter>('NEW')
  const filter = FILTERS.find((item) => item.status === status)!
  const shown = deliveries?.filter(filter.match) ?? []

  return (
    <div className="space-y-5">
      <HowTo
        id="delivery-intake"
        title="Jak działa przyjęcie dostaw"
        steps={[
          'Magazynier w aplikacji na telefonie robi zdjęcie dokumentu i palety. AI odczytuje dostawcę z dokumentu.',
          'Przy kurierze bez dokumentu robi zdjęcie otwartej paczki i wpisuje, co przyszło.',
          'Gdy ilości się nie zgadzają, zaznacza, czy dostawca wystawi korektę, czy fakturę z mniejszą ilością.',
          'Przy towarze chłodzonym i mrożonym wpisuje temperaturę; trafia ona do rejestru temperatur.',
          'Tu druga osoba sprawdza zdjęcia i potwierdza dostawę. Serwer sam szuka jej faktury w KSeF.',
          '„Wprowadź” pokazuje podgląd: ceny zakupu, nowe ceny sprzedaży (sugerowana tylko w górę) i pozycje do sprawdzenia.',
          'Po zatwierdzeniu agent zapisuje plik faktury i zmianę cen, a makro zamyka dostawę z wydrukiem.',
        ]}
      />

      <div
        role="radiogroup"
        aria-label="Stan dostaw"
        className="flex gap-1 overflow-x-auto rounded-xl bg-muted p-1 sm:w-fit"
      >
        {FILTERS.map((item) => {
          const count = deliveries?.filter(item.match).length
          return (
            <button
              key={item.status}
              type="button"
              role="radio"
              aria-checked={status === item.status}
              onClick={() => setStatus(item.status)}
              className={cn(
                'flex shrink-0 items-center gap-2 rounded-lg px-3.5 py-1.5 text-sm font-medium whitespace-nowrap text-muted-foreground transition-[background-color,color,box-shadow] duration-150 outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50',
                status === item.status && 'bg-background text-foreground shadow-[0_1px_2px_rgb(0_0_0/0.08)]',
              )}
            >
              {item.label}
              {count !== undefined && <span className="text-muted-foreground tabular-nums">{count}</span>}
            </button>
          )
        })}
      </div>

      {isPending && <LoadingPanel className="h-72 rounded-xl" />}
      {isError && (
        <p className="rounded-xl border bg-card px-5 py-8 text-center text-sm text-muted-foreground">
          Nie udało się wczytać dostaw.{' '}
          <Button variant="link" className="h-auto p-0" onClick={() => refetch()}>
            Spróbuj ponownie
          </Button>
        </p>
      )}
      {deliveries && shown.length === 0 && (
        <p className="rounded-xl border bg-card px-5 py-10 text-center text-sm text-muted-foreground">{filter.empty}</p>
      )}
      {shown.length > 0 && (
        <ul className="space-y-3">
          {shown.map((delivery) => (
            <DeliveryCard key={delivery.id} storeId={store.id} delivery={delivery} />
          ))}
        </ul>
      )}
    </div>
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

function DeliveryCard({ storeId, delivery }: { storeId: string; delivery: IntakeDelivery }) {
  const canEdit = useCan('DELIVERY_INTAKE', 'EDIT')
  const action = useDeliveryAction(storeId)
  const [viewer, setViewer] = useState<number | null>(null)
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

  const photos = delivery.photos
  const supplierNip = delivery.supplier?.nip ?? delivery.supplierNip

  return (
    <li className="flex flex-col gap-4 rounded-xl border bg-card p-4 sm:flex-row sm:p-5">
      <div className="flex shrink-0 gap-2">
        {photos.length === 0 && (
          <div className="flex size-24 items-center justify-center rounded-lg bg-muted text-muted-foreground">
            <ImageOffIcon className="size-5" aria-hidden />
          </div>
        )}
        {photos.slice(0, 3).map((photo, index) => (
          <button
            key={photo.id}
            type="button"
            onClick={() => photo.path && setViewer(index)}
            disabled={!photo.path}
            aria-label={`Zdjęcie ${index + 1}: ${PHOTO_KINDS[photo.kind]}`}
            className="relative size-24 overflow-hidden rounded-lg bg-muted outline-none focus-visible:ring-3 focus-visible:ring-ring/50 disabled:cursor-default"
          >
            {photo.path ? (
              <img src={photo.path} alt="" loading="lazy" className="size-full object-cover" />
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
              {delivery.documentNumber ?? 'Dokument bez odczytanego numeru'}
              {delivery.documentDate && <span>z {shortDate.format(new Date(delivery.documentDate))}</span>}
            </span>
          )}
          <span aria-hidden>·</span>
          <span>
            {delivery.createdBy}, {dateTime.format(new Date(delivery.createdAt))}
          </span>
        </p>
        {delivery.description && <p className="text-sm">{delivery.description}</p>}

        <div className="flex flex-wrap gap-2">
          {delivery.quantitiesMatch ? (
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
        {delivery.status === 'CONFIRMED' && <DeliveryProgressPanel storeId={storeId} delivery={delivery} />}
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
          {delivery.status === 'CANCELLED' && (
            <Button variant="outline" loading={pending === 'restore'} onClick={() => run('restore')}>
              Przywróć
            </Button>
          )}
        </div>
      )}

      <PhotoViewer delivery={delivery} index={viewer} onIndexChange={setViewer} onClose={() => setViewer(null)} />
    </li>
  )
}

const PHOTO_KINDS = { DOCUMENT: 'dokument', PALLET: 'paleta', PARCEL: 'paczka' } as const

function Tag({ tone, children }: { tone?: 'warning' | 'danger'; children: ReactNode }) {
  return (
    <span
      className={cn(
        'rounded-md px-2 py-0.5 text-xs font-medium',
        tone === undefined && 'bg-muted text-foreground',
        tone === 'warning' && 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-50',
        tone === 'danger' && 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-50',
      )}
    >
      {children}
    </span>
  )
}

function PhotoViewer({
  delivery,
  index,
  onIndexChange,
  onClose,
}: {
  delivery: IntakeDelivery
  index: number | null
  onIndexChange: (index: number) => void
  onClose: () => void
}) {
  const photos = delivery.photos.filter((photo) => photo.path !== null)
  const current = index === null ? null : (photos[Math.min(index, photos.length - 1)] ?? null)
  const position = current ? photos.indexOf(current) : 0
  return (
    <Dialog open={current !== null} onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="gap-4 p-4 sm:max-w-4xl">
        <DialogHeader>
          <DialogTitle>{supplierLabel(delivery)}</DialogTitle>
          <DialogDescription>
            {current && `Zdjęcie ${position + 1} z ${photos.length}: ${PHOTO_KINDS[current.kind]}`}
          </DialogDescription>
        </DialogHeader>
        {current && (
          <img src={current.path!} alt="" className="max-h-[70vh] w-full rounded-lg bg-muted object-contain" />
        )}
        {photos.length > 1 && (
          <div className="flex justify-between">
            <Button
              variant="outline"
              disabled={position === 0}
              onClick={() => onIndexChange(position - 1)}
              aria-label="Poprzednie zdjęcie"
            >
              <ChevronLeftIcon />
              Poprzednie
            </Button>
            <Button
              variant="outline"
              disabled={position === photos.length - 1}
              onClick={() => onIndexChange(position + 1)}
              aria-label="Następne zdjęcie"
            >
              Następne
              <ChevronRightIcon />
            </Button>
          </div>
        )}
      </DialogContent>
    </Dialog>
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
