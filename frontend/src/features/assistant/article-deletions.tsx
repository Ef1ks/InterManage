import { useMutation } from '@tanstack/react-query'
import {
  ArrowRightIcon,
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

/** Zlecenie usunięcia artykułów (jedno „Tak” = jedno makro); „Ponów” bierze tylko nieusunięte. */
export type DeletionRequest = {
  id: string
  status: 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  failure: string | null
  lines: {
    id: string
    proposalId: string | null
    /** `ABSENT`: artykułu nie było już w Mercalys. */
    state: 'PENDING' | 'DELETED' | 'ABSENT' | 'NOT_DONE'
    /** Artykuł jest usunięty, ale dopięcia kodów nie udało się zlecić. */
    linkFailure: string | null
    codes: { ean: string; status: 'WAITING' | 'DONE' | 'FAILED' | 'NO_ARTICLE'; failure: string | null }[]
  }[]
  computer: string | null
  queuePosition: number | null
  /** Makro ruszy samo po przeniesieniu stanu z tego artykułu. */
  waitsForTransfer: boolean
}

/** `link`: dokąd po usunięciu idą kody EAN; bez niego samo usunięcie. */
export type DeletionDraft = {
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  stock: number | null
  link: { itm8: string; name: string | null; brand: string | null; newArticle: boolean; codes: string[] } | null
  warnings: string[]
}

export type DeleteProposal = { id: string; deletion: DeletionDraft; request: DeletionRequest | null }

const path = (storeId: string) => `/stores/${storeId}/article-deletions`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function useDeletionActions(storeId: string) {
  const create = useMutation({
    mutationFn: (proposals: DeleteProposal[]) =>
      api<DeletionRequest>(path(storeId), {
        method: 'POST',
        json: {
          items: proposals.map(({ id, deletion: { itm8, link } }) => ({
            proposalId: id,
            code: itm8,
            linkTo: link?.itm8,
            linkCodes: link?.codes,
          })),
        },
      }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<DeletionRequest>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<DeletionRequest>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<DeletionRequest>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano usunięcie artykułu', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, restore, cancel }
}

function Deletion({ deletion }: { deletion: DeletionDraft }) {
  const { stock, link, warnings } = deletion
  return (
    <>
      <ArticleLine article={deletion} />
      {stock !== null && (
        <p className="text-xs text-muted-foreground tabular-nums">
          Stan w kartotece: {stock.toLocaleString('pl-PL', { maximumFractionDigits: 3 })}
        </p>
      )}
      {link && (
        <div className="mt-2 flex items-start gap-2 text-sm">
          <ArrowRightIcon aria-hidden className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
          <div className="min-w-0 flex-1">
            <p>
              Potem {link.codes.length === 1 ? 'kod' : 'kody'}{' '}
              <span className="font-medium wrap-anywhere tabular-nums">{link.codes.join(', ')}</span> do artykułu:
            </p>
            <ArticleLine article={link} />
          </div>
        </div>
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

/** „Usunąć artykuł?” nad polem tekstu: wszystkie artykuły odpowiedzi jednym makrem. */
export function DeletionQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: DeleteProposal[]
  onDecline: () => void
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create } = useDeletionActions(storeId)
  const many = proposals.length > 1
  return (
    <QuestionPanel
      title={many ? `Usunąć artykuły z Mercalys (${proposals.length})?` : 'Usunąć artykuł z Mercalys?'}
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button variant="destructive" loading={create.isPending} onClick={() => create.mutate(proposals)}>
            {many ? 'Tak, usuń wszystkie' : 'Tak, usuń'}
          </Button>
        )
      }
      note={
        canEdit
          ? 'Znika cała kartoteka artykułu i z tego miejsca nie da się jej przywrócić.'
          : 'Artykuły usuwa osoba z edycją Wprowadzania danych.'
      }
    >
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {proposals.map(({ id, deletion }) => (
          <li key={id} className="px-3 py-2.5">
            <Deletion deletion={deletion} />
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

function statusOf({ status, queuePosition, waitsForTransfer }: DeletionRequest): {
  tone: keyof typeof TONES
  icon: LucideIcon
  label: string
} {
  switch (status) {
    case 'DONE':
      return { tone: 'done', icon: CircleCheckIcon, label: 'Usunięte z Mercalys' }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu usuwa artykuł' }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label: waitsForTransfer
          ? 'Czeka na przeniesienie stanu'
          : queuePosition && queuePosition > 1
            ? `Czeka na komputer (${queuePosition}. w kolejce)`
            : 'Czeka na komputer',
      }
  }
}

const CODE_STATUS = {
  WAITING: 'czeka na dopięcie',
  DONE: 'dopięty',
  FAILED: 'nie dopięto',
  NO_ARTICLE: 'nie dopięto, artykułu docelowego nie ma w Mercalys',
}

/** Zatwierdzone usunięcie w rozmowie: stan makra, każdego artykułu i jego kodów. */
export function DeletionTiles({ storeId, proposals }: { storeId: string; proposals: DeleteProposal[] }) {
  const groups = new Map<string, { request: DeletionRequest; proposals: DeleteProposal[] }>()
  for (const proposal of proposals) {
    const { request } = proposal
    if (!request) continue
    const group = groups.get(request.id)
    if (group) group.proposals.push(proposal)
    else groups.set(request.id, { request, proposals: [proposal] })
  }
  return [...groups.values()].map((group) => <DeletionTile key={group.request.id} storeId={storeId} {...group} />)
}

function DeletionTile({
  storeId,
  request,
  proposals,
}: {
  storeId: string
  request: DeletionRequest
  proposals: DeleteProposal[]
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { retry, restore, cancel } = useDeletionActions(storeId)
  const busy = retry.isPending || restore.isPending || cancel.isPending
  const { tone, icon: Icon, label } = statusOf(request)
  const { status } = request
  return (
    <section aria-label="Usunięcie artykułu" className="rounded-lg bg-chat-in p-4 shadow-xs">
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
      {status === 'FAILED' && request.failure && (
        <p className="mt-2 text-sm wrap-anywhere whitespace-pre-line text-destructive">{request.failure}</p>
      )}
      <ul className="mt-3 divide-y rounded-lg border">
        {proposals.map(({ id, deletion }) => {
          const line = request.lines.find(({ proposalId }) => proposalId === id)
          const gone = line?.state === 'DELETED' || line?.state === 'ABSENT'
          return (
            <li key={id} className="px-3 py-2.5">
              <Deletion deletion={gone ? { ...deletion, stock: null, warnings: [] } : deletion} />
              {gone && (
                <p className="mt-2 flex items-center gap-1 text-sm font-medium text-emerald-800 dark:text-emerald-300">
                  <CircleCheckIcon aria-hidden className="size-4 shrink-0" />
                  {line.state === 'DELETED' ? 'Usunięty z Mercalys' : 'Nie było go już w Mercalys'}
                </p>
              )}
              {line?.codes.map((code) => (
                <p
                  key={code.ean}
                  className={cn(
                    'mt-1 text-sm wrap-anywhere',
                    (code.status === 'FAILED' || code.status === 'NO_ARTICLE') && 'text-destructive',
                  )}
                >
                  Kod {code.ean}: {CODE_STATUS[code.status]}
                  {code.status === 'FAILED' && code.failure ? ` (${code.failure})` : ''}
                </p>
              ))}
              {line?.linkFailure && (
                <p className="mt-1 text-sm wrap-anywhere text-destructive">
                  Kodów nie zlecono do dopięcia: {line.linkFailure}. Poproś asystenta o dopięcie kodu.
                </p>
              )}
            </li>
          )
        })}
      </ul>
    </section>
  )
}
