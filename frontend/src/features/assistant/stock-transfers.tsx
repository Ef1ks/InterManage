import { useMutation } from '@tanstack/react-query'
import {
  ArrowDownIcon,
  CircleAlertIcon,
  CircleCheckIcon,
  ClockIcon,
  LoaderCircleIcon,
  type LucideIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { ApiError, api } from '@/lib/api'
import { cn } from '@/lib/utils'

import { ArticleLine } from './code-links'
import { QuestionPanel } from './question-panel'

/**
 * Zlecenie przeniesienia stanów (jedno „Tak” = jedno makro). `CHECK`: makro stanęło przy potwierdzaniu, więc osoba
 * sprawdza w Mercalys pary `UNKNOWN`; puszczone drugi raz przeniosłyby stan podwójnie.
 */
export type TransferRequest = {
  id: string
  status: 'WAITING' | 'RUNNING' | 'DONE' | 'CHECK' | 'FAILED' | 'CANCELLED'
  failure: string | null
  lines: { id: string; proposalId: string | null; state: 'PENDING' | 'DONE' | 'NOT_DONE' | 'UNKNOWN' }[]
  computer: string | null
  queuePosition: number | null
}

/** Artykuł pary; `stock` z ostatniego raportu kartoteki, `purchasePrice` netto z ostatniego zakupu. */
type TransferSide = {
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  unit: string | null
  stock: number | null
  purchasePrice: number | null
  quantity: number
}

/**
 * `from` schodzi na minus, `to` dostaje plus, `others`: kolejne na plusie w tym samym przesunięciu (gratisy).
 * `unitCost`: po ile netto wyjdzie średnio jednostka na plusie.
 */
export type TransferDraft = {
  from: TransferSide
  to: TransferSide
  others: TransferSide[]
  value: number | null
  unitCost: number | null
  warnings: string[]
}

/** `print`: osoba poprosiła o wydruk danych transakcji; brak = bez wydruku. */
export type TransferProposal = {
  id: string
  transfer: TransferDraft
  print?: boolean | null
  request: TransferRequest | null
}

const withPrint = (proposals: TransferProposal[]) => proposals.some(({ print }) => print === true)

const path = (storeId: string) => `/stores/${storeId}/stock-transfers`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function useTransferActions(storeId: string) {
  const create = useMutation({
    mutationFn: (proposals: TransferProposal[]) =>
      api<TransferRequest>(path(storeId), {
        method: 'POST',
        json: {
          items: proposals.map(({ id, transfer: { from, to, others } }) => ({
            proposalId: id,
            from: from.itm8,
            fromQuantity: from.quantity,
            to: to.itm8,
            toQuantity: to.quantity,
            others: others.map(({ itm8, quantity }) => ({ code: itm8, quantity })),
          })),
          print: withPrint(proposals),
        },
      }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<TransferRequest>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const resolve = useMutation({
    mutationFn: ({ id, lineId, moved }: { id: string; lineId: string; moved: boolean }) =>
      api<TransferRequest>(`${path(storeId)}/${id}/lines/${lineId}/resolve`, { method: 'POST', json: { moved } }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<TransferRequest>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<TransferRequest>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano przeniesienie stanu', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, resolve, restore, cancel }
}

const number = (value: number) => value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

const money = (value: number) =>
  `${value.toLocaleString('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} zł`

function Side({ side, sign }: { side: TransferSide; sign: '−' | '+' }) {
  return (
    <div className="flex items-center gap-3">
      <span
        className={cn(
          'min-w-16 shrink-0 rounded-md px-2 py-1 text-center text-sm font-semibold tabular-nums',
          sign === '−'
            ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
            : 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
        )}
      >
        {sign}
        {number(side.quantity)}
      </span>
      <div className="min-w-0 flex-1">
        <ArticleLine article={side} />
        {side.stock !== null && (
          <p className="text-xs text-muted-foreground tabular-nums">Stan w kartotece: {number(side.stock)}</p>
        )}
      </div>
    </div>
  )
}

function TransferPair({ transfer }: { transfer: TransferDraft }) {
  const { from, to, others, value, unitCost, warnings } = transfer
  return (
    <>
      <Side side={from} sign="−" />
      <ArrowDownIcon aria-hidden className="my-1 ml-6 size-4 text-muted-foreground" />
      <div className="grid gap-2">
        {[to, ...others].map((side) => (
          <Side key={side.itm8} side={side} sign="+" />
        ))}
      </div>
      {value !== null && unitCost !== null && (
        <p className="mt-2 text-sm">
          Wartość ok. {money(value)} netto, jednostka wyjdzie {others.length > 0 && 'średnio '}po ok.{' '}
          <strong>{money(unitCost)}</strong>.
        </p>
      )}
      {warnings.map((warning) => (
        <p key={warning} className="mt-2 flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
          <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {warning}
        </p>
      ))}
    </>
  )
}

/** „Przenieść stan?” nad polem tekstu: wszystkie pary odpowiedzi jednym makrem. */
export function TransferQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: TransferProposal[]
  onDecline: () => void
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create } = useTransferActions(storeId)
  const many = proposals.length > 1
  return (
    <QuestionPanel
      title={many ? `Przenieść stany w Mercalys (${proposals.length})?` : 'Przenieść stan w Mercalys?'}
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button loading={create.isPending} onClick={() => create.mutate(proposals)}>
            {many ? 'Tak, przenieś wszystkie' : 'Tak, przenieś'}
          </Button>
        )
      }
      note={
        canEdit
          ? `Ceny są orientacyjne, z ostatniego zakupu. Dokładną wartość (FIFO) przenosi Mercalys. ${
              withPrint(proposals) ? 'Dane transakcji się wydrukują.' : 'Bez wydruku.'
            }`
          : 'Stany przenosi osoba z edycją Wprowadzania danych.'
      }
    >
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {proposals.map(({ id, transfer }) => (
          <li key={id} className="px-3 py-2.5">
            <TransferPair transfer={transfer} />
          </li>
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

function statusOf({ status, queuePosition }: TransferRequest): {
  tone: keyof typeof TONES
  icon: LucideIcon
  label: string
} {
  switch (status) {
    case 'DONE':
      return { tone: 'done', icon: CircleCheckIcon, label: 'Przeniesione w Mercalys' }
    case 'CHECK':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Sprawdź w Mercalys' }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu przenosi stan' }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label:
          queuePosition && queuePosition > 1 ? `Czeka na komputer (${queuePosition}. w kolejce)` : 'Czeka na komputer',
      }
  }
}

/** Zatwierdzone przeniesienie w rozmowie: stan makra i każdej pary. */
export function TransferTiles({ storeId, proposals }: { storeId: string; proposals: TransferProposal[] }) {
  const groups = new Map<string, { request: TransferRequest; proposals: TransferProposal[] }>()
  for (const proposal of proposals) {
    const { request } = proposal
    if (!request) continue
    const group = groups.get(request.id)
    if (group) group.proposals.push(proposal)
    else groups.set(request.id, { request, proposals: [proposal] })
  }
  return [...groups.values()].map((group) => <TransferTile key={group.request.id} storeId={storeId} {...group} />)
}

function TransferTile({
  storeId,
  request,
  proposals,
}: {
  storeId: string
  request: TransferRequest
  proposals: TransferProposal[]
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { retry, resolve, restore, cancel } = useTransferActions(storeId)
  const busy = retry.isPending || resolve.isPending || restore.isPending || cancel.isPending
  const { tone, icon: Icon, label } = statusOf(request)
  const { status } = request
  return (
    <section aria-label="Przeniesienie stanu" className="rounded-xl border bg-background p-4 dark:bg-input/20">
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
            Ponów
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
      {(status === 'FAILED' || status === 'CHECK') && request.failure && (
        <p className="mt-2 text-sm wrap-anywhere whitespace-pre-line text-destructive">{request.failure}</p>
      )}
      <ul className="mt-3 divide-y rounded-lg border">
        {proposals.map(({ id, transfer }) => {
          const line = request.lines.find(({ proposalId }) => proposalId === id)
          const unknown = status === 'CHECK' && line?.state === 'UNKNOWN'
          return (
            <li key={id} className="px-3 py-2.5">
              <TransferPair transfer={transfer} />
              {line?.state === 'DONE' && status !== 'DONE' && (
                <p className="mt-2 flex items-center gap-1 text-sm font-medium text-emerald-800 dark:text-emerald-300">
                  <CircleCheckIcon aria-hidden className="size-4" />
                  Przeniesione, nie pójdzie drugi raz
                </p>
              )}
              {unknown && (
                <div className="mt-2 grid gap-2">
                  <p className="text-sm">
                    Makro stanęło przy potwierdzaniu. Sprawdź w Mercalys ruchy tych artykułów: czy stan jest już
                    przeniesiony?
                  </p>
                  {canEdit && (
                    <div className="flex flex-wrap gap-2">
                      <Button
                        size="sm"
                        variant="outline"
                        disabled={busy}
                        onClick={() => resolve.mutate({ id: request.id, lineId: line.id, moved: true })}
                      >
                        Jest przeniesiony
                      </Button>
                      <Button
                        size="sm"
                        variant="outline"
                        disabled={busy}
                        onClick={() => resolve.mutate({ id: request.id, lineId: line.id, moved: false })}
                      >
                        Nie jest, można ponowić
                      </Button>
                    </div>
                  )}
                </div>
              )}
            </li>
          )
        })}
      </ul>
    </section>
  )
}
