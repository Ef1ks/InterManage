import { MonitorPlayIcon, PencilIcon, TriangleAlertIcon } from 'lucide-react'
import { useState } from 'react'
import { toast } from 'sonner'

import { Form, FormActions, TextField } from '@/components/form'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { parseNumber } from '@/features/data-entry/grid-values'
import { formatDocumentDate, formatMoney, formatPercent, formatPrice } from '@/features/documents/format'
import { ArticleOrderState } from '@/features/inventory/ArticleOrderState'
import {
  orderWorking,
  useChangePrice,
  usePriceChangeArticle,
  type PriceChangeArticle,
} from '@/features/inventory/price-change-api'
import { ApiError } from '@/lib/api'
import { marginOf } from '@/lib/margin'
import type { SalesArticle } from '@/lib/types'

const MAX_PRICE = 99_999.99

/** Cena z pola: `undefined` = błędna, `null` = puste, czyli bez zmiany. */
function priceOf(text: string) {
  if (text.trim() === '') return null
  const value = parseNumber(text)
  if (value == null || value <= 0 || value > MAX_PRICE) return undefined
  return Number.isInteger(Math.round(value * 1e6) / 1e4) ? value : undefined
}

/**
 * „Zmień cenę” przy cenie sprzedaży na karcie artykułu. Ceny zmienia Kierownik i wyżej, więc inni nie widzą przycisku.
 */
export function PriceChangeControl({ storeId, article }: { storeId: string; article: SalesArticle }) {
  const [open, setOpen] = useState(false)
  const { data } = usePriceChangeArticle(storeId, article.itm8)
  if (!data?.allowed) return null
  const working = orderWorking(data.order?.request.status)
  return (
    <>
      <Button
        variant="outline"
        size="xs"
        className="mt-1"
        disabled={working}
        title={working ? 'Poprzednia zmiana ceny jeszcze trwa' : undefined}
        onClick={() => setOpen(true)}
      >
        <PencilIcon />
        Zmień cenę
      </Button>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="gap-5 p-6 sm:max-w-xl">
          <DialogHeader>
            <DialogTitle>Zmień cenę</DialogTitle>
            <DialogDescription>
              {article.name ?? `ITM8 ${article.itm8}`} · EAN {article.ean}
            </DialogDescription>
          </DialogHeader>
          <PriceChangeForm storeId={storeId} article={data} onDone={() => setOpen(false)} />
        </DialogContent>
      </Dialog>
    </>
  )
}

/** Stan ostatniej zmiany ceny, pod kafelkami karty: w kafelku ceny jest za wąsko na powód błędu. */
export function PriceChangeState({ storeId, article }: { storeId: string; article: SalesArticle }) {
  const { data } = usePriceChangeArticle(storeId, article.itm8)
  const order = data?.allowed ? data.order : null
  if (!order) return null
  return (
    <ArticleOrderState
      storeId={storeId}
      tool="promotion-requests"
      order={order.request}
      createdAt={order.createdAt}
      label={orderLabel(order)}
      done={`${orderLabel(order)}: zmieniono w Mercalys`}
      note={order.request.note}
      actions={order.request.itemCount === 1}
    />
  )
}

function orderLabel({ price, newPurchasePrice }: NonNullable<PriceChangeArticle['order']>) {
  const parts = [
    price != null && `cena ${formatMoney(price)} zł`,
    newPurchasePrice != null && `zakup ${formatMoney(newPurchasePrice)} zł netto`,
  ].filter(Boolean)
  const text = parts.join(', ')
  return text.charAt(0).toUpperCase() + text.slice(1)
}

function PriceChangeForm({
  storeId,
  article,
  onDone,
}: {
  storeId: string
  article: PriceChangeArticle
  onDone: () => void
}) {
  const change = useChangePrice(storeId)
  const [saleText, setSaleText] = useState('')
  const [purchaseText, setPurchaseText] = useState('')
  const { salePrice, lastPurchasePrice, vatPercent, requiredMargin } = article

  const sale = priceOf(saleText)
  const purchase = priceOf(purchaseText)
  const same = sale != null && salePrice === sale
  const ready = sale !== undefined && purchase !== undefined && (purchase != null || (sale != null && !same))

  const marginAt = (price: number | null | undefined, cost: number | null | undefined) =>
    price != null && price > 0 && cost != null && vatPercent != null ? marginOf(price, vatPercent, cost) : null
  const marginNow = marginAt(salePrice, lastPurchasePrice)
  const margin = marginAt(sale ?? salePrice, purchase ?? lastPurchasePrice)
  const low = margin != null && (margin < 0 || (requiredMargin != null && margin < requiredMargin))
  const doubtful = ready && (low || margin == null)

  const submit = () => {
    if (!ready) return
    change.mutate(
      { itm8: article.itm8, price: same ? null : sale, newPurchasePrice: purchase, confirmed: doubtful },
      {
        onSuccess: ([request]) => {
          if (request?.status === 'FAILED') {
            toast.error('Makro nie ruszyło', { description: request.failure ?? undefined })
          } else {
            toast.success('Zmiana ceny zlecona na komputer sklepu', {
              description: 'Stan zobaczysz na karcie artykułu, pod cenami.',
            })
          }
          onDone()
        },
        onError: (error) => toast.error(error instanceof ApiError ? error.message : 'Nie udało się zlecić zmiany ceny'),
      },
    )
  }

  return (
    <Form
      onSubmit={(event) => {
        event.preventDefault()
        submit()
      }}
    >
      <div className="grid gap-3 sm:grid-cols-2">
        <TextField
          label="Nowa cena sprzedaży brutto"
          inputMode="decimal"
          autoComplete="off"
          autoFocus
          value={saleText}
          onChange={(event) => setSaleText(event.target.value)}
          error={sale === undefined ? 'Wpisz cenę, np. 2,49' : undefined}
          hint={
            same
              ? 'Tyle kosztuje teraz'
              : salePrice != null
                ? `Teraz ${formatMoney(salePrice)} zł, puste = bez zmiany`
                : 'Puste = bez zmiany'
          }
        />
        <TextField
          label="Nowa cena zakupu netto"
          inputMode="decimal"
          autoComplete="off"
          value={purchaseText}
          onChange={(event) => setPurchaseText(event.target.value)}
          error={purchase === undefined ? 'Wpisz cenę, np. 1,99' : undefined}
          hint={
            lastPurchasePrice != null
              ? `${article.lastPurchaseDate ? `Dostawa ${formatDocumentDate(article.lastPurchaseDate)}` : 'W kartotece'} ${formatPrice(lastPurchasePrice)} zł, puste = bez zmiany`
              : 'Puste = bez zmiany'
          }
        />
      </div>

      <dl className="grid grid-cols-3 gap-2 text-sm">
        <Figure label="Marża teraz" value={marginNow} />
        <Figure label="Marża po zmianie" value={ready ? margin : null} low={ready && low} />
        <Figure label="Marża wymagana" value={requiredMargin} />
      </dl>

      {doubtful && (
        <p
          role="status"
          className="flex items-start gap-2 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-950/60 dark:text-amber-100"
        >
          <TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {margin == null
            ? 'Nie znamy ceny zakupu, ceny sprzedaży albo stawki VAT, więc marży nie da się policzyć.'
            : margin < 0
              ? 'Przy tych cenach sprzedajesz ze stratą.'
              : 'Marża jest niższa od wymaganej.'}
        </p>
      )}

      <p className="text-sm text-muted-foreground">
        Nowa cena obowiązuje od dziś, bez daty końca. Komputer sklepu zmieni ją w Mercalys, wydrukuje oczekujące
        etykiety i wyśle ceny na kasy. Ceny zakupu zablokowanej w Mercalys nie zmieni.
      </p>

      <FormActions>
        <Button type="submit" size="lg" loading={change.isPending} disabled={!ready}>
          <MonitorPlayIcon />
          {doubtful ? 'Tak, na pewno zmień' : 'Zmień cenę'}
        </Button>
      </FormActions>
    </Form>
  )
}

function Figure({ label, value, low = false }: { label: string; value: number | null; low?: boolean }) {
  return (
    <div
      className={
        low
          ? 'rounded-lg bg-red-200 px-3 py-2 text-red-950 dark:bg-red-900/70 dark:text-red-100'
          : 'rounded-lg bg-muted px-3 py-2'
      }
    >
      <dt className={low ? 'text-xs opacity-80' : 'text-xs text-muted-foreground'}>{label}</dt>
      <dd className="text-base font-semibold tabular-nums">{value == null ? '–' : formatPercent(value)}</dd>
    </div>
  )
}
