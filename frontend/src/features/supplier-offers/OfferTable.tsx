import { Fragment, memo, type ReactNode, useState } from 'react'
import {
  closestCenter,
  DndContext,
  type DragEndEvent,
  KeyboardSensor,
  PointerSensor,
  useSensor,
  useSensors,
} from '@dnd-kit/core'
import {
  arrayMove,
  horizontalListSortingStrategy,
  SortableContext,
  sortableKeyboardCoordinates,
  useSortable,
} from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import {
  ArrowDownIcon,
  ArrowUpIcon,
  ChevronDownIcon,
  GripVerticalIcon,
  ImageOffIcon,
  SparklesIcon,
  TriangleAlertIcon,
} from 'lucide-react'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { formatDocumentDate, formatPercent, formatPrice, formatQuantity } from '@/features/documents/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { OfferQuantity } from '@/features/supplier-offers/OfferQuantity'
import type { OfferItem, OfferPrice, OfferPurchase, OfferSort } from '@/features/supplier-offers/api'
import { OFFER_COLUMNS, type OfferColumn } from '@/features/supplier-offers/columns'
import { cn } from '@/lib/utils'

const signed = (value: number) => `${value > 0 ? '+' : value < 0 ? '−' : ''}${formatPercent(Math.abs(value))}`

const supplierOf = (purchase: OfferPurchase) => (purchase.base ? 'Baza' : (purchase.supplierName ?? 'bez nazwy'))

/** Porównywarka towarów hurtowni: sortowanie po kliknięciu nagłówka, kolejność kolumn przez przeciągnięcie. */
export function OfferTable({
  storeId,
  items,
  columns,
  onColumns,
  sort,
  descending,
  onSort,
  subfamilyNames,
}: {
  storeId: string
  items: OfferItem[]
  columns: OfferColumn[]
  onColumns: (columns: OfferColumn[]) => void
  sort: OfferSort
  descending: boolean
  onSort: (sort: OfferSort) => void
  subfamilyNames: Map<string, string>
}) {
  const [photo, setPhoto] = useState<OfferItem | null>(null)
  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 4 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  )
  const onDragEnd = ({ active, over }: DragEndEvent) => {
    if (!over || active.id === over.id) return
    const from = columns.indexOf(active.id as OfferColumn)
    const to = columns.indexOf(over.id as OfferColumn)
    if (from >= 0 && to >= 0) onColumns(arrayMove(columns, from, to))
  }

  return (
    <>
      <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={onDragEnd}>
        <div className="@container">
          {/* Nagłówek trzyma się ekranu, dopóki tabela się mieści; na węższym ekranie wraca przewijanie w bok. */}
          <div className="@[52rem]:[&>[data-slot=table-container]]:overflow-visible">
            <Table className="min-w-[52rem] table-fixed">
              <TableHeader className="sticky top-(--chrome-top) z-10 [&_th]:bg-card [&_th]:shadow-[inset_0_-1px_0_var(--border)]">
                <TableRow className="hover:bg-transparent">
                  <TableHead className="w-[5.5rem] pl-2">
                    <span className="sr-only">Porównanie i zdjęcie</span>
                  </TableHead>
                  <TableHead aria-sort={ariaSort(sort === 'NAME', descending)}>
                    <SortButton active={sort === 'NAME'} descending={descending} onClick={() => onSort('NAME')}>
                      Towar
                    </SortButton>
                  </TableHead>
                  <SortableContext items={columns} strategy={horizontalListSortingStrategy}>
                    {columns.map((column) => (
                      <ColumnHead key={column} column={column} sort={sort} descending={descending} onSort={onSort} />
                    ))}
                  </SortableContext>
                  <TableHead className="sticky right-0 z-10 w-[7.75rem] bg-card px-2 text-center">Koszyk</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {items.map((item) => (
                  <OfferRow
                    key={item.key}
                    storeId={storeId}
                    item={item}
                    columns={columns}
                    subfamily={item.subfamilyCode ? (subfamilyNames.get(item.subfamilyCode) ?? null) : null}
                    onPhoto={setPhoto}
                  />
                ))}
              </TableBody>
            </Table>
          </div>
        </div>
      </DndContext>
      <Dialog open={!!photo} onOpenChange={(open) => !open && setPhoto(null)}>
        <DialogContent className="gap-4 p-6 sm:max-w-xl">
          {photo?.photoUrl && (
            <>
              <DialogHeader>
                <DialogTitle>{photo.name}</DialogTitle>
                <DialogDescription>EAN {photo.ean}</DialogDescription>
              </DialogHeader>
              <img src={photo.photoUrl} alt={photo.name} className="max-h-[70svh] w-full rounded-lg object-contain" />
              {photo.photoSource === 'OPEN_FOOD_FACTS' && (
                <p className="text-xs text-muted-foreground">
                  Zdjęcie:{' '}
                  <a
                    href={`https://world.openfoodfacts.org/product/${photo.ean}`}
                    target="_blank"
                    rel="noreferrer"
                    className="underline underline-offset-2"
                  >
                    Open Food Facts
                  </a>
                  , licencja CC BY-SA
                </p>
              )}
            </>
          )}
        </DialogContent>
      </Dialog>
    </>
  )
}

const ariaSort = (active: boolean, descending: boolean) => (!active ? 'none' : descending ? 'descending' : 'ascending')

function SortButton({
  active,
  descending,
  onClick,
  children,
}: {
  active: boolean
  descending: boolean
  onClick: () => void
  children: ReactNode
}) {
  const Icon = descending ? ArrowDownIcon : ArrowUpIcon
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        '-mx-1 inline-flex items-center gap-0.5 rounded-md px-1 py-1 font-medium outline-none hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50',
        active ? 'text-foreground' : 'text-muted-foreground',
      )}
    >
      {children}
      {active && <Icon aria-hidden className="size-3.5 shrink-0" />}
    </button>
  )
}

function ColumnHead({
  column,
  sort,
  descending,
  onSort,
}: {
  column: OfferColumn
  sort: OfferSort
  descending: boolean
  onSort: (sort: OfferSort) => void
}) {
  const { label, title, width, sort: key, right, wide } = OFFER_COLUMNS[column]
  const { attributes, listeners, setNodeRef, setActivatorNodeRef, transform, transition, isDragging } = useSortable({
    id: column,
  })
  return (
    <TableHead
      ref={setNodeRef}
      title={title}
      aria-sort={key ? ariaSort(sort === key, descending) : undefined}
      style={{ transform: CSS.Translate.toString(transform), transition }}
      className={cn(
        'group/head relative bg-card px-1.5',
        width,
        wide && 'hidden @[66rem]:table-cell',
        isDragging && 'z-20 rounded-md shadow-md',
      )}
    >
      <div className={cn('flex items-center gap-0.5', right && 'justify-end')}>
        <button
          type="button"
          ref={setActivatorNodeRef}
          {...attributes}
          {...listeners}
          aria-label={`Przenieś kolumnę: ${label}`}
          title="Przeciągnij, żeby zmienić kolejność kolumn"
          className="absolute top-1/2 left-0 inline-flex h-7 w-4 -translate-y-1/2 cursor-grab touch-none items-center justify-center rounded-sm bg-card text-muted-foreground opacity-0 transition-opacity duration-150 outline-none group-hover/head:opacity-100 hover:text-foreground focus-visible:opacity-100 pointer-coarse:opacity-60 focus-visible:ring-3 focus-visible:ring-ring/50 active:cursor-grabbing"
        >
          <GripVerticalIcon className="size-3.5" />
        </button>
        {key ? (
          <SortButton active={sort === key} descending={descending} onClick={() => onSort(key)}>
            {label}
          </SortButton>
        ) : (
          <span>{label}</span>
        )}
      </div>
    </TableHead>
  )
}

const OfferRow = memo(function OfferRow({
  storeId,
  item,
  columns,
  subfamily,
  onPhoto,
}: {
  storeId: string
  item: OfferItem
  columns: OfferColumn[]
  subfamily: string | null
  onPhoto: (item: OfferItem) => void
}) {
  const [open, setOpen] = useState(false)
  const best = item.offers[0]
  const comparable = item.offers.length > 1 || item.stores.length > 0 || item.purchases.length > 0
  const details = [
    item.ean && `EAN ${item.ean}`,
    best.supplierCode && `nr ${best.supplierCode}`,
    item.article && `ITM8 ${item.article.itm8.replace(/^0+/, '')}`,
  ]

  return (
    <Fragment>
      <TableRow className={cn('group/offer', open && 'border-b-0')}>
        <TableCell className="py-2 pr-1 pl-2">
          <div className="flex items-center gap-1">
            <Button
              variant="ghost"
              size="icon-sm"
              aria-expanded={open}
              aria-label={`${open ? 'Zwiń' : 'Rozwiń'} porównanie: ${item.name}`}
              className={cn(!comparable && 'invisible')}
              onClick={() => setOpen((current) => !current)}
            >
              <ChevronDownIcon className={cn('transition-transform duration-150', !open && '-rotate-90')} />
            </Button>
            <OfferPhoto item={item} onOpen={() => onPhoto(item)} />
          </div>
        </TableCell>
        <TableCell className="px-1.5 py-2 break-words whitespace-normal">
          <div className="flex items-start gap-1">
            <span className="font-medium">{item.name}</span>
            {item.article && (
              <ArticleStatsButton
                article={{ itm8: item.article.itm8, name: item.article.name ?? item.name, ean: item.ean }}
              />
            )}
          </div>
          <div className="text-xs text-muted-foreground tabular-nums">{details.filter(Boolean).join(' · ')}</div>
          <div className="mt-1 flex flex-wrap items-center gap-1 text-xs text-muted-foreground">
            {item.deal && (
              <Badge className="h-5 bg-emerald-300 px-1.5 text-emerald-950 dark:bg-emerald-800 dark:text-emerald-50">
                Na przecenie
              </Badge>
            )}
            {!item.article && (
              <Badge className="h-5 bg-sky-200 px-1.5 text-sky-950 dark:bg-sky-800 dark:text-sky-50">Nowy u nas</Badge>
            )}
            {item.cadencier && (
              <Badge
                className="h-5 bg-violet-200 px-1.5 text-violet-950 dark:bg-violet-800 dark:text-violet-50"
                title={item.basePrice != null ? `Cena w bazie: ${formatPrice(item.basePrice)} zł` : undefined}
              >
                Cadencier
                {item.baseDifference != null && ` ${signed(item.baseDifference)} do bazy`}
              </Badge>
            )}
            {item.deposit && (
              <Badge variant="outline" className="h-5 px-1.5">
                Kaucja
              </Badge>
            )}
            {item.pieces > 1 && (
              <Badge
                variant="outline"
                className="h-5 px-1.5"
                title={`W kartotece to jeden artykuł po ${item.pieces} szt. Ceny, stan i rotacja są tu przeliczone na sztuki.`}
              >
                U nas pak {item.pieces} szt.
              </Badge>
            )}
            {subfamily && (
              <span className="inline-flex items-center gap-1">
                {item.subfamilyByAi && (
                  <SparklesIcon className="size-3" role="img" aria-label="Podrodzina dobrana przez AI" />
                )}
                {subfamily}
              </span>
            )}
          </div>
        </TableCell>
        {columns.map((column) => (
          <TableCell
            key={column}
            className={cn(
              'overflow-hidden px-1.5 py-2 align-middle tabular-nums',
              OFFER_COLUMNS[column].right && 'text-right',
              OFFER_COLUMNS[column].wide && 'hidden @[66rem]:table-cell',
            )}
          >
            <ColumnValue column={column} item={item} />
          </TableCell>
        ))}
        <TableCell className="sticky right-0 bg-card px-2 py-2 text-center transition-colors group-hover/offer:bg-[color-mix(in_oklab,var(--muted)_50%,var(--card))]">
          <OfferQuantity
            storeId={storeId}
            id={best.id}
            name={item.name}
            packSize={best.packSize}
            pieces={best.pieces}
            disabled={best.netPrice == null}
          />
        </TableCell>
      </TableRow>
      {open && (
        <TableRow className="hover:bg-transparent">
          <TableCell colSpan={columns.length + 2} className="bg-muted/50 p-0 whitespace-normal">
            <Comparison storeId={storeId} item={item} />
          </TableCell>
          <TableCell aria-hidden className="hidden bg-muted/50 p-0 @[66rem]:table-cell" />
        </TableRow>
      )}
    </Fragment>
  )
})

const none = <span className="text-muted-foreground">—</span>

function ColumnValue({ column, item }: { column: OfferColumn; item: OfferItem }) {
  const best = item.offers[0]
  const article = item.article
  switch (column) {
    case 'price':
      return (
        <>
          <div className="font-semibold">{best.piecePrice == null ? none : formatPrice(best.piecePrice)}</div>
          <WholePrice offer={best} />
          <div className="truncate text-xs text-muted-foreground" title={best.senderName}>
            {best.senderName}
          </div>
          <div className="text-xs whitespace-normal text-muted-foreground">
            {[
              best.packSize != null && `opak.\u00a0${formatQuantity(best.packSize)}`,
              item.offers.length > 1 && `ofert:\u00a0${item.offers.length}`,
            ]
              .filter(Boolean)
              .join(' · ')}
          </div>
          {best.previousNetPrice != null && (
            <div
              className="text-xs text-muted-foreground"
              title={best.priceChangedAt ? `Zmiana ${formatDocumentDate(best.priceChangedAt.slice(0, 10))}` : undefined}
            >
              było {formatPrice(pieceValue(best, best.previousNetPrice))}
            </div>
          )}
        </>
      )
    case 'last':
      return item.reference ? (
        <>
          <div>{formatPrice(item.reference.price)}</div>
          <div className="truncate text-xs text-muted-foreground" title={purchaseTitle(item.reference)}>
            {item.reference.date
              ? `${item.reference.own ? '' : `${item.reference.storeNumber} · `}${supplierOf(item.reference)}`
              : 'z kartoteki'}
          </div>
          {item.reference.date && (
            <div className="text-xs text-muted-foreground">{formatDocumentDate(item.reference.date)}</div>
          )}
        </>
      ) : (
        none
      )
    case 'difference':
      if (item.difference == null) return none
      return (
        <>
          <div
            className={cn(
              'font-semibold',
              item.difference < 0 && 'text-emerald-700 dark:text-emerald-300',
              item.difference > 0 && 'text-red-700 dark:text-red-300',
            )}
          >
            {signed(item.difference)}
          </div>
          {item.suspicious && (
            <div
              className="inline-flex items-center gap-1 text-xs text-amber-800 dark:text-amber-200"
              title="Bardzo duża różnica. Zwykle to wyprzedaż albo krótki termin, czasem inne opakowanie."
            >
              <TriangleAlertIcon aria-hidden className="size-3" />
              sprawdź termin
            </div>
          )}
        </>
      )
    case 'stock':
      return article?.stock == null ? (
        none
      ) : (
        <span className={cn(article.stock <= 0 && 'font-medium text-red-700 dark:text-red-300')}>
          {formatQuantity(article.stock)}
        </span>
      )
    case 'rotation':
      if (article?.weekly != null) return <Rotation weekly={article.weekly} days={article.inStockDays} />
      return item.potential ? (
        <>
          <div className="font-medium text-sky-800 dark:text-sky-200">{formatQuantity(item.potential.weekly)}</div>
          <div
            className="text-xs text-muted-foreground"
            title="U nas nie ma sprzedaży: tyle na tydzień sprzedaje zaprzyjaźniony sklep o największej rotacji."
          >
            potencjał ({item.potential.storeNumber})
          </div>
        </>
      ) : (
        none
      )
    case 'sale':
      return article?.salePrice == null ? (
        none
      ) : (
        <>
          <div>{formatPrice(article.salePrice)}</div>
          {article.marginPercent != null && (
            <div className="text-xs text-muted-foreground" title="Marża przy dotychczasowej cenie zakupu">
              dziś {formatPercent(article.marginPercent)}
            </div>
          )}
        </>
      )
    case 'margin':
      return item.marginPercent == null ? (
        none
      ) : (
        <span className={cn(item.marginPercent < 0 && 'text-red-700 dark:text-red-300')}>
          {formatPercent(item.marginPercent)}
        </span>
      )
    case 'purchases':
      return item.purchases.length === 0 ? (
        none
      ) : (
        <ul className="space-y-0.5 text-xs">
          {item.purchases.map((purchase, index) => (
            <li key={index} className="flex gap-1.5" title={purchaseTitle(purchase)}>
              <span className="font-medium">{formatPrice(purchase.price)}</span>
              <span className="truncate text-muted-foreground">
                {purchase.own ? 'my' : purchase.storeNumber} · {supplierOf(purchase)}
              </span>
            </li>
          ))}
        </ul>
      )
  }
}

/** Wartość podana przez hurtownię (za opakowanie albo kilogram) przeliczona na sztukę. */
const pieceValue = (offer: OfferPrice, value: number) =>
  offer.netPrice && offer.piecePrice != null ? (value * offer.piecePrice) / offer.netPrice : value

/** Cena z oferty, gdy nie jest ceną sztuki. */
function WholePrice({ offer }: { offer: OfferPrice }) {
  if (offer.netPrice == null || offer.pieces === 1) return null
  return (
    <div className="text-xs text-muted-foreground">
      {formatPrice(offer.netPrice)} za {offer.pieces == null ? 'kg' : `${offer.pieces} szt.`}
    </div>
  )
}

const purchaseTitle = (purchase: OfferPurchase) =>
  [
    purchase.own ? 'Nasz sklep' : `Sklep ${purchase.storeNumber}`,
    supplierOf(purchase),
    purchase.date && formatDocumentDate(purchase.date),
    purchase.quantity != null && `${formatQuantity(purchase.quantity)} szt.`,
  ]
    .filter(Boolean)
    .join(', ')

function Rotation({ weekly, days }: { weekly: number; days: number | null }) {
  return (
    <>
      <div className="font-medium">{formatQuantity(weekly)}</div>
      {days != null && (
        <div className="text-xs text-muted-foreground" title="Tyle dni towar był na stanie; z nich liczymy rotację">
          z {days} dni
        </div>
      )}
    </>
  )
}

/** Pod wierszem: ceny innych hurtowni, ostatnie zakupy i dane zaprzyjaźnionych sklepów. */
function Comparison({ storeId, item }: { storeId: string; item: OfferItem }) {
  const others = item.offers.slice(1)
  return (
    <div className="sticky left-0 flex w-[100cqw] flex-wrap gap-x-10 gap-y-5 px-4 py-4 text-sm">
      {others.length > 0 && (
        <section>
          <h4 className="mb-2 font-medium">Inne hurtownie</h4>
          <ul className="space-y-2">
            {others.map((offer) => (
              <li key={offer.id} className="flex items-center gap-4">
                <span className="w-40 truncate">{offer.senderName}</span>
                <span className="w-16 text-right font-medium tabular-nums">
                  {offer.piecePrice == null ? '—' : formatPrice(offer.piecePrice)}
                </span>
                <OfferQuantity
                  storeId={storeId}
                  id={offer.id}
                  name={`${item.name}, ${offer.senderName}`}
                  packSize={offer.packSize}
                  pieces={offer.pieces}
                  disabled={offer.netPrice == null}
                />
              </li>
            ))}
          </ul>
        </section>
      )}
      {item.purchases.length > 0 && (
        <section>
          <h4 className="mb-2 font-medium">Ostatnie zakupy z 6 miesięcy</h4>
          <table className="tabular-nums">
            <thead className="text-left text-xs text-muted-foreground">
              <tr>
                <th className="pr-6 pb-1 font-normal">Sklep</th>
                <th className="pr-6 pb-1 font-normal">Dostawca</th>
                <th className="pr-6 pb-1 font-normal">Dostawa</th>
                <th className="pr-6 pb-1 text-right font-normal">Ilość</th>
                <th className="pb-1 text-right font-normal">Netto zł</th>
              </tr>
            </thead>
            <tbody>
              {item.purchases.map((purchase, index) => (
                <tr key={index}>
                  <td className="py-0.5 pr-6">{purchase.own ? 'Nasz' : purchase.storeNumber}</td>
                  <td className="py-0.5 pr-6">{supplierOf(purchase)}</td>
                  <td className="py-0.5 pr-6">{purchase.date ? formatDocumentDate(purchase.date) : '—'}</td>
                  <td className="py-0.5 pr-6 text-right">
                    {purchase.quantity == null ? '—' : formatQuantity(purchase.quantity)}
                  </td>
                  <td className="py-0.5 text-right font-medium">{formatPrice(purchase.price)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
      {item.stores.length > 0 && (
        <section>
          <h4 className="mb-2 font-medium">Zaprzyjaźnione sklepy</h4>
          <table className="tabular-nums">
            <thead className="text-left text-xs text-muted-foreground">
              <tr>
                <th className="pr-6 pb-1 font-normal">Sklep</th>
                <th className="pr-6 pb-1 text-right font-normal">Stan</th>
                <th className="pr-6 pb-1 text-right font-normal">Rotacja tyg.</th>
                <th className="pr-6 pb-1 text-right font-normal">Cena zł</th>
                <th className="pr-2 pb-1 text-right font-normal">Marża</th>
                <th>
                  <span className="sr-only">Statystyki</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {item.stores.map((store) => (
                <tr key={store.storeId}>
                  <td className="py-0.5 pr-6" title={store.storeName}>
                    {store.storeNumber}
                  </td>
                  <td className="py-0.5 pr-6 text-right">{store.stock == null ? '—' : formatQuantity(store.stock)}</td>
                  <td className="py-0.5 pr-6 text-right">
                    {store.weekly == null ? '—' : formatQuantity(store.weekly)}
                  </td>
                  <td className="py-0.5 pr-6 text-right">
                    {store.salePrice == null ? '—' : formatPrice(store.salePrice)}
                  </td>
                  <td className="py-0.5 pr-2 text-right">
                    {store.marginPercent == null ? '—' : formatPercent(store.marginPercent)}
                  </td>
                  <td className="py-0.5">
                    {store.accessible && (
                      <ArticleStatsButton
                        storeId={store.storeId}
                        label={`Statystyki w sklepie ${store.storeNumber}`}
                        article={{ itm8: store.itm8, name: store.name ?? item.name, ean: item.ean }}
                      />
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
    </div>
  )
}

function OfferPhoto({ item, onOpen }: { item: OfferItem; onOpen: () => void }) {
  const [failed, setFailed] = useState(false)
  const thumb = !failed && item.photoThumbnailUrl ? item.photoThumbnailUrl : item.photoUrl

  if (!item.photoChecked) return <div className="loading-shimmer size-11 shrink-0 rounded-md" aria-hidden />
  if (!thumb) {
    return (
      <div
        className="flex size-11 shrink-0 items-center justify-center rounded-md border border-dashed text-muted-foreground"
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
      className="block size-11 shrink-0 overflow-hidden rounded-md border bg-white outline-none focus-visible:ring-3 focus-visible:ring-ring/40"
    >
      <img src={thumb} alt="" loading="lazy" onError={() => setFailed(true)} className="size-full object-contain" />
    </button>
  )
}
