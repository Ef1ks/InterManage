import { useDeferredValue, useMemo, useState } from 'react'
import { BuildingIcon, CheckIcon, ClockIcon, RefreshCwIcon, SettingsIcon, TriangleAlertIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { NomenclatureTreeField, SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { useCan } from '@/features/auth/api'
import { countFormat } from '@/features/documents/format'
import { useSalesNomenclatures } from '@/features/sales/api'
import { useCurrentStore } from '@/features/stores/current-store'
import { OfferCartBar } from '@/features/supplier-offers/OfferCartBar'
import { OfferOrders } from '@/features/supplier-offers/OfferOrders'
import { OfferSendersDialog } from '@/features/supplier-offers/OfferSendersDialog'
import { OfferSettingsDialog } from '@/features/supplier-offers/OfferSettingsDialog'
import { OfferTable } from '@/features/supplier-offers/OfferTable'
import {
  useFetchOfferMail,
  useOfferItems,
  useSupplierOffers,
  type OfferItemFilter,
  type OfferSort,
  type SupplierOfferList,
} from '@/features/supplier-offers/api'
import { OFFER_COLUMNS, useOfferColumns } from '@/features/supplier-offers/columns'
import { offerDate } from '@/features/supplier-offers/format'
import { ApiError } from '@/lib/api'
import { useLoadMore } from '@/lib/use-load-more'
import { useSearchParamText } from '@/lib/use-search-param-text'
import { cn } from '@/lib/utils'

const VIEWS = [
  { value: 'towary', label: 'Towary' },
  { value: 'historia', label: 'Historia zamówień' },
] as const

const KNOWN: { value: OfferItemFilter['known']; label: string }[] = [
  { value: 'ALL', label: 'Wszystkie' },
  { value: 'KNOWN', label: 'Mamy w kartotece' },
  { value: 'NEW', label: 'Nowe u nas' },
]

const CADENCIER: { value: OfferItemFilter['cadencier']; label: string }[] = [
  { value: 'HIDE', label: 'Bez cadencier' },
  { value: 'ALL', label: 'Z cadencier' },
  { value: 'ONLY', label: 'Tylko cadencier' },
]

const DEALS: { value: OfferItemFilter['deals']; label: string }[] = [
  { value: 'ALL', label: 'Każda cena' },
  { value: 'ONLY', label: 'Na przecenie' },
  { value: 'WITHOUT', label: 'Bez przecen' },
]

const SORTS = new Set<string>(['NAME', ...Object.values(OFFER_COLUMNS).flatMap((column) => column.sort ?? [])])

/** Kolumny, które po pierwszym kliknięciu mają sens od najmniejszej wartości; reszta idzie od największej. */
const ASCENDING_FIRST = new Set<OfferSort>(['NAME', 'NET_PRICE', 'LAST_PRICE', 'DIFFERENCE'])

/**
 * Zamawiacz: towary wszystkich hurtowni na jednej liście obok naszych cen zakupu, stanu i rotacji oraz danych
 * zaprzyjaźnionych sklepów, z koszykiem na dole i historią złożonych zamówień.
 */
export function SupplierOffersPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Oferty hurtowni" />
        <FullPageMessage title="Brak sklepu" description="Wybierz sklep, żeby zamawiać z ofert hurtowni." inline />
      </>
    )
  }
  return <OffersView key={store.id} storeId={store.id} />
}

/** Zmiana kilku parametrów adresu naraz; `null` usuwa parametr. */
function useParamsUpdate() {
  const [params, setParams] = useSearchParams()
  const update = (changes: Record<string, string | string[] | null>) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        for (const [name, value] of Object.entries(changes)) {
          next.delete(name)
          for (const one of Array.isArray(value) ? value : value == null ? [] : [value]) next.append(name, one)
        }
        return next
      },
      { replace: true },
    )
  return [params, update] as const
}

function OffersView({ storeId }: { storeId: string }) {
  const canEdit = useCan('SUPPLIER_OFFERS', 'EDIT')
  const list = useSupplierOffers(storeId)
  const fetchMail = useFetchOfferMail(storeId)
  const [sendersOpen, setSendersOpen] = useState(false)
  const [settingsOpen, setSettingsOpen] = useState(false)
  const [params, update] = useParamsUpdate()
  const history = params.get('widok') === 'historia'

  const fetchNow = () =>
    fetchMail.mutate(undefined, {
      onSuccess: ({ fetched, handled, retried }) =>
        toast.success(
          fetched === 0 && retried === 0
            ? 'Nie ma nowych ofert w skrzynce.'
            : `Nowe maile: ${fetched}, wczytane oferty: ${handled + retried}.`,
        ),
      onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się odświeżyć poczty.'),
    })

  return (
    <>
      {/* Tabela ma dużo kolumn: strona zajmuje całą szerokość okna, nie 72 rem jak zwykłe strony. */}
      <span data-wide-page hidden />
      <PageHeader
        title="Oferty hurtowni"
        description="Porównaj ceny hurtowni z naszymi zakupami i zaprzyjaźnionymi sklepami, zbierz koszyk i zrób zamówienie."
        actions={
          list.data && (
            <>
              <Button variant="outline" onClick={() => setSendersOpen(true)}>
                <BuildingIcon />
                Hurtownie
                {canEdit && list.data.unknownSenders.length > 0 && (
                  <span className="ml-0.5 rounded-full bg-brand px-1.5 text-xs font-semibold text-white tabular-nums">
                    {list.data.unknownSenders.length}
                  </span>
                )}
              </Button>
              {canEdit && (
                <Button variant="outline" onClick={() => setSettingsOpen(true)}>
                  <SettingsIcon />
                  Ustawienia
                </Button>
              )}
              {canEdit && list.data.inboxConfigured && (
                <Button variant="outline" onClick={fetchNow} loading={fetchMail.isPending}>
                  <RefreshCwIcon />
                  Odśwież pocztę
                </Button>
              )}
            </>
          )
        }
      />
      {list.data && (
        <>
          <OfferSendersDialog
            storeId={storeId}
            open={sendersOpen}
            onOpenChange={setSendersOpen}
            senders={list.data.senders}
            unknownSenders={list.data.unknownSenders}
            canEdit={canEdit}
          />
          <OfferSettingsDialog
            storeId={storeId}
            open={settingsOpen}
            onOpenChange={setSettingsOpen}
            settings={list.data.settings}
          />
        </>
      )}

      {list.isError ? (
        <FullPageMessage
          title="Nie udało się wczytać ofert"
          action={{ label: 'Spróbuj ponownie', onClick: () => list.refetch() }}
          inline
        />
      ) : list.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : (
        <>
          <div className="mb-4">
            <SegmentedField
              label="Widok"
              options={[...VIEWS]}
              value={history ? 'historia' : 'towary'}
              onChange={(value) => update({ widok: value === 'historia' ? value : null, zamowienie: null })}
            />
          </div>
          {history ? (
            <OfferOrders
              storeId={storeId}
              orderId={params.get('zamowienie')}
              onOpen={(id) => update({ zamowienie: id })}
            />
          ) : list.data.offers.length === 0 ? (
            <NoOffers list={list.data} canEdit={canEdit} onAdd={() => setSendersOpen(true)} />
          ) : (
            <OfferItems storeId={storeId} list={list.data} />
          )}
          {!history && <OfferCartBar storeId={storeId} onHistory={() => update({ widok: 'historia' })} />}
        </>
      )}
    </>
  )
}

function NoOffers({ list, canEdit, onAdd }: { list: SupplierOfferList; canEdit: boolean; onAdd: () => void }) {
  return (
    <Card className="items-center gap-3 px-6 py-12 text-center">
      <p className="font-medium">Nie ma jeszcze ofert</p>
      <p className="max-w-md text-sm text-muted-foreground">
        {!list.inboxConfigured
          ? 'Skrzynka na oferty nie jest jeszcze podłączona na serwerze.'
          : list.senders.length === 0
            ? 'Dodaj adresy hurtowni, od których mają się wczytywać oferty.'
            : 'Oferta pojawi się tutaj kilka minut po tym, jak hurtownia wyśle maila na skrzynkę ofert.'}
      </p>
      {canEdit && list.senders.length === 0 && (
        <Button onClick={onAdd}>
          <BuildingIcon />
          Dodaj hurtownię
        </Button>
      )}
    </Card>
  )
}

function OfferItems({ storeId, list }: { storeId: string; list: SupplierOfferList }) {
  const [params, update] = useParamsUpdate()
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const nomenclatures = useSalesNomenclatures(storeId)
  const { columns, save, custom, reset } = useOfferColumns()

  const sortParam = params.get('sort')
  const filter: OfferItemFilter = {
    query: useDeferredValue(params.get('szukaj') ?? '').trim(),
    nomenclatures: params.getAll('rejon'),
    senders: params.getAll('hurtownia').filter((id) => list.senders.some((sender) => sender.id === id)),
    cadencier: CADENCIER.find((option) => option.value === params.get('cadencier'))?.value ?? 'HIDE',
    known: KNOWN.find((option) => option.value === params.get('towary'))?.value ?? 'ALL',
    deals: DEALS.find((option) => option.value === params.get('przecena'))?.value ?? 'ALL',
    sort: sortParam && SORTS.has(sortParam) ? (sortParam as OfferSort) : 'ROTATION',
    descending: params.get('kierunek') !== 'rosnaco',
  }
  const items = useOfferItems(storeId, filter)
  const rows = useMemo(() => items.data?.pages.flatMap((page) => page.items) ?? [], [items.data])
  const first = items.data?.pages[0]
  const names = useMemo(
    () => new Map(nomenclatures.data?.map((option) => [option.code, option.name])),
    [nomenclatures.data],
  )
  const more = useLoadMore<HTMLDivElement>(
    () => void items.fetchNextPage(),
    items.hasNextPage && !items.isFetchingNextPage && !items.isPlaceholderData,
    rows.length,
  )

  const onSort = (sort: OfferSort) => {
    const descending = sort === filter.sort ? !filter.descending : !ASCENDING_FIRST.has(sort)
    update({ sort, kierunek: descending ? null : 'rosnaco' })
  }
  const toggleSender = (id: string) =>
    update({
      hurtownia: filter.senders.includes(id) ? filter.senders.filter((one) => one !== id) : [...filter.senders, id],
    })
  const filtered =
    filter.query !== '' ||
    filter.nomenclatures.length > 0 ||
    filter.senders.length > 0 ||
    filter.known !== 'ALL' ||
    filter.deals !== 'ALL' ||
    filter.cadencier !== 'HIDE'
  const clear = () => {
    setQuery('')
    update({ szukaj: null, rejon: null, hurtownia: null, towary: null, przecena: null, cadencier: null })
  }

  return (
    <>
      <SenderStrip list={list} selected={filter.senders} onToggle={toggleSender} />
      <div className="mb-3 grid gap-3 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
        <SearchInput
          className="w-full self-start [&_input]:h-12"
          value={query}
          onChange={setQuery}
          placeholder="Szukaj: słowa z nazwy, EAN, nr hurtowni, ITM8"
        />
        <NomenclatureTreeField
          label="Nomenklatura"
          hideLabel
          options={nomenclatures.data}
          loading={nomenclatures.isPending}
          value={filter.nomenclatures}
          onChange={(codes) => update({ rejon: codes })}
          placeholder="Wszystkie rejony, rodziny i podrodziny"
        />
      </div>
      <div className="mb-3 flex flex-wrap items-center gap-x-3 gap-y-2">
        <SegmentedField
          label="Towary"
          options={KNOWN}
          value={filter.known}
          onChange={(value) => update({ towary: value === 'ALL' ? null : value })}
        />
        <SegmentedField
          label="Cadencier"
          options={CADENCIER}
          value={filter.cadencier}
          onChange={(value) => update({ cadencier: value === 'HIDE' ? null : value })}
        />
        <SegmentedField
          label="Przecena"
          options={DEALS.map((option) =>
            option.value === 'ONLY' && first
              ? { ...option, label: `${option.label} (${countFormat.format(first.deals)})` }
              : option,
          )}
          value={filter.deals}
          onChange={(value) => update({ przecena: value === 'ALL' ? null : value })}
        />
        {filtered && (
          <Button variant="ghost" onClick={clear}>
            Wyczyść filtry
          </Button>
        )}
        {custom && (
          <Button variant="ghost" onClick={reset}>
            Domyślne kolumny
          </Button>
        )}
        {first && (
          <span className="text-sm text-muted-foreground tabular-nums sm:ml-auto" aria-live="polite">
            Towary: {countFormat.format(first.total)}
            {first.hiddenCadencier > 0 && ` · ukryte z cadencier: ${countFormat.format(first.hiddenCadencier)}`}
          </span>
        )}
      </div>

      {items.isError && rows.length === 0 ? (
        <FullPageMessage
          title="Nie udało się wczytać towarów"
          action={{ label: 'Spróbuj ponownie', onClick: () => items.refetch() }}
          inline
        />
      ) : items.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : rows.length === 0 ? (
        <Card className="items-center gap-3 px-6 py-12 text-center">
          <p className="font-medium">Żaden towar nie pasuje</p>
          {first && first.hiddenCadencier > 0 ? (
            <>
              <p className="text-sm text-muted-foreground">
                Pasujące towary są w cadencier i nie są tańsze od bazy o {list.settings.baseDiscountPercent}%:{' '}
                {countFormat.format(first.hiddenCadencier)}.
              </p>
              <Button variant="outline" onClick={() => update({ cadencier: 'ALL' })}>
                Pokaż z cadencier
              </Button>
            </>
          ) : (
            filtered && (
              <Button variant="outline" onClick={clear}>
                Wyczyść filtry
              </Button>
            )
          )}
        </Card>
      ) : (
        <Card
          className={cn('overflow-clip py-0 transition-opacity duration-150', items.isPlaceholderData && 'opacity-60')}
        >
          <OfferTable
            storeId={storeId}
            items={rows}
            columns={columns}
            onColumns={save}
            sort={filter.sort}
            descending={filter.descending}
            onSort={onSort}
            subfamilyNames={names}
          />
        </Card>
      )}
      {items.isFetchNextPageError ? (
        <div className="py-4 text-center">
          <Button variant="outline" onClick={() => void items.fetchNextPage()}>
            Nie udało się doczytać listy. Spróbuj ponownie
          </Button>
        </div>
      ) : (
        items.hasNextPage && (
          <div ref={more} className="py-4 text-center text-sm text-muted-foreground">
            Wczytuję kolejne towary…
          </div>
        )
      )}
    </>
  )
}

/** Hurtownie ze stanem dzisiejszej oferty i tym, co w niej nowe; klik zawęża listę do wybranych. */
function SenderStrip({
  list,
  selected,
  onToggle,
}: {
  list: SupplierOfferList
  selected: string[]
  onToggle: (id: string) => void
}) {
  return (
    <div className="mb-4 flex flex-wrap gap-2" role="group" aria-label="Hurtownie na liście">
      {list.senders.map((sender) => {
        const offer = list.offers.find((one) => one.senderId === sender.id)
        const on = selected.includes(sender.id)
        const changes = offer && [
          offer.newCount ? `nowe ${countFormat.format(offer.newCount)}` : null,
          offer.deactivatedCount ? `wycofane ${countFormat.format(offer.deactivatedCount)}` : null,
          offer.priceChangedCount ? `zmiany cen ${countFormat.format(offer.priceChangedCount)}` : null,
        ]
        const Icon = sender.receivedToday ? CheckIcon : ClockIcon
        return (
          <button
            key={sender.id}
            type="button"
            aria-pressed={on}
            onClick={() => onToggle(sender.id)}
            className={cn(
              'flex items-start gap-2 rounded-lg border bg-card px-3 py-2 text-left text-sm transition-[background-color,border-color] duration-150 outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/50',
              on && 'border-foreground bg-muted',
            )}
          >
            <Icon
              aria-hidden
              className={cn('mt-0.5 size-4 shrink-0', sender.receivedToday ? 'text-success' : 'text-muted-foreground')}
            />
            <span>
              <span className="block font-medium">{sender.name}</span>
              <span className="block text-xs text-muted-foreground tabular-nums">
                {sender.receivedToday
                  ? 'dzisiejsza oferta'
                  : offer
                    ? `czekamy na dzisiejszą, ostatnia ${offerDate.format(new Date(offer.offeredAt))}`
                    : 'jeszcze nie przysłała oferty'}
                {changes?.some(Boolean) && ` · ${changes.filter(Boolean).join(', ')}`}
              </span>
              {offer?.partial && (
                <span className="mt-0.5 flex items-center gap-1 text-xs text-amber-800 dark:text-amber-200">
                  <TriangleAlertIcon aria-hidden className="size-3.5" />
                  Krótszy plik niż zwykle ({countFormat.format(offer.lineCount)}), pozostałe towary zostały na liście
                </span>
              )}
            </span>
          </button>
        )
      })}
    </div>
  )
}
