import { ArrowLeftIcon } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'

import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { formatMoney, formatPrice, formatQuantity } from '@/features/documents/format'
import { formatDate } from '@/features/ksef/format'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError } from '@/lib/api'
import type { PromotionInvoice, PromotionInvoiceArticle } from '@/lib/types'
import { useDebouncedValue } from '@/lib/use-debounced-value'
import { cn } from '@/lib/utils'
import type { InvoicePurchase } from '@/store/promoSetupDraftSlice'

import { usePromoInvoiceArticles, usePromoInvoices } from './api'
import { codeKey } from './promo-rows'

type Props = {
  storeId: string
  open: boolean
  onOpenChange: (open: boolean) => void
  /** Kody (bez zer wiodących) artykułów, które już są w promocji. */
  inPromo: Set<string>
  /** Dopisuje artykuły do promocji z cenami zakupu z faktury (pod kodem); {@code false} = nie udało się, okno zostaje z zaznaczeniem. */
  onAdd: (codes: string[], purchases: Map<string, InvoicePurchase>) => Promise<boolean>
}

/**
 * Artykuły do promocji z faktury: najpierw wyszukanie konkretnej faktury (dostawca, kwota, numer, produkt), potem
 * zaznaczenie artykułów, przy których widać cenę z tej faktury i średnią z dostaw. To tylko źródło artykułów, więc bez
 * statusów i znaczników z wprowadzania danych.
 */
export function PromoInvoiceDialog({ open, onOpenChange, ...props }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="gap-4 p-6 sm:max-w-4xl">
        <Steps {...props} onClose={() => onOpenChange(false)} />
      </DialogContent>
    </Dialog>
  )
}

type StepsProps = Omit<Props, 'open' | 'onOpenChange'> & { onClose: () => void }

function Steps({ storeId, inPromo, onAdd, onClose }: StepsProps) {
  // Wyszukiwanie żyje nad krokami, więc „Inna faktura” wraca do tych samych wyników.
  const [query, setQuery] = useState('')
  const [picked, setPicked] = useState<PromotionInvoice | null>(null)
  return picked ? (
    <ArticlesStep
      storeId={storeId}
      invoice={picked}
      inPromo={inPromo}
      onBack={() => setPicked(null)}
      onAdd={onAdd}
      onClose={onClose}
    />
  ) : (
    <InvoiceStep storeId={storeId} query={query} onQuery={setQuery} onPick={setPicked} />
  )
}

function InvoiceStep({
  storeId,
  query,
  onQuery,
  onPick,
}: {
  storeId: string
  query: string
  onQuery: (query: string) => void
  onPick: (invoice: PromotionInvoice) => void
}) {
  const debounced = useDebouncedValue(query.trim(), 300)
  const found = usePromoInvoices(storeId, debounced)
  const data = found.data
  // Wyniki poprzedniego wyszukiwania są tylko podglądem: klik trafiłby w inną fakturę.
  const stale = found.isPlaceholderData || query.trim() !== debounced

  return (
    <>
      <DialogHeader>
        <DialogTitle className="text-lg">Artykuły z faktury</DialogTitle>
        <DialogDescription>Znajdź fakturę, a potem zaznacz artykuły, które mają trafić do promocji.</DialogDescription>
      </DialogHeader>
      <SearchInput autoFocus value={query} onChange={onQuery} placeholder="Dostawca, kwota, numer albo produkt" />
      <div
        inert={stale}
        aria-busy={stale}
        className={cn(
          'h-[50svh] min-h-32 overflow-y-auto rounded-xl border transition-opacity duration-150',
          stale && 'opacity-60',
        )}
      >
        {found.isError ? (
          <Message error text={errorText(found.error, 'Nie udało się wczytać faktur.')} />
        ) : !data ? (
          <LoadingPanel className="m-3 h-24 rounded-lg" />
        ) : !data.connected ? (
          <Message text="Sklep nie ma połączenia z KSeF. Połącz go w zakładce Faktury KSeF → Ustawienia." />
        ) : data.invoices.length === 0 ? (
          <Message
            text={
              debounced
                ? `Nie ma faktury pasującej do „${debounced}”.${data.listedSuppliersOnly ? ' Widać tylko faktury dostawców z listy dostawców sklepu.' : ''}`
                : 'Nie ma jeszcze żadnej faktury.'
            }
          />
        ) : (
          <ul className="divide-y">
            {data.invoices.map((invoice) => (
              <li key={invoice.id}>
                <button
                  type="button"
                  onClick={() => onPick(invoice)}
                  className="flex w-full items-center gap-4 px-4 py-2.5 text-left tabular-nums transition-colors duration-100 outline-none hover:bg-muted focus-visible:bg-muted"
                >
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-medium" title={invoice.supplier}>
                      {invoice.baseSupplier ?? invoice.supplier}
                      {invoice.baseSupplier && (
                        <span className="font-normal text-muted-foreground"> · przez {invoice.supplier}</span>
                      )}
                    </span>
                    <span className="block truncate text-xs text-muted-foreground">
                      {formatDate(invoice.issueDate)} · {invoice.invoiceNumber}
                    </span>
                    {invoice.matchedItems.length > 0 && (
                      <span className="block truncate text-xs" title={invoice.matchedItems.join('\n')}>
                        Na fakturze: {invoice.matchedItems.join(', ')}
                      </span>
                    )}
                  </span>
                  <span className="shrink-0 text-right">
                    <span className="block text-sm font-medium">{formatMoney(invoice.netAmount)} zł netto</span>
                    <span className="block text-xs text-muted-foreground">
                      {formatMoney(invoice.grossAmount)} zł brutto
                    </span>
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
      <p className="-mt-2 min-h-4 text-xs text-muted-foreground">
        {data?.more &&
          (debounced
            ? 'Pasuje więcej faktur, widać najnowsze. Dopisz kwotę albo produkt, żeby zawęzić.'
            : 'Widać najnowsze faktury. Starszą znajdziesz wyszukiwaniem.')}
      </p>
    </>
  )
}

function ArticlesStep({
  storeId,
  invoice,
  inPromo,
  onBack,
  onAdd,
  onClose,
}: Omit<StepsProps, 'onClose'> & { invoice: PromotionInvoice; onBack: () => void; onClose: () => void }) {
  const articles = usePromoInvoiceArticles(storeId, invoice.id)
  const [selected, setSelected] = useState<Set<string>>(() => new Set())
  const [adding, setAdding] = useState(false)
  const rows = articles.data ?? []
  const available = rows.flatMap(({ code }) => (code && !inPromo.has(codeKey(code)) ? [code] : []))
  const chosen = available.filter((code) => selected.has(code))

  const allBox = useRef<HTMLInputElement>(null)
  useEffect(() => {
    if (allBox.current) allBox.current.indeterminate = chosen.length > 0 && chosen.length < available.length
  }, [chosen.length, available.length])

  const toggle = (code: string) =>
    setSelected((current) => {
      const next = new Set(current)
      if (!next.delete(code)) next.add(code)
      return next
    })

  const submit = async () => {
    setAdding(true)
    const source = { number: invoice.invoiceNumber, issueDate: invoice.issueDate }
    // Pozycja bez ceny (gratis) zostaje przy ostatnim przyjęciu.
    const purchases = new Map(
      rows.flatMap(({ code, price, unit, packSize }) =>
        code && price !== null ? [[code, { price, unit, packSize, invoice: source }] as const] : [],
      ),
    )
    const added = await onAdd(chosen, purchases)
    setAdding(false)
    if (added) onClose()
  }

  return (
    <>
      <DialogHeader>
        <DialogTitle className="pr-8 text-lg">{invoice.baseSupplier ?? invoice.supplier}</DialogTitle>
        <DialogDescription>
          Faktura {invoice.invoiceNumber} z {formatDate(invoice.issueDate)}, {formatMoney(invoice.netAmount)} zł netto
        </DialogDescription>
      </DialogHeader>

      {articles.isError ? (
        <div className="rounded-xl border">
          <Message error text={errorText(articles.error, 'Nie udało się wczytać faktury.')} />
        </div>
      ) : !articles.data ? (
        <LoadingPanel className="h-[50svh] rounded-xl" />
      ) : rows.length === 0 ? (
        <div className="rounded-xl border">
          <Message text="Na tej fakturze nie ma artykułów." />
        </div>
      ) : (
        <div className="h-[50svh] min-h-32 overflow-auto rounded-xl border">
          <table className="w-full min-w-[40rem] text-sm">
            <thead className="sticky top-0 z-10 bg-muted text-left text-xs text-muted-foreground">
              <tr>
                <th className="w-10 px-3 py-2">
                  <input
                    ref={allBox}
                    type="checkbox"
                    aria-label="Zaznacz wszystkie artykuły"
                    className="block size-4 accent-primary"
                    disabled={available.length === 0}
                    checked={available.length > 0 && chosen.length === available.length}
                    onChange={() => setSelected(new Set(chosen.length === available.length ? [] : available))}
                  />
                </th>
                <th className="px-2 py-2 font-medium">Nazwa i marka</th>
                <th className="w-32 px-2 py-2 font-medium">EAN</th>
                <th
                  className="w-28 px-2 py-2 text-right font-medium"
                  title="Średnia cena netto z przyjęć z ostatnich 12 miesięcy, bez gratisów i bez tej faktury"
                >
                  Średnia z dostaw
                </th>
                <th className="w-28 px-2 py-2 text-right font-medium" title="Cena netto sztuki z tej faktury">
                  Ta dostawa
                </th>
                <th className="w-10" aria-label="Statystyki" />
              </tr>
            </thead>
            <tbody className="divide-y">
              {rows.map((article, index) => (
                <ArticleRow
                  key={article.code ?? index}
                  article={article}
                  present={article.code !== null && inPromo.has(codeKey(article.code))}
                  checked={article.code !== null && selected.has(article.code)}
                  onToggle={toggle}
                />
              ))}
            </tbody>
          </table>
        </div>
      )}

      <DialogFooter className="items-center sm:justify-between">
        <span className="text-sm text-muted-foreground tabular-nums" aria-live="polite">
          {rows.length > 0 && `Zaznaczone: ${chosen.length} z ${available.length}`}
        </span>
        <div className="flex flex-col-reverse gap-2 sm:flex-row">
          <Button variant="ghost" onClick={onBack} disabled={adding}>
            <ArrowLeftIcon />
            Inna faktura
          </Button>
          <Button onClick={() => void submit()} disabled={chosen.length === 0} loading={adding}>
            Wczytaj do promocji
          </Button>
        </div>
      </DialogFooter>
    </>
  )
}

function ArticleRow({
  article,
  present,
  checked,
  onToggle,
}: {
  article: PromotionInvoiceArticle
  present: boolean
  checked: boolean
  onToggle: (code: string) => void
}) {
  const { code } = article
  const id = `promo-invoice-${code}`
  const name = article.name ?? article.ean ?? 'Pozycja bez nazwy'
  const selectable = code !== null && !present
  return (
    <tr
      className={cn(
        'transition-colors duration-100',
        selectable && 'hover:bg-muted/50',
        checked && selectable && 'bg-blue-200 hover:bg-blue-200 dark:bg-blue-950 dark:hover:bg-blue-950',
      )}
    >
      <td className="px-3 py-1.5">
        {code !== null && (
          <input
            id={id}
            type="checkbox"
            aria-label={`Zaznacz: ${name}`}
            className="block size-4 accent-primary"
            disabled={present}
            checked={present || checked}
            onChange={() => onToggle(code)}
          />
        )}
      </td>
      <td className="max-w-0 px-2 py-1.5">
        <label htmlFor={selectable ? id : undefined} className={cn('block', selectable && 'cursor-pointer')}>
          <span
            className={cn('block truncate font-medium', code === null && 'font-normal text-muted-foreground')}
            title={article.invoiceName ? `Na fakturze: ${article.invoiceName}` : undefined}
          >
            {name}
          </span>
          <span className="block truncate text-xs text-muted-foreground">
            {code === null
              ? 'Nie ma w kartotece'
              : [article.brand, present && 'już w promocji'].filter(Boolean).join(' · ')}
          </span>
        </label>
      </td>
      <td className="px-2 py-1.5 tabular-nums">{article.ean}</td>
      <td className="px-2 py-1.5 text-right tabular-nums">
        {article.averagePrice === null ? (
          code !== null && <span className="text-xs text-muted-foreground">brak dostaw</span>
        ) : (
          <>
            {formatPrice(article.averagePrice)}
            <span className="block text-xs text-muted-foreground">dostawy: {article.deliveries}</span>
          </>
        )}
      </td>
      <td className="px-2 py-1.5 text-right tabular-nums">
        <span className="font-medium">{formatPrice(article.price)}</span>
        <span className="block text-xs text-muted-foreground">
          {formatQuantity(article.quantity)} {article.unit}
          {article.packSize !== null && article.packSize > 1 && ` po ${article.packSize} szt.`}
        </span>
        {code !== null && article.packSize === null && article.price !== null && (
          <span
            className="mt-0.5 inline-block rounded-md bg-amber-200 px-1.5 text-xs text-amber-950 dark:bg-amber-900/70 dark:text-amber-100"
            title="Nie wiadomo, ile sztuk jest w tej jednostce: cena może być za całe opakowanie"
          >
            za {article.unit}?
          </span>
        )}
      </td>
      <td className="pr-1">
        {article.itm8 && (
          <ArticleStatsButton
            article={{ itm8: article.itm8, name: article.name, ean: article.ean, brand: article.brand }}
          />
        )}
      </td>
    </tr>
  )
}

const errorText = (error: unknown, fallback: string) => (error instanceof ApiError ? error.message : fallback)

function Message({ text, error = false }: { text: string; error?: boolean }) {
  return (
    <p className={cn('px-4 py-6 text-center text-sm text-muted-foreground', error && 'text-destructive')}>{text}</p>
  )
}
