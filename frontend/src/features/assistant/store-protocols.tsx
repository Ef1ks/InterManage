import { useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import {
  CircleAlertIcon,
  CircleCheckIcon,
  ClockIcon,
  LoaderCircleIcon,
  type LucideIcon,
  PencilIcon,
  Trash2Icon,
  Undo2Icon,
} from 'lucide-react'
import { toast } from 'sonner'

import { SegmentedField } from '@/components/form/segmented-field'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { useCanAny } from '@/features/auth/api'
import { formatMoney } from '@/features/documents/format'
import { ApiError, api } from '@/lib/api'
import { cn } from '@/lib/utils'

import { type ArticleCandidate, ArticlePicker } from './article-picker'
import { ArticleLine } from './code-links'
import { formatNumber, parseSignedQuantity, quantityText } from './quantity'
import { QuestionPanel } from './question-panel'

export type ProtocolKind = 'LIQUIDATION' | 'STORE_NEEDS' | 'ADVERTISING' | 'DONATION' | 'REPRESENTATION' | 'TRANSFER'

/** Zlecony protokół: jedno „Tak” = jeden plik i jedno makro. */
export type ProtocolRequest = {
  id: string
  label: string
  copies: number
  status: 'WAITING' | 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED'
  failure: string | null
  /** Co naprawdę zlecono: osoba mogła zmienić artykuł albo ilość. */
  lines: { itm8: string; ean: string; name: string | null; quantity: number }[]
  computer: string | null
  queuePosition: number | null
}

/**
 * Pozycja protokołu. Bez `itm8` artykuł wybiera osoba: `readName` to nazwa z kartki, `candidates` podobne z kartoteki.
 * Pusta `quantity` = nieczytelna.
 */
export type ProtocolItem = {
  itm8: string | null
  ean: string | null
  name: string | null
  brand: string | null
  unit: string | null
  stock: number | null
  unitNet: number | null
  quantity: number | null
  readName: string | null
  note: string | null
  candidates: ArticleCandidate[]
}

export type ProtocolProposal = {
  id: string
  protocol: { kind: ProtocolKind; label: string; items: ProtocolItem[]; value: number | null; warnings: string[] }
  /** Ile kopii wydruku chciała osoba; brak = ostatni wybór. */
  copies: number | null
  request: ProtocolRequest | null
}

type Order = { proposalId: string; kind: ProtocolKind; copies: number; items: { code: string; quantity: number }[] }

/** Zmiany osoby w pozycji, zanim zatwierdzi protokół. */
type ItemEdit = { article?: ArticleCandidate; quantity?: string; removed?: boolean; picking?: boolean }

const path = (storeId: string) => `/stores/${storeId}/store-protocols`

const showError = (error: Error) =>
  toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać zmiany')

function useProtocolActions(storeId: string) {
  const create = useMutation({
    // Po kolei: każdy protokół to osobny plik, a kolejność na komputerze sklepu ma być jak w rozmowie.
    mutationFn: async (orders: Order[]) => {
      for (const json of orders) await api<ProtocolRequest>(path(storeId), { method: 'POST', json })
    },
    onError: showError,
  })
  const retry = useMutation({
    mutationFn: (id: string) => api<ProtocolRequest>(`${path(storeId)}/${id}/retry`, { method: 'POST' }),
    onError: showError,
  })
  const restore = useMutation({
    mutationFn: (id: string) => api<ProtocolRequest>(`${path(storeId)}/${id}/restore`, { method: 'POST' }),
    onError: showError,
  })
  const cancel = useMutation({
    mutationFn: (id: string) => api<ProtocolRequest>(`${path(storeId)}/${id}/cancel`, { method: 'POST' }),
    onSuccess: (request) =>
      toast.success('Anulowano protokół', {
        action: { label: 'Przywróć', onClick: () => restore.mutate(request.id) },
      }),
    onError: showError,
  })
  return { create, retry, restore, cancel }
}

/** Ta sama pamięć co przy wydruku protokołów i MM. */
const COPIES_KEY = 'intermanage.protocolCopies'
const COPIES = [
  { value: '0', label: 'Bez wydruku' },
  { value: '1', label: '1 kopia' },
  { value: '2', label: '2 kopie' },
  { value: '3', label: '3 kopie' },
]

const copiesLabel = (copies: number) =>
  copies === 0 ? 'bez wydruku' : copies === 1 ? '1 kopia' : `${copies} ${copies < 5 ? 'kopie' : 'kopii'}`

/** Pozycja z tym, co osoba zmieniła. Nowy artykuł nie ma znanego stanu ani ceny zakupu. */
function edited(item: ProtocolItem, edit: ItemEdit | undefined): ProtocolItem {
  if (!edit) return item
  const changed =
    edit.article && edit.article.itm8 !== item.itm8
      ? { ...item, ...edit.article, unit: null, stock: null, unitNet: null }
      : item
  return edit.quantity === undefined ? changed : { ...changed, quantity: parseSignedQuantity(edit.quantity) }
}

/** Co jeszcze trzeba uzupełnić przed zatwierdzeniem; `null` = wszystko jest. */
function problemOf(items: ProtocolItem[]) {
  if (items.length === 0) return 'Protokół nie ma pozycji: przywróć którąś albo odpowiedz „Nie”.'
  const open = items.filter(({ itm8 }) => itm8 === null).length
  if (open > 0) return `Wybierz artykuł albo usuń pozycję z listy (zostało: ${open}).`
  if (items.some(({ quantity }) => quantity === null)) return 'Wpisz przy każdym artykule ilość różną od zera.'
  if (new Set(items.map(({ itm8 }) => itm8)).size < items.length) {
    return 'Ten sam artykuł jest na liście dwa razy: wpisz sumę przy jednym, a drugi usuń.'
  }
  return null
}

/** Wartość netto według ostatniego zakupu; `null`, gdy przy którejś pozycji nie jest znana. */
function valueOf(items: ProtocolItem[]) {
  let sum = 0
  for (const { unitNet, quantity } of items) {
    if (unitNet === null || quantity === null) return null
    sum += unitNet * quantity
  }
  return items.length > 0 ? sum : null
}

function ItemArticle({ item }: { item: ProtocolItem }) {
  const { itm8, name, brand, readName, stock, note } = item
  return (
    <div className="min-w-0 flex-1">
      {itm8 === null ? (
        <p className="font-medium wrap-anywhere">{readName}</p>
      ) : (
        <ArticleLine article={{ itm8, name, brand }} />
      )}
      {itm8 !== null && readName && readName !== name && (
        <p className="text-xs wrap-anywhere text-muted-foreground">Podana nazwa: „{readName}”</p>
      )}
      {stock !== null && (
        <p className="text-xs text-muted-foreground tabular-nums">Stan w kartotece: {formatNumber(stock)}</p>
      )}
      {note && <p className="text-xs wrap-anywhere text-muted-foreground tabular-nums">Ilość: {note}</p>}
    </div>
  )
}

/** Pozycja do poprawienia: ilość, artykuł z kartoteki i usunięcie z listy. */
function EditableItem({
  storeId,
  item,
  edit,
  onEdit,
}: {
  storeId: string
  item: ProtocolItem
  edit: ItemEdit
  onEdit: (change: ItemEdit) => void
}) {
  const label = item.name ?? item.readName ?? 'artykuł'
  if (edit.removed) {
    return (
      <div className="flex items-center justify-between gap-3 text-sm text-muted-foreground">
        <span className="min-w-0 truncate line-through">{label}</span>
        <Button variant="ghost" size="sm" onClick={() => onEdit({ removed: false })}>
          <Undo2Icon data-icon="inline-start" />
          Przywróć
        </Button>
      </div>
    )
  }
  const text = edit.quantity ?? quantityText(item.quantity)
  return (
    <div className="grid gap-2">
      <div className="flex items-start gap-3">
        <Input
          aria-label={`Ilość: ${label}`}
          aria-invalid={parseSignedQuantity(text) === null || undefined}
          autoComplete="off"
          placeholder="ile?"
          value={text}
          onChange={(event) => onEdit({ quantity: event.target.value })}
          className="h-8 w-20 shrink-0 text-right font-semibold tabular-nums"
        />
        <ItemArticle item={item} />
        {item.itm8 !== null && (
          <Button
            variant="ghost"
            size="icon-sm"
            aria-label={`Zmień artykuł: ${label}`}
            title="Zmień artykuł"
            aria-expanded={!!edit.picking}
            onClick={() => onEdit({ picking: !edit.picking })}
          >
            <PencilIcon />
          </Button>
        )}
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label={`Usuń z protokołu: ${label}`}
          title="Usuń z protokołu"
          onClick={() => onEdit({ removed: true })}
        >
          <Trash2Icon />
        </Button>
      </div>
      {(item.itm8 === null || edit.picking) && (
        <ArticlePicker
          storeId={storeId}
          title="Który to artykuł?"
          candidates={item.candidates}
          onPick={(article) => onEdit({ article, picking: false })}
        />
      )}
    </div>
  )
}

/** „Wprowadzić protokół?” nad polem tekstu: pozycje do poprawienia, liczba kopii i jedno „Tak”. */
export function ProtocolQuestion({
  storeId,
  proposals,
  onDecline,
}: {
  storeId: string
  proposals: ProtocolProposal[]
  onDecline: () => void
}) {
  const canUse = useCanAny(['DATA_ENTRY', 'PROTOCOL_ENTRY'])
  const { create } = useProtocolActions(storeId)
  /** Klucz: propozycja i miejsce pozycji na liście. */
  const [edits, setEdits] = useState<Record<string, ItemEdit>>({})
  const asked = proposals.find(({ copies }) => copies !== null)?.copies ?? null
  const [copies, setCopies] = useState(() =>
    asked !== null
      ? String(asked)
      : (COPIES.find(({ value }) => value === localStorage.getItem(COPIES_KEY))?.value ?? '1'),
  )
  const options = COPIES.some(({ value }) => value === copies)
    ? COPIES
    : [...COPIES, { value: copies, label: copiesLabel(Number(copies)) }]
  const many = proposals.length > 1
  const ready = proposals.map(({ id, protocol }) => {
    const editAt = (index: number) => edits[`${id}:${index}`] ?? {}
    const shown = protocol.items.map((item, index) => edited(item, editAt(index)))
    const items = shown.filter((_, index) => !editAt(index).removed)
    const touched = protocol.items.some((_, index) => {
      const { article, quantity, removed } = editAt(index)
      return !!article || quantity !== undefined || !!removed
    })
    return { id, protocol, shown, items, editAt, touched, problem: problemOf(items) }
  })
  const missing = ready.find(({ problem }) => problem !== null)?.problem ?? null
  const minus = ready.some(({ items }) => items.some(({ quantity }) => quantity !== null && quantity < 0))
  const submit = () =>
    create.mutate(
      ready.map(({ id, protocol, items }) => ({
        proposalId: id,
        kind: protocol.kind,
        copies: Number(copies),
        items: items.map(({ itm8, quantity }) => ({ code: itm8!, quantity: quantity! })),
      })),
    )
  return (
    <QuestionPanel
      title={
        many
          ? `Wprowadzić protokoły do Mercalys (${proposals.length})?`
          : `Wprowadzić protokół „${proposals[0].protocol.label}” do Mercalys?`
      }
      onDecline={onDecline}
      actions={
        canUse && (
          <Button loading={create.isPending} disabled={missing !== null} onClick={submit}>
            {many ? 'Tak, wprowadź wszystkie' : 'Tak, wprowadź'}
          </Button>
        )
      }
      note={
        canUse
          ? (missing ??
            `Towar zejdzie ze stanu${minus ? ', a ilości na minusie na niego wrócą' : ''}. Wprowadza i drukuje komputer sklepu.`)
          : 'Protokoły wprowadza osoba z dostępem do Wprowadzania danych.'
      }
    >
      <div className="grid gap-3">
        {ready.map(({ id, protocol, shown, items, editAt, touched, problem }) => {
          const value = valueOf(items)
          return (
            <section key={id} aria-label={protocol.label}>
              {many && <h4 className="mb-1 text-sm font-medium">{protocol.label}</h4>}
              <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
                {shown.map((item, index) => (
                  <li key={index} className="px-3 py-2.5">
                    {canUse ? (
                      <EditableItem
                        storeId={storeId}
                        item={item}
                        edit={editAt(index)}
                        onEdit={(change) =>
                          setEdits((current) => ({
                            ...current,
                            [`${id}:${index}`]: { ...current[`${id}:${index}`], ...change },
                          }))
                        }
                      />
                    ) : (
                      <div className="flex items-start gap-3">
                        <span className="min-w-14 shrink-0 text-right font-semibold tabular-nums">
                          {item.quantity === null ? '?' : formatNumber(item.quantity)}
                        </span>
                        <ItemArticle item={item} />
                      </div>
                    )}
                  </li>
                ))}
              </ul>
              {value !== null && (
                <p className="mt-2 text-sm">
                  Wartość ok. <strong>{formatMoney(value)}</strong> netto, według ostatniego zakupu.
                </p>
              )}
              {/* Ostrzeżenia liczył serwer dla pierwotnych artykułów i ilości. */}
              {!touched &&
                protocol.warnings.map((warning) => (
                  <p
                    key={warning}
                    className="mt-2 flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200"
                  >
                    <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
                    {warning}
                  </p>
                ))}
              {many && problem && (
                <p role="status" className="mt-2 text-sm font-medium text-red-800 dark:text-red-300">
                  {problem}
                </p>
              )}
            </section>
          )
        })}
        {canUse && (
          <SegmentedField
            label="Wydruk protokołu"
            options={options}
            value={copies}
            onChange={(next) => {
              localStorage.setItem(COPIES_KEY, next)
              setCopies(next)
            }}
          />
        )}
      </div>
    </QuestionPanel>
  )
}

const TONES = {
  waiting: 'bg-amber-200 text-amber-950 dark:bg-amber-900/70 dark:text-amber-100',
  working: 'bg-sky-200 text-sky-950 dark:bg-sky-900/70 dark:text-sky-100',
  failed: 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100',
  done: 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100',
}

function statusOf({ status, queuePosition }: ProtocolRequest): {
  tone: keyof typeof TONES
  icon: LucideIcon
  label: string
} {
  switch (status) {
    case 'DONE':
      return { tone: 'done', icon: CircleCheckIcon, label: 'Wprowadzony do Mercalys' }
    case 'FAILED':
      return { tone: 'failed', icon: CircleAlertIcon, label: 'Makro stanęło' }
    case 'CANCELLED':
      return { tone: 'waiting', icon: CircleAlertIcon, label: 'Anulowany' }
    case 'RUNNING':
      return { tone: 'working', icon: LoaderCircleIcon, label: 'Komputer sklepu wprowadza protokół' }
    default:
      return {
        tone: 'waiting',
        icon: ClockIcon,
        label:
          queuePosition && queuePosition > 1 ? `Czeka na komputer (${queuePosition}. w kolejce)` : 'Czeka na komputer',
      }
  }
}

/** Zatwierdzony protokół w rozmowie: stan makra i to, co naprawdę zlecono. */
export function ProtocolTiles({ storeId, proposals }: { storeId: string; proposals: ProtocolProposal[] }) {
  return proposals.map(
    ({ id, request, protocol }) =>
      request && <ProtocolTile key={id} storeId={storeId} request={request} items={protocol.items} />,
  )
}

function ProtocolTile({
  storeId,
  request,
  items,
}: {
  storeId: string
  request: ProtocolRequest
  items: ProtocolItem[]
}) {
  const canUse = useCanAny(['DATA_ENTRY', 'PROTOCOL_ENTRY'])
  const { retry, restore, cancel } = useProtocolActions(storeId)
  const busy = retry.isPending || restore.isPending || cancel.isPending
  const { tone, icon: Icon, label } = statusOf(request)
  const { status } = request
  const brandOf = (itm8: string) =>
    items.find((item) => item.itm8 === itm8)?.brand ??
    items.flatMap(({ candidates }) => candidates).find((candidate) => candidate.itm8 === itm8)?.brand ??
    null
  return (
    <section aria-label="Protokół" className="rounded-lg bg-chat-in p-4 shadow-xs">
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
        {canUse && status === 'FAILED' && (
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
        {canUse && (status === 'FAILED' || status === 'WAITING') && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => cancel.mutate(request.id)}>
            Anuluj
          </Button>
        )}
        {canUse && status === 'CANCELLED' && (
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
      <p className="mt-3 text-sm font-medium">
        Protokół „{request.label}”{' '}
        <span className="font-normal text-muted-foreground">({copiesLabel(request.copies)})</span>
      </p>
      <ul className="mt-2 divide-y rounded-lg border">
        {request.lines.map(({ itm8, name, quantity }) => (
          <li key={itm8} className="flex items-start gap-3 px-3 py-2">
            <span className="min-w-14 shrink-0 text-right font-semibold tabular-nums">{formatNumber(quantity)}</span>
            <div className="min-w-0 flex-1">
              <ArticleLine article={{ itm8, name, brand: brandOf(itm8) }} />
            </div>
          </li>
        ))}
      </ul>
    </section>
  )
}
