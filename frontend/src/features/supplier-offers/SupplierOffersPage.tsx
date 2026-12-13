import { useDeferredValue, useMemo, useState } from 'react'
import { BuildingIcon, CheckIcon, ClockIcon, ImageOffIcon, RefreshCwIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form'
import { FullPageMessage } from '@/components/FullPageMessage'
import { LoadingPanel } from '@/components/LoadingPanel'
import { PageHeader } from '@/components/PageHeader'
import { SearchInput } from '@/components/SearchInput'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useCan } from '@/features/auth/api'
import { formatPercent, formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { useCurrentStore } from '@/features/stores/current-store'
import { OfferSendersDialog } from '@/features/supplier-offers/OfferSendersDialog'
import {
  useFetchOfferMail,
  useSupplierOffer,
  useSupplierOffers,
  type OfferSender,
  type SupplierOfferLine,
  type SupplierOfferSummary,
} from '@/features/supplier-offers/api'
import { ApiError } from '@/lib/api'
import { matchesSearch } from '@/lib/search'
import { cn } from '@/lib/utils'
import { useSearchParamText } from '@/lib/use-search-param-text'

type Scope = 'all' | 'known' | 'new'

const SCOPES: { value: Scope; label: string }[] = [
  { value: 'all', label: 'Wszystkie' },
  { value: 'known', label: 'W kartotece' },
  { value: 'new', label: 'Nowe' },
]

const SCOPE_PARAM: Record<Scope, string | null> = { all: null, known: 'kartoteka', new: 'nowe' }

const offerDate = new Intl.DateTimeFormat('pl-PL', {
  weekday: 'short',
  day: 'numeric',
  month: 'long',
  hour: '2-digit',
  minute: '2-digit',
})

/**
 * Oferty hurtowni z maili na skrzynkę ofert: tylko od hurtowni z listy, sprawdzanej od 6:00 co 20 minut, dopóki każda nie
 * przyśle dzisiejszej oferty. Każda pozycja ma zdjęcie po EAN-ie (także towaru, którego nie ma w kartotece)
 * i porównanie ceny netto z ceną zakupu z kartoteki sklepu.
 */
export function SupplierOffersPage() {
  const store = useCurrentStore()
  if (!store) {
    return (
      <>
        <PageHeader title="Oferty hurtowni" />
        <FullPageMessage
          title="Brak sklepu"
          description="Wybierz sklep, żeby porównać oferty z jego kartoteką."
          inline
        />
      </>
    )
  }
  return <OffersView key={store.id} storeId={store.id} />
}

function OffersView({ storeId }: { storeId: string }) {
  const canEdit = useCan('SUPPLIER_OFFERS', 'EDIT')
  const list = useSupplierOffers(storeId)
  const [sendersOpen, setSendersOpen] = useState(false)
  const fetchMail = useFetchOfferMail(storeId)
  const [params, setParams] = useSearchParams()
  const offers = list.data?.offers ?? []
  const selectedId = params.get('oferta') ?? offers[0]?.id ?? null

  const select = (id: string) =>
    setParams(
      (current) => {
        const next = new URLSearchParams(current)
        next.set('oferta', id)
        return next
      },
      { replace: true },
    )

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
      <PageHeader
        title="Oferty hurtowni"
        description="Oferty z maili od hurtowni: zdjęcia towarów, ceny netto i porównanie z kartoteką sklepu."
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

      {list.data && list.data.senders.length > 0 && <SendersStrip senders={list.data.senders} />}
      {list.data && (
        <OfferSendersDialog
          storeId={storeId}
          open={sendersOpen}
          onOpenChange={setSendersOpen}
          senders={list.data.senders}
          unknownSenders={list.data.unknownSenders}
          canEdit={canEdit}
        />
      )}

      {list.isError ? (
        <FullPageMessage
          title="Nie udało się wczytać ofert"
          action={{ label: 'Spróbuj ponownie', onClick: () => list.refetch() }}
          inline
        />
      ) : list.isPending ? (
        <LoadingPanel className="h-96 rounded-xl" />
      ) : offers.length === 0 ? (
        <Card className="items-center gap-3 px-6 py-12 text-center">
          <p className="font-medium">Nie ma jeszcze ofert</p>
          <p className="max-w-md text-sm text-muted-foreground">
            {!list.data.inboxConfigured
              ? 'Skrzynka na oferty nie jest jeszcze podłączona na serwerze.'
              : list.data.senders.length === 0
                ? 'Dodaj adresy hurtowni, od których mają się wczytywać oferty.'
                : 'Oferta pojawi się tutaj kilka minut po tym, jak hurtownia wyśle maila na skrzynkę ofert.'}
          </p>
          {canEdit && list.data.senders.length === 0 && (
            <Button onClick={() => setSendersOpen(true)}>
              <BuildingIcon />
              Dodaj hurtownię
            </Button>
          )}
        </Card>
      ) : (
        <div className="flex flex-col gap-4 lg:flex-row lg:items-start">
          <OfferList offers={offers} selectedId={selectedId} onSelect={select} />
          <div className="min-w-0 flex-1">{selectedId && <OfferLines storeId={storeId} offerId={selectedId} />}</div>
        </div>
      )}
    </>
  )
}

/** Stan dzisiejszych ofert: która hurtownia już przysłała, na którą jeszcze czekamy. */
function SendersStrip({ senders }: { senders: OfferSender[] }) {
  return (
    <div className="mb-4 flex flex-wrap items-center gap-2 text-sm">
      {senders.map((sender) => (
        <span
          key={sender.id}
          className={cn(
            'inline-flex items-center gap-1.5 rounded-full border px-3 py-1',
            sender.receivedToday ? 'border-transparent bg-success/15 text-success' : 'bg-card text-muted-foreground',
          )}
        >
          {sender.receivedToday ? (
            <CheckIcon className="size-3.5" aria-hidden />
          ) : (
            <ClockIcon className="size-3.5" aria-hidden />
          )}
          <span className="font-medium text-foreground">{sender.name}</span>
          {sender.receivedToday ? 'dzisiejsza oferta jest' : 'czekamy na dzisiejszą'}
        </span>
      ))}
    </div>
  )
}

function OfferList({
  offers,
  selectedId,
  onSelect,
}: {
  offers: SupplierOfferSummary[]
  selectedId: string | null
  onSelect: (id: string) => void
}) {
  return (
    <Card className="gap-0 py-1 lg:sticky lg:top-4 lg:w-72 lg:shrink-0">
      <ul className="flex max-h-48 flex-col overflow-y-auto lg:max-h-[calc(100svh-12rem)]">
        {offers.map((offer) => (
          <li key={offer.id}>
            <button
              type="button"
              onClick={() => onSelect(offer.id)}
              aria-current={offer.id === selectedId ? 'true' : undefined}
              className={cn(
                'flex w-full flex-col items-start gap-0.5 px-4 py-2.5 text-left transition-colors hover:bg-muted focus-visible:bg-muted focus-visible:outline-none',
                offer.id === selectedId && 'bg-muted',
              )}
            >
              <span className="text-sm font-medium first-letter:uppercase">
                {offerDate.format(new Date(offer.offeredAt))}
              </span>
              <span className="w-full truncate text-xs text-muted-foreground">
                {offer.senderName ?? offer.senderEmail ?? offer.fileName} · {offer.lineCount} poz.
              </span>
            </button>
          </li>
        ))}
      </ul>
    </Card>
  )
}

function OfferLines({ storeId, offerId }: { storeId: string; offerId: string }) {
  const offer = useSupplierOffer(storeId, offerId)
  const [params, setParams] = useSearchParams()
  const { text: query, setText: setQuery } = useSearchParamText('szukaj')
  const deferredQuery = useDeferredValue(query)
  const scope: Scope =
    params.get('pozycje') === 'kartoteka' ? 'known' : params.get('pozycje') === 'nowe' ? 'new' : 'all'
  const [photo, setPhoto] = useState<SupplierOfferLine | null>(null)

  const lines = offer.data?.lines
  const visible = useMemo(
    () =>
      (lines ?? []).filter(
        (line) =>
          (scope === 'all' || (scope === 'known') === !!line.article) &&
          matchesSearch(
            [line.name, line.ean, line.supplierCode, line.article?.itm8, line.article?.name],
            deferredQuery,
          ),
      ),
    [lines, scope, deferredQuery],
  )

  if (offer.isError) {
    return (
      <FullPageMessage
        title="Nie udało się wczytać oferty"
        action={{ label: 'Spróbuj ponownie', onClick: () => offer.refetch() }}
        inline
      />
    )
  }
  if (offer.isPending) return <LoadingPanel className="h-96 rounded-xl" />

  const known = offer.data.lines.filter((line) => line.article).length

  return (
    <>
      <div className="mb-3 flex flex-wrap items-center gap-x-4 gap-y-2">
        <SearchInput
          className="w-full sm:w-80"
          value={query}
          onChange={setQuery}
          placeholder="Szukaj: nazwa, EAN, nr hurtowni, ITM8"
        />
        <SegmentedField
          label="Pozycje oferty"
          options={SCOPES.map((option) => ({
            ...option,
            label:
              option.value === 'known'
                ? `W kartotece (${known})`
                : option.value === 'new'
                  ? `Nowe (${offer.data.lines.length - known})`
                  : option.label,
          }))}
          value={scope}
          onChange={(value) =>
            setParams(
              (current) => {
                const next = new URLSearchParams(current)
                const param = SCOPE_PARAM[value]
                if (param) next.set('pozycje', param)
                else next.delete('pozycje')
                return next
              },
              { replace: true },
            )
          }
        />
        <span className="text-sm text-muted-foreground tabular-nums">
          {visible.length === offer.data.lines.length
            ? `${offer.data.lines.length} pozycji`
            : `${visible.length} z ${offer.data.lines.length}`}
        </span>
      </div>

      <Card className="py-0">
        <Table>
          <TableHeader>
            <TableRow className="hover:bg-transparent">
              <TableHead className="w-20 pl-4">
                <span className="sr-only">Zdjęcie</span>
              </TableHead>
              <TableHead>Towar</TableHead>
              <TableHead className="text-right">VAT</TableHead>
              <TableHead className="text-right">W opak.</TableHead>
              <TableHead className="text-right">Cena netto zł</TableHead>
              <TableHead className="text-right">Zakup w kartotece zł</TableHead>
              <TableHead className="w-12 pr-4">
                <span className="sr-only">Statystyki</span>
              </TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {visible.length === 0 ? (
              <TableRow className="hover:bg-transparent">
                <TableCell colSpan={7} className="py-8 text-center text-sm text-muted-foreground">
                  {deferredQuery ? `Żadna pozycja nie pasuje do „${deferredQuery}”.` : 'Brak pozycji w tej grupie.'}
                </TableCell>
              </TableRow>
            ) : (
              visible.map((line) => <OfferRow key={line.position} line={line} onPhoto={() => setPhoto(line)} />)
            )}
          </TableBody>
        </Table>
      </Card>

      <Dialog open={!!photo} onOpenChange={(open) => !open && setPhoto(null)}>
        <DialogContent className="gap-4 p-6 sm:max-w-xl">
          {photo?.photoUrl && (
            <>
              <DialogHeader>
                <DialogTitle>{photo.name}</DialogTitle>
                <DialogDescription>EAN {photo.ean}</DialogDescription>
              </DialogHeader>
              <img src={photo.photoUrl} alt={photo.name} className="max-h-[70svh] w-full rounded-lg object-contain" />
            </>
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

function OfferRow({ line, onPhoto }: { line: SupplierOfferLine; onPhoto: () => void }) {
  const purchase = line.article?.purchasePrice ?? null
  const difference =
    purchase != null && purchase > 0 && line.netPrice != null ? ((line.netPrice - purchase) / purchase) * 100 : null
  const details = [line.ean && `EAN ${line.ean}`, line.supplierCode && `nr ${line.supplierCode}`, line.unit]

  return (
    <TableRow>
      <TableCell className="py-2 pl-4">
        <OfferPhoto line={line} onOpen={onPhoto} />
      </TableCell>
      <TableCell className="max-w-[28rem] py-2 whitespace-normal">
        <div className="font-medium">{line.name}</div>
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground tabular-nums">
          <span>{details.filter(Boolean).join(' · ')}</span>
          {line.deposit && (
            <Badge variant="outline" className="h-5 px-1.5 text-[0.6875rem]">
              Kaucja
            </Badge>
          )}
          {line.article ? (
            <span className="truncate">
              ITM8 {line.article.itm8} · {line.article.name}
            </span>
          ) : (
            <Badge className="h-5 bg-info/15 px-1.5 text-[0.6875rem] text-info">Nowy</Badge>
          )}
        </div>
      </TableCell>
      <TableCell className="text-right tabular-nums">{line.vatRate != null ? `${line.vatRate}%` : '—'}</TableCell>
      <TableCell className="text-right tabular-nums">
        {line.packSize != null ? formatQuantity(line.packSize) : '—'}
      </TableCell>
      <TableCell className="text-right font-medium tabular-nums">
        {line.netPrice != null ? formatPrice(line.netPrice) : '—'}
      </TableCell>
      <TableCell className="text-right tabular-nums">
        {purchase != null ? (
          <>
            <div>{formatPrice(purchase)}</div>
            {difference != null && Math.abs(difference) >= 0.005 && (
              <div className={cn('text-xs font-medium', difference < 0 ? 'text-success' : 'text-destructive')}>
                {difference > 0 ? '+' : '−'}
                {formatPercent(Math.abs(difference))}
              </div>
            )}
          </>
        ) : (
          <span className="text-muted-foreground">—</span>
        )}
      </TableCell>
      <TableCell className="pr-4 text-right">
        {line.article && (
          <ArticleStatsButton article={{ itm8: line.article.itm8, name: line.article.name, ean: line.ean }} />
        )}
      </TableCell>
    </TableRow>
  )
}

function OfferPhoto({ line, onOpen }: { line: SupplierOfferLine; onOpen: () => void }) {
  const [failed, setFailed] = useState(false)
  const thumb = !failed && line.photoThumbnailUrl ? line.photoThumbnailUrl : line.photoUrl

  if (!line.photoChecked) return <div className="loading-shimmer size-14 rounded-md" aria-hidden />
  if (!thumb) {
    return (
      <div
        className="flex size-14 items-center justify-center rounded-md border border-dashed text-muted-foreground"
        title="Brak zdjęcia"
      >
        <ImageOffIcon className="size-4" aria-hidden />
        <span className="sr-only">Brak zdjęcia</span>
      </div>
    )
  }
  return (
    <button
      type="button"
      onClick={onOpen}
      title="Powiększ zdjęcie"
      className="block size-14 overflow-hidden rounded-md border bg-white focus-visible:ring-3 focus-visible:ring-ring/40 focus-visible:outline-none"
    >
      <img src={thumb} alt="" loading="lazy" onError={() => setFailed(true)} className="size-full object-contain" />
    </button>
  )
}
