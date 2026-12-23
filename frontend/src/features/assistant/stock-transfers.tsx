import { useState } from 'react'
import {
  ArrowDownIcon,
  CircleAlertIcon,
  CircleCheckIcon,
  ClockIcon,
  LoaderCircleIcon,
  type LucideIcon,
  PencilIcon,
  Trash2Icon,
  Undo2Icon,
} from 'lucide-react'

import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { useCan } from '@/features/auth/api'
import { ProductSearchField } from '@/features/deli-order/ProductSearchField'
import { cn } from '@/lib/utils'

import { ArticleLine } from './code-links'
import { QuestionPanel } from './question-panel'
import {
  plusSides,
  type TransferCandidate,
  type TransferDraft,
  type TransferOrder,
  type TransferProposal,
  type TransferRequest,
  type TransferSide,
  useTransferActions,
  withPrint,
} from './stock-transfers-api'

const number = (value: number) => value.toLocaleString('pl-PL', { maximumFractionDigits: 3 })

const money = (value: number) =>
  `${value.toLocaleString('pl-PL', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} zł`

/** Ilość z pola: dodatnia, przecinek albo kropka, najwyżej 3 miejsca; `null` = nie da się przenieść. */
function parseQuantity(text: string) {
  const plain = text.trim().replace(',', '.')
  const value = /^\d{1,6}(\.\d{1,3})?$/.test(plain) ? Number(plain) : 0
  return value > 0 ? value : null
}

const quantityText = (value: number | null) =>
  value === null ? '' : value.toLocaleString('pl-PL', { maximumFractionDigits: 3, useGrouping: false })

const signTone = (sign: '−' | '+') =>
  sign === '−'
    ? 'bg-red-200 text-red-950 dark:bg-red-900/70 dark:text-red-100'
    : 'bg-emerald-200 text-emerald-950 dark:bg-emerald-900/70 dark:text-emerald-100'

const NO_PRODUCTS = new Set<string>()

/** Zmiany osoby w propozycji, zanim ją zatwierdzi. */
type SideEdit = { article?: TransferCandidate; quantity?: string; removed?: boolean; picking?: boolean }

function Side({ side, sign }: { side: TransferSide; sign: '−' | '+' }) {
  return (
    <div className="flex items-center gap-3">
      <span
        className={cn(
          'min-w-16 shrink-0 rounded-md px-2 py-1 text-center text-sm font-semibold tabular-nums',
          signTone(sign),
        )}
      >
        {sign}
        {side.quantity === null ? '?' : number(side.quantity)}
      </span>
      <div className="min-w-0 flex-1">
        <SideArticle side={side} />
      </div>
    </div>
  )
}

function SideArticle({ side }: { side: TransferSide }) {
  const { itm8, name, brand, readName, stock, note } = side
  return (
    <>
      {itm8 === null ? (
        <p className="font-medium wrap-anywhere">{readName}</p>
      ) : (
        <ArticleLine article={{ itm8, name, brand }} />
      )}
      {itm8 !== null && readName && readName !== name && (
        <p className="text-xs wrap-anywhere text-muted-foreground">Podana nazwa: „{readName}”</p>
      )}
      {stock !== null && (
        <p className="text-xs text-muted-foreground tabular-nums">Stan w kartotece: {number(stock)}</p>
      )}
      {note && <p className="text-xs wrap-anywhere text-muted-foreground tabular-nums">Ilość: {note}</p>}
    </>
  )
}

/** Jeden artykuł propozycji do poprawienia: ilość, wybór artykułu z kartoteki i usunięcie z listy. */
function EditableSide({
  storeId,
  side,
  sign,
  edit,
  onEdit,
  removable,
}: {
  storeId: string
  side: TransferSide
  sign: '−' | '+'
  edit: SideEdit
  onEdit: (change: SideEdit) => void
  removable: boolean
}) {
  const label = side.name ?? side.readName ?? 'artykuł'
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
  const picking = side.itm8 === null || edit.picking
  const text = edit.quantity ?? quantityText(side.quantity)
  const pick = (article: TransferCandidate) => onEdit({ article, picking: false })
  return (
    <div className="grid gap-2">
      <div className="flex items-start gap-3">
        <div className={cn('flex shrink-0 items-center rounded-md pl-2 text-sm font-semibold', signTone(sign))}>
          <span aria-hidden>{sign}</span>
          <Input
            aria-label={`Ilość: ${label}`}
            aria-invalid={parseQuantity(text) === null || undefined}
            inputMode="decimal"
            autoComplete="off"
            placeholder="ile?"
            value={text}
            onChange={(event) => onEdit({ quantity: event.target.value })}
            className="h-8 w-16 border-transparent bg-transparent px-1.5 text-right font-semibold tabular-nums dark:bg-transparent"
          />
        </div>
        <div className="min-w-0 flex-1">
          <SideArticle side={side} />
        </div>
        {side.itm8 !== null && (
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
        {removable && (
          <Button
            variant="ghost"
            size="icon-sm"
            aria-label={`Usuń z przeniesienia: ${label}`}
            title="Usuń z przeniesienia"
            onClick={() => onEdit({ removed: true })}
          >
            <Trash2Icon />
          </Button>
        )}
      </div>
      {picking && (
        <div className="grid gap-2">
          <p className="text-sm font-medium">
            {sign === '−' ? 'Z którego artykułu zejdzie stan?' : 'Który to artykuł?'}
          </p>
          {!!side.candidates?.length && (
            <div className="flex flex-wrap gap-2">
              {side.candidates.map((candidate) => (
                <Button
                  key={candidate.itm8}
                  variant="outline"
                  className="h-auto min-h-9 flex-col items-start gap-0 py-1.5 text-left whitespace-normal"
                  onClick={() => pick(candidate)}
                >
                  <span>
                    {candidate.name}
                    {candidate.brand && <> - {candidate.brand}</>}
                  </span>
                  <span className="text-xs text-muted-foreground tabular-nums">EAN {candidate.ean}</span>
                </Button>
              ))}
            </div>
          )}
          <ProductSearchField
            source={{ storeId }}
            addedProductIds={NO_PRODUCTS}
            placeholder="Szukaj w kartotece: nazwa, marka, EAN"
            onAdd={({ itm8, ean, name, brand }) => pick({ itm8, ean, name, brand })}
          />
        </div>
      )}
    </div>
  )
}

/** Szacunek z ostatniego zakupu artykułu na minusie. */
function costOf(from: TransferSide, plus: TransferSide[]) {
  if (from.purchasePrice === null || from.quantity === null || plus.some(({ quantity }) => quantity === null)) {
    return null
  }
  const value = from.purchasePrice * from.quantity
  const count = plus.reduce((sum, { quantity }) => sum + (quantity ?? 0), 0)
  return count > 0 ? { value, unitCost: value / count } : null
}

function CostNote({ from, plus }: { from: TransferSide; plus: TransferSide[] }) {
  const cost = costOf(from, plus)
  return (
    cost && (
      <p className="mt-2 text-sm">
        Wartość ok. {money(cost.value)} netto, jednostka wyjdzie {plus.length > 1 && 'średnio '}po ok.{' '}
        <strong>{money(cost.unitCost)}</strong>.
      </p>
    )
  )
}

function Warnings({ items }: { items: string[] }) {
  return items.map((warning) => (
    <p key={warning} className="mt-2 flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
      <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
      {warning}
    </p>
  ))
}

function TransferPair({ from, plus, warnings }: { from: TransferSide; plus: TransferSide[]; warnings: string[] }) {
  return (
    <>
      <Side side={from} sign="−" />
      <ArrowDownIcon aria-hidden className="my-1 ml-6 size-4 text-muted-foreground" />
      <div className="grid gap-2">
        {plus.map((side, index) => (
          <Side key={side.itm8 ?? index} side={side} sign="+" />
        ))}
      </div>
      <CostNote from={from} plus={plus} />
      <Warnings items={warnings} />
    </>
  )
}

/** Propozycja z tym, co osoba zmieniła. Nowy artykuł nie ma znanego stanu ani ceny zakupu. */
function edited(side: TransferSide, edit: SideEdit | undefined): TransferSide {
  if (!edit) return side
  const changed =
    edit.article && edit.article.itm8 !== side.itm8
      ? { ...side, ...edit.article, unit: null, stock: null, purchasePrice: null }
      : side
  return edit.quantity === undefined ? changed : { ...changed, quantity: parseQuantity(edit.quantity) }
}

/** Co jeszcze trzeba uzupełnić przed zatwierdzeniem; `null` = wszystko jest. */
function problemOf(from: TransferSide, plus: TransferSide[]) {
  const all = [from, ...plus]
  if (from.itm8 === null) return 'Wybierz artykuł, z którego zejdzie stan.'
  const open = plus.filter(({ itm8 }) => itm8 === null).length
  if (open > 0) return `Wybierz artykuł albo usuń pozycję z listy (zostało: ${open}).`
  if (all.some(({ quantity }) => quantity === null)) return 'Wpisz ilość większą od zera przy każdym artykule.'
  if (new Set(all.map(({ itm8 }) => itm8)).size < all.length) {
    return 'Ten sam artykuł jest na liście dwa razy: wpisz sumę przy jednym, a drugi usuń.'
  }
  return null
}

/**
 * „Przenieść stan?” nad polem tekstu: wszystkie pary odpowiedzi jednym makrem. Artykuł, którego asystent nie był pewny,
 * osoba wybiera z podobnych albo z kartoteki; może też poprawić ilość.
 */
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
  /** Klucz: propozycja i miejsce artykułu (0 = minus, dalej plusy). */
  const [edits, setEdits] = useState<Record<string, SideEdit>>({})
  const many = proposals.length > 1
  const ready = proposals.map(({ id, transfer }) => {
    const sides = plusSides(transfer)
    const editAt = (index: number) => edits[`${id}:${index}`] ?? {}
    const from = edited(transfer.from, editAt(0))
    const shown = sides.map((side, index) => edited(side, editAt(index + 1)))
    const plus = shown.filter((_, index) => !editAt(index + 1).removed)
    const touched = [transfer.from, ...sides].some((_, index) => {
      const { article, quantity, removed } = editAt(index)
      return !!article || quantity !== undefined || !!removed
    })
    return { id, transfer, from, shown, plus, editAt, touched, problem: problemOf(from, plus) }
  })
  /** Obok przycisku, bo lista się przewija i powód na jej końcu byłby niewidoczny. */
  const missing = ready.find(({ problem }) => problem !== null)?.problem ?? null
  const submit = () => {
    const items = ready.map(({ id, from, plus }): TransferOrder => {
      const [first, ...others] = plus.map(({ itm8, quantity }) => ({ code: itm8!, quantity: quantity! }))
      return {
        proposalId: id,
        from: from.itm8!,
        fromQuantity: from.quantity!,
        to: first.code,
        toQuantity: first.quantity,
        others,
      }
    })
    create.mutate({ items, print: withPrint(proposals) })
  }
  return (
    <QuestionPanel
      title={many ? `Przenieść stany w Mercalys (${proposals.length})?` : 'Przenieść stan w Mercalys?'}
      onDecline={onDecline}
      actions={
        canEdit && (
          <Button loading={create.isPending} disabled={missing !== null} onClick={submit}>
            {many ? 'Tak, przenieś wszystkie' : 'Tak, przenieś'}
          </Button>
        )
      }
      note={
        canEdit
          ? (missing ??
            `Ceny są orientacyjne, z ostatniego zakupu. Dokładną wartość (FIFO) przenosi Mercalys. ${
              withPrint(proposals) ? 'Dane transakcji się wydrukują.' : 'Bez wydruku.'
            }`)
          : 'Stany przenosi osoba z edycją Wprowadzania danych.'
      }
    >
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {ready.map(({ id, transfer, from, shown, plus, editAt, touched, problem }) => {
          const onEdit = (index: number) => (change: SideEdit) =>
            setEdits((current) => ({ ...current, [`${id}:${index}`]: { ...current[`${id}:${index}`], ...change } }))
          return (
            <li key={id} className="px-3 py-2.5">
              {canEdit ? (
                <>
                  <EditableSide
                    storeId={storeId}
                    side={from}
                    sign="−"
                    edit={editAt(0)}
                    onEdit={onEdit(0)}
                    removable={false}
                  />
                  <ArrowDownIcon aria-hidden className="my-1 ml-6 size-4 text-muted-foreground" />
                  <div className="grid gap-3">
                    {shown.map((side, index) => (
                      <EditableSide
                        key={index}
                        storeId={storeId}
                        side={side}
                        sign="+"
                        edit={editAt(index + 1)}
                        onEdit={onEdit(index + 1)}
                        removable={plus.length > 1}
                      />
                    ))}
                  </div>
                  <CostNote from={from} plus={plus} />
                  {/* Ostrzeżenia liczył serwer dla pierwotnych artykułów i ilości. */}
                  {!touched && <Warnings items={transfer.warnings} />}
                  {many && problem && (
                    <p role="status" className="mt-2 text-sm font-medium text-red-800 dark:text-red-300">
                      {problem}
                    </p>
                  )}
                </>
              ) : (
                <TransferPair from={from} plus={plus} warnings={transfer.warnings} />
              )}
            </li>
          )
        })}
      </ul>
    </QuestionPanel>
  )
}

/** Zlecone artykuły i ilości; marka, stan i cena z propozycji, gdy to ten sam artykuł. */
function orderedSides(transfer: TransferDraft, line: TransferRequest['lines'][number] | undefined) {
  if (!line) return { from: transfer.from, plus: plusSides(transfer) }
  const known = [transfer.from, ...plusSides(transfer)]
  const side = (item: TransferRequest['lines'][number]['from']): TransferSide => ({
    brand: null,
    unit: null,
    stock: null,
    purchasePrice: null,
    ...known.find(({ itm8 }) => itm8 === item.itm8),
    ...item,
  })
  return { from: side(line.from), plus: line.to.map(side) }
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
              <TransferPair {...orderedSides(transfer, line)} warnings={[]} />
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
