import { useMutation } from '@tanstack/react-query'
import { CircleAlertIcon, CircleCheckIcon, ClockIcon, LoaderCircleIcon, type LucideIcon } from 'lucide-react'
import { toast } from 'sonner'

import { Button } from '@/components/ui/button'
import { useCan } from '@/features/auth/api'
import { plural } from '@/features/dashboard/plural'
import { ApiError, api } from '@/lib/api'
import { cn } from '@/lib/utils'

import { ArticleLine } from './code-links'
import { QuestionPanel } from './question-panel'

/** Zlecenie naprawy kart (jedno „Tak” = jedno makro). `PARTIAL`: makro skończyło, ale czegoś nie poprawiło. */
export type SaleFixRequest = {
  id: string
  status: 'WAITING' | 'RUNNING' | 'DONE' | 'PARTIAL' | 'FAILED' | 'CANCELLED'
  failure: string | null
  itemCount: number
  /** Bez `changes` i `problems` karta była już dobra. */
  results: { itm8: string; changes: string[]; problems: string[] }[]
  stepsDone: number | null
  stepsTotal: number | null
  computer: string | null
  queuePosition: number | null
}

/** Co ma być na karcie; `current*` to dane z ostatniego raportu kartoteki. */
export type SaleFixDraft = {
  itm8: string
  ean: string
  name: string | null
  brand: string | null
  weighed: boolean
  currentUnit: string | null
  /** Puste = jednostki makro nie zmienia. */
  unit: string | null
  netContent: number | null
  currentTillCode: number | null
  tillCode: number
  /** Przejścia, które na karcie zostają. */
  tillAllowed: number[]
  currentVatCode: number | null
  vatCode: number | null
  vatPercent: number | null
  scaleCode: string | null
  unblock: boolean
  tillScale: boolean
  doubt: string | null
  /** Rodzaj sprz.: 2 = tradycyjny, 1 = samoobsługa; puste w starszych propozycjach na sztuki. */
  currentSaleType: number | null
  saleType: number | null
  /** Towar z lady bez kodu 24 albo kodu PLU. */
  pluMissing: boolean | null
}

export type SaleFixProposal = { id: string; fix: SaleFixDraft; request: SaleFixRequest | null }

const path = (storeId: string) => `/stores/${storeId}/sale-fixes`

/** Zablokowanie sprzedaży (Przejście na kasy 1), a nie naprawa karty: makro nie rusza niczego innego. */
const blocks = (fix: SaleFixDraft) => fix.tillCode === 1

const cardCount = (count: number) => `${count} ${plural(count, 'kartę', 'karty', 'kart')}`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function useSaleFixActions(storeId: string) {
  const create = useMutation({
    mutationFn: (proposals: SaleFixProposal[]) =>
      api<SaleFixRequest>(path(storeId), {
        method: 'POST',
        json: {
          items: proposals.map(({ id, fix }) => ({
            proposalId: id,
            code: fix.itm8,
            weighed: fix.weighed,
            vatPercent: fix.vatPercent,
            unblock: fix.unblock,
            tillScale: fix.tillScale,
            block: blocks(fix),
          })),
        },
      }),
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<SaleFixRequest>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<SaleFixRequest>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<SaleFixRequest>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano naprawę karty', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, restore, cancel }
}

const TILLS: Record<number, string> = { 1: 'zablokowane', 2: 'podać cenę', 3: 'na sztuki', 4: 'waga' }

const SALE_TYPES: Record<number, string> = { 1: 'samoobsługa', 2: 'tradycyjny' }

const saleType = (code: number | null) => (code === null ? null : (SALE_TYPES[code] ?? `kod ${code}`))

const till = (code: number) => `${code}${TILLS[code] ? ` (${TILLS[code]})` : ''}`

/** Jedno pole karty: sama wartość, gdy jest dobra, albo dotychczasowa → nowa. */
function Field({ label, from, to }: { label: string; from: string | null; to: string | null }) {
  const changed = from !== null && to !== null && from !== to
  return (
    <div>
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="tabular-nums">
        {changed && <span className="text-muted-foreground line-through">{from}</span>}{' '}
        <span className={cn(changed && 'font-semibold')}>{to ?? from ?? 'bez zmian'}</span>
      </dd>
    </div>
  )
}

function FixFields({ fix }: { fix: SaleFixDraft }) {
  return blocks(fix) ? <BlockFields fix={fix} /> : <RepairFields fix={fix} />
}

function Doubt({ text }: { text: string }) {
  return (
    <p className="mt-2 flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
      <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
      {text}
    </p>
  )
}

function BlockFields({ fix }: { fix: SaleFixDraft }) {
  return (
    <>
      <dl className="mt-2 text-sm">
        <Field
          label="Przejście na kasy"
          from={fix.currentTillCode === null ? null : till(fix.currentTillCode)}
          to={till(fix.tillCode)}
        />
      </dl>
      {fix.doubt && <Doubt text={fix.doubt} />}
    </>
  )
}

function RepairFields({ fix }: { fix: SaleFixDraft }) {
  const tillGood = fix.currentTillCode !== null && fix.tillAllowed.includes(fix.currentTillCode)
  const vat = fix.vatPercent !== null ? `${fix.vatPercent}%` : fix.vatCode !== null ? `kod ${fix.vatCode}` : null
  return (
    <>
      <dl className="mt-2 flex flex-wrap gap-x-6 gap-y-2 text-sm">
        <Field label="Sprzedaż" from={null} to={fix.weighed ? 'na wagę' : 'na sztuki'} />
        {fix.saleType && (
          <Field label="Rodzaj sprz." from={saleType(fix.currentSaleType)} to={saleType(fix.saleType)} />
        )}
        <Field label="Jednostka miary" from={fix.currentUnit} to={fix.unit} />
        {fix.weighed && fix.unit === 'kg' && <Field label="Multikody" from={null} to="kg przy każdym kodzie" />}
        {!fix.weighed && fix.unit && fix.unit !== 'szt.' && fix.netContent !== null && (
          <Field label="Waga sztuki" from={null} to={`${fix.netContent.toLocaleString('pl-PL')} ${fix.unit}`} />
        )}
        {!fix.weighed && <Field label="Multikody" from={null} to="szt przy każdym kodzie" />}
        <Field
          label="Przejście na kasy"
          from={fix.currentTillCode === null ? null : till(fix.currentTillCode)}
          to={till(tillGood ? fix.currentTillCode! : fix.tillCode)}
        />
        <Field label="VAT, jeśli na karcie jest 0" from={null} to={vat ?? 'nieznany, zostanie'} />
      </dl>
      {fix.weighed && fix.scaleCode && !fix.tillScale && (
        <p className="mt-2 text-xs text-muted-foreground">
          Ma kod z wagi {fix.scaleCode}: waga jest już na etykiecie, więc kasa jej nie pyta.
        </p>
      )}
      {fix.pluMissing && (
        <p className="mt-2 flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
          <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {fix.scaleCode ? 'Nie ma kodu PLU' : 'Nie ma kodu 24 z kodem PLU'}: bez tego waga nie przejdzie na kasę.
        </p>
      )}
      {fix.doubt && <Doubt text={fix.doubt} />}
    </>
  )
}

/** „Poprawić kartę?” nad polem tekstu: wszystkie artykuły odpowiedzi jednym makrem. */
export function SaleFixQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: SaleFixProposal[]
  onDecline: () => void
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { create } = useSaleFixActions(storeId)
  const many = proposals.length > 1
  const onlyBlocks = proposals.every(({ fix }) => blocks(fix))
  return (
    <QuestionPanel
      title={
        onlyBlocks
          ? `Zablokować na kasach ${many ? `artykuły (${proposals.length})` : 'artykuł'}?`
          : `Sprawdzić i poprawić ${many ? cardCount(proposals.length) : 'kartę artykułu'} w Mercalys?`
      }
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button loading={create.isPending} onClick={() => create.mutate(proposals)}>
            {onlyBlocks
              ? many
                ? 'Tak, zablokuj wszystkie'
                : 'Tak, zablokuj'
              : many
                ? 'Tak, popraw wszystkie'
                : 'Tak, popraw'}
          </Button>
        )
      }
      note={
        !canEdit
          ? 'Karty poprawia osoba z edycją Wprowadzania danych.'
          : onlyBlocks
            ? 'Komputer sklepu wpisze na kartach Przejście na kasy 1, potem wydrukuje oczekujące etykiety i wyśle zmiany na kasy. Reszta karty zostaje bez zmian.'
            : 'Komputer sklepu zmieni tylko to, co na karcie i w multikodach się nie zgadza, potem wydrukuje oczekujące etykiety i wyśle ceny na kasy.'
      }
    >
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {proposals.map(({ id, fix }) => (
          <li key={id} className="px-3 py-2.5">
            <ArticleLine article={fix} />
            <FixFields fix={fix} />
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

function statusOf({ status, queuePosition }: SaleFixRequest): {
  tone: keyof typeof TONES
  icon: LucideIcon
  label: string
} {
  switch (status) {
    case 'DONE':
      return { tone: 'done', icon: CircleCheckIcon, label: 'Sprawdzone w Mercalys' }
    case 'PARTIAL':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Nie wszystko poprawione' }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowane' }
    case 'RUNNING':
      return { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu poprawia karty' }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label:
          queuePosition && queuePosition > 1 ? `Czeka na komputer (${queuePosition}. w kolejce)` : 'Czeka na komputer',
      }
  }
}

/** Zatwierdzona naprawa w rozmowie: stan makra i co zrobiło przy każdym artykule. */
export function SaleFixTiles({ storeId, proposals }: { storeId: string; proposals: SaleFixProposal[] }) {
  const groups = new Map<string, { request: SaleFixRequest; proposals: SaleFixProposal[] }>()
  for (const proposal of proposals) {
    const { request } = proposal
    if (!request) continue
    const group = groups.get(request.id)
    if (group) group.proposals.push(proposal)
    else groups.set(request.id, { request, proposals: [proposal] })
  }
  return [...groups.values()].map((group) => <SaleFixTile key={group.request.id} storeId={storeId} {...group} />)
}

function SaleFixTile({
  storeId,
  request,
  proposals,
}: {
  storeId: string
  request: SaleFixRequest
  proposals: SaleFixProposal[]
}) {
  const canEdit = useCan('DATA_ENTRY', 'EDIT')
  const { retry, restore, cancel } = useSaleFixActions(storeId)
  const busy = retry.isPending || restore.isPending || cancel.isPending
  const { tone, icon: Icon, label } = statusOf(request)
  const { status } = request
  return (
    <section aria-label="Naprawa kart artykułów" className="rounded-xl border bg-background p-4 dark:bg-input/20">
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
        {canEdit && (status === 'FAILED' || status === 'PARTIAL') && (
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
        <p className="mt-2 text-sm whitespace-pre-line text-destructive">{request.failure}</p>
      )}
      <ul className="mt-3 divide-y rounded-lg border">
        {proposals.map(({ id, fix }) => {
          const result = request.results.find(({ itm8 }) => itm8 === fix.itm8)
          return (
            <li key={id} className="px-3 py-2.5">
              <ArticleLine article={fix} />
              {result ? (
                <div className="mt-1 grid gap-0.5 text-sm">
                  {result.changes.map((change) => (
                    <p key={change}>Ustawiono: {change}</p>
                  ))}
                  {result.problems.map((problem) => (
                    <p key={problem} className="text-destructive">
                      Nie poprawiono: {problem}
                    </p>
                  ))}
                  {result.changes.length + result.problems.length === 0 && (
                    <p className="text-muted-foreground">
                      {blocks(fix)
                        ? 'Artykuł był już zablokowany, nic nie zmieniono.'
                        : 'Karta była już dobra, nic nie zmieniono.'}
                    </p>
                  )}
                </div>
              ) : (
                <FixFields fix={fix} />
              )}
            </li>
          )
        })}
      </ul>
    </section>
  )
}
