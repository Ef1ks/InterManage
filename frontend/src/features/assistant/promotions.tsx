import { useMutation } from '@tanstack/react-query'
import { CircleAlertIcon, CircleCheckIcon, ClockIcon, LoaderCircleIcon, type LucideIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { plural } from '@/features/dashboard/plural'
import { formatMoney, formatPercent } from '@/features/documents/format'
import { ApiError, api } from '@/lib/api'
import { formatShortDate } from '@/lib/dates'
import { cn } from '@/lib/utils'

import { ArticleLine } from './code-links'
import { QuestionPanel } from './question-panel'

/**
 * Zlecenie promocji (jedno „Tak” z jednym początkiem = jedna operacja w Mercalys) albo zmian cen (jedno makro taryfy
 * sprzedaży bez Promo).
 */
export type PromotionRequest = {
  id: string
  startDate: string | null
  status: 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  failure: string | null
  itemCount: number
  stepsDone: number | null
  stepsTotal: number | null
  /** „Ponów” ruszy od artykułu, na którym makro stanęło. */
  resumable: boolean
  computer: string | null
  queuePosition: number | null
}

export type PromotionDraft = {
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  price: number
  /** Puste = od dnia założenia. */
  dateFrom: string | null
  /** Puste = zmiana ceny zwykłej od dziś, bez końca (wtedy `regularPrice` to cena obecna). */
  dateTo: string | null
  regularPrice: number | null
  lastPurchasePrice: number | null
  lastPurchaseDate: string | null
  /** Marża od ostatniego zakupu, % ceny brutto. */
  marginPercent: number | null
  /** Marża wymagana sklepu jak we wprowadzaniu danych (dostawca albo nomenklatura), %. */
  requiredMargin: number | null
  warning: 'LOW_MARGIN' | 'UNKNOWN_MARGIN' | 'NOT_CHEAPER' | null
}

export type PromoProposal = { id: string; promotion: PromotionDraft; request: PromotionRequest | null }

const path = (storeId: string) => `/stores/${storeId}/promotion-requests`

const promoCount = (count: number) => `${count} ${plural(count, 'promocję', 'promocje', 'promocji')}`
const priceCount = (count: number) => `${count} ${plural(count, 'cenę', 'ceny', 'cen')}`

/** Zmiana ceny zwykłej (bez końca), a nie promocja. */
const isPriceChange = (promotion: PromotionDraft) => promotion.dateTo == null

/** „Założyć promocję?”, „Zmienić 3 ceny?”, „Założyć 2 promocje i zmienić cenę?”. */
function questionText(proposals: PromoProposal[]) {
  const changes = proposals.filter(({ promotion }) => isPriceChange(promotion)).length
  const promos = proposals.length - changes
  const parts = [
    promos > 0 && `założyć ${promos > 1 ? promoCount(promos) : 'promocję'}`,
    changes > 0 && `zmienić ${changes > 1 ? priceCount(changes) : 'cenę'}`,
  ].filter(Boolean)
  return parts.join(' i ')
}

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function usePromotionActions(storeId: string) {
  const create = useMutation({
    mutationFn: ({ proposals, confirmed }: { proposals: PromoProposal[]; confirmed: boolean }) =>
      api<PromotionRequest[]>(path(storeId), {
        method: 'POST',
        json: {
          confirmed,
          items: proposals.map(({ id, promotion }) => ({
            proposalId: id,
            code: promotion.itm8,
            price: promotion.price,
            dateFrom: promotion.dateFrom,
            dateTo: promotion.dateTo,
          })),
        },
      }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<PromotionRequest>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<PromotionRequest>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<PromotionRequest>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano zlecenie', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, restore, cancel }
}

function warningText({ warning, marginPercent, requiredMargin, lastPurchasePrice, dateTo }: PromotionDraft) {
  switch (warning) {
    case 'LOW_MARGIN':
      return `${marginPercent! < 0 ? 'Sprzedaż ze stratą: marża' : 'Marża tylko'} ${formatPercent(marginPercent!)}${requiredMargin != null ? `, wymagana ${formatPercent(requiredMargin)}` : ''} (ostatni zakup ${formatMoney(lastPurchasePrice!)} zł netto)`
    case 'UNKNOWN_MARGIN':
      return 'Nie znamy ceny zakupu albo stawki VAT, marży nie da się policzyć'
    case 'NOT_CHEAPER':
      return dateTo == null ? null : 'Cena nie jest niższa od zwykłej'
    default:
      return null
  }
}

function PromoRow({ promotion }: { promotion: PromotionDraft }) {
  const warning = warningText(promotion)
  return (
    <li className="flex flex-wrap items-start justify-between gap-x-4 gap-y-1 px-3 py-2.5">
      <div className="min-w-0 flex-1 basis-52">
        <ArticleLine article={promotion} />
        {warning && (
          <p className="mt-1 flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
            <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
            {warning}
          </p>
        )}
      </div>
      <div className="ml-auto text-right tabular-nums">
        <p>
          {promotion.regularPrice != null && (
            <span className="text-sm text-muted-foreground line-through">{formatMoney(promotion.regularPrice)}</span>
          )}{' '}
          <strong className="font-semibold">{formatMoney(promotion.price)} zł</strong>
        </p>
        <p className="text-xs text-muted-foreground">
          {promotion.dateTo == null
            ? 'nowa cena od dziś'
            : `${promotion.dateFrom ? `${formatShortDate(promotion.dateFrom)} - ` : 'od dziś do '}${formatShortDate(promotion.dateTo)}`}
          {promotion.marginPercent != null && !warning && <> · marża {formatPercent(promotion.marginPercent)}</>}
        </p>
      </div>
    </li>
  )
}

/** Pytanie nad polem tekstu; artykuły z ostrzeżeniem (za niska marża) zmieniają je w „na pewno?”. */
export function PromoQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: PromoProposal[]
  onDecline: () => void
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create } = usePromotionActions(storeId)
  const doubtful = proposals.filter(({ promotion }) => promotion.warning)
  const safe = proposals.filter(({ promotion }) => !promotion.warning)
  const lowMargin = doubtful.some(({ promotion }) => promotion.warning === 'LOW_MARGIN')
  const many = proposals.length > 1
  const onlyPrices = proposals.every(({ promotion }) => isPriceChange(promotion))
  const anyPrices = proposals.some(({ promotion }) => isPriceChange(promotion))
  const question = questionText(proposals)
  const title = doubtful.length
    ? `${lowMargin ? 'Marża wychodzi za niska' : 'Sprawdź cenę'}. Na pewno ${question}?`
    : `${question.charAt(0).toUpperCase()}${question.slice(1)}?`
  return (
    <QuestionPanel
      title={title}
      onDecline={onDecline}
      actions={
        canEdit && (
          <>
            <Button
              loading={create.isPending}
              onClick={() => create.mutate({ proposals, confirmed: doubtful.length > 0 })}
            >
              {doubtful.length
                ? 'Tak, na pewno'
                : onlyPrices
                  ? 'Tak, zmień'
                  : many
                    ? 'Tak, załóż wszystkie'
                    : 'Tak, załóż'}
            </Button>
            {doubtful.length > 0 && safe.length > 0 && (
              <Button
                variant="outline"
                disabled={create.isPending}
                onClick={() => create.mutate({ proposals: safe, confirmed: false })}
              >
                Tylko bez ostrzeżeń ({safe.length})
              </Button>
            )}
          </>
        )
      }
      note={
        !canEdit
          ? `${onlyPrices ? 'Ceny zmienia' : 'Promocje zakłada'} Kierownik z edycją Wprowadzania danych.`
          : onlyPrices
            ? 'Komputer sklepu wpisze nowe ceny w taryfie sprzedaży (od dziś, bez promocji), wyśle ceny na kasy, a potem wydrukuje oczekujące etykiety.'
            : `Komputer sklepu założy promocje w Mercalys, zapisze cenówki, a potem wydrukuje oczekujące etykiety i wyśle ceny na kasy.${anyPrices ? ' Nowe ceny wpisze w taryfie sprzedaży, od dziś.' : ''}`
      }
    >
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {/* Wątpliwe na górze: o nie pytamy. */}
        {[...doubtful, ...safe].map((proposal) => (
          <PromoRow key={proposal.id} promotion={proposal.promotion} />
        ))}
      </ul>
    </QuestionPanel>
  )
}

const TONES = {
  waiting: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  working: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
  failed: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
  done: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
}

function statusOf(
  { status, queuePosition }: PromotionRequest,
  prices: boolean,
): {
  tone: keyof typeof TONES
  icon: LucideIcon
  label: string
} {
  switch (status) {
    case 'DONE':
      return {
        tone: 'done',
        icon: CircleCheckIcon,
        label: prices ? 'Ceny zmienione w Mercalys' : 'Założone w Mercalys',
      }
    case 'FAILED':
      return {
        tone: 'failed',
        icon: CircleAlertIcon,
        label: prices ? 'Nie zmieniono wszystkich cen' : 'Nie założono wszystkiego',
      }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowane' }
    case 'RUNNING':
      return {
        tone: 'working',
        icon: LoaderCircleIcon,
        label: prices ? 'Komputer sklepu zmienia ceny' : 'Komputer sklepu zakłada promocje',
      }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label:
          queuePosition && queuePosition > 1 ? `Czeka na komputer (${queuePosition}. w kolejce)` : 'Czeka na komputer',
      }
  }
}

/** Zatwierdzone promocje i zmiany cen w rozmowie: kafelek na zlecenie, ze stanem. */
export function PromoTiles({ storeId, proposals }: { storeId: string; proposals: PromoProposal[] }) {
  const groups = new Map<string, { request: PromotionRequest; proposals: PromoProposal[] }>()
  for (const proposal of proposals) {
    const { request } = proposal
    if (!request) continue
    const group = groups.get(request.id)
    if (group) group.proposals.push(proposal)
    else groups.set(request.id, { request, proposals: [proposal] })
  }
  return [...groups.values()].map((group) => <PromoTile key={group.request.id} storeId={storeId} {...group} />)
}

function PromoTile({
  storeId,
  request,
  proposals,
}: {
  storeId: string
  request: PromotionRequest
  proposals: PromoProposal[]
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { retry, restore, cancel } = usePromotionActions(storeId)
  const busy = retry.isPending || restore.isPending || cancel.isPending
  const prices = proposals.every(({ promotion }) => isPriceChange(promotion))
  const { tone, icon: Icon, label } = statusOf(request, prices)
  const { status } = request
  return (
    <section
      aria-label={prices ? 'Zmiany cen' : 'Promocje'}
      className="rounded-xl border bg-background p-4 dark:bg-input/20"
    >
      <div className="flex flex-wrap items-center gap-2">
        <span
          role="status"
          className={cn(
            'inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium whitespace-nowrap',
            TONES[tone],
          )}
        >
          <Icon aria-hidden className={cn('size-3.5', tone === 'working' && 'animate-spin')} />
          {label}
        </span>
        {canEdit && status === 'FAILED' && (
          <Button
            size="sm"
            variant="outline"
            loading={retry.isPending}
            disabled={busy}
            onClick={() => retry.mutate(request.id)}
          >
            {request.resumable ? 'Dokończ' : 'Ponów'}
          </Button>
        )}
        {canEdit && (status === 'FAILED' || status === 'WAITING') && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => cancel.mutate(request.id)}>
            Anuluj
          </Button>
        )}
        {canEdit && status === 'CANCELLED' && (
          <Button
            size="sm"
            variant="outline"
            loading={restore.isPending}
            disabled={busy}
            onClick={() => restore.mutate(request.id)}
          >
            Przywróć
          </Button>
        )}
      </div>
      {status === 'FAILED' && request.failure && <p className="mt-2 text-sm text-destructive">{request.failure}</p>}
      <ul className="mt-3 divide-y rounded-lg border">
        {proposals.map((proposal) => (
          <PromoRow key={proposal.id} promotion={proposal.promotion} />
        ))}
      </ul>
    </section>
  )
}
