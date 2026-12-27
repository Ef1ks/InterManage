import { type FormEvent, type ReactNode, useMemo, useState } from 'react'
import {
  ArrowLeftIcon,
  ChevronRightIcon,
  CircleAlertIcon,
  DownloadIcon,
  PenLineIcon,
  PlusIcon,
  Trash2Icon,
  Undo2Icon,
  XIcon,
} from 'lucide-react'
import { toast } from 'sonner'

import { SearchableSelectField } from '@/components/form/searchable-select-field'
import { TextField } from '@/components/form/text-field'
import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { ProductSearchField } from '@/features/deli-order/ProductSearchField'
import { ArticleStatsButton } from '@/features/sales/ArticleStatsButton'
import { ApiError, downloadFile } from '@/lib/api'
import { formatShortDate } from '@/lib/dates'
import { matchesSearch } from '@/lib/search'
import { cn } from '@/lib/utils'

import {
  CopiesField,
  positions,
  TRANSFER_LIST,
  TransferDirection,
  TransferNoteStatus,
  TransferPrintButtons,
  transferTitle,
  useTransferCopies,
} from './transfer-notes'
import {
  needsTarget,
  openIssues,
  sourceKey,
  transferFilePath,
  type TransferNote,
  type TransferNoteLine,
  type TransferSource,
  useCanEditTransferNotes,
  useTransferNote,
  useTransferNoteActions,
  useTransferSource,
  useTransferSources,
  useTransferTargets,
} from './transfer-notes-api'

const quantityText = (value: number) => value.toLocaleString('pl-PL', { maximumFractionDigits: 3, useGrouping: false })

/** Ilość z pola: przecinek albo kropka, najwyżej 3 miejsca; `null` = nie liczba. */
function parseQuantity(text: string, signed = false): number | null {
  const plain = text.trim().replace('−', '-').replace(',', '.')
  return (signed ? /^-?\d{1,5}(\.\d{1,3})?$/ : /^\d{1,5}(\.\d{1,3})?$/).test(plain) ? Number(plain) : null
}

const describeError = (error: Error) => (error instanceof ApiError ? error.message : 'Spróbuj jeszcze raz.')

/** Szkic i utworzona MM albo lista MM do wycofania, obok rozmowy; na telefonie na całym ekranie. */
export function TransferNotePanel({
  storeId,
  value,
  onOpen,
  onClose,
}: {
  storeId: string
  /** Id MM albo `TRANSFER_LIST`. */
  value: string
  onOpen: (value: string) => void
  onClose: () => void
}) {
  const list = value === TRANSFER_LIST
  return (
    <aside
      aria-label={list ? 'Wycofaj albo popraw MM' : 'MM'}
      className="fixed inset-0 z-40 flex flex-col overflow-hidden bg-background lg:static lg:z-auto lg:w-3/5 lg:shrink-0 lg:rounded-xl lg:border lg:bg-card"
    >
      <div className="flex items-center justify-between gap-2 border-b bg-card px-4 py-2.5">
        <p className="text-sm font-medium">{list ? 'Wycofaj albo popraw MM' : 'MM z innym sklepem'}</p>
        <Button variant="ghost" size="icon-sm" aria-label="Zamknij MM" title="Zamknij" onClick={onClose}>
          <XIcon />
        </Button>
      </div>
      {list ? (
        <SourcePicker storeId={storeId} onCreated={(note) => onOpen(note.id)} />
      ) : (
        <NoteView key={value} storeId={storeId} id={value} />
      )}
    </aside>
  )
}

function Message({ children }: { children: ReactNode }) {
  return <p className="px-4 py-10 text-center text-sm text-muted-foreground sm:px-5">{children}</p>
}

// --- MM ---

/** Szkic do sprawdzenia i zatwierdzenia albo utworzona MM: w panelu asystenta i w oknie w Dokumentach. */
export function NoteView({ storeId, id }: { storeId: string; id: string }) {
  const note = useTransferNote(storeId, id)
  if (note.isPending) return <LoadingPanel className="m-4 h-64 rounded-xl" />
  if (note.isError) return <Message>Nie udało się wczytać MM. {describeError(note.error)}</Message>
  return note.data.status === 'DRAFT' ? (
    <DraftView storeId={storeId} note={note.data} />
  ) : (
    <CreatedView storeId={storeId} note={note.data} />
  )
}

function NoteHeader({ note, children }: { note: TransferNote; children?: ReactNode }) {
  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap items-start justify-between gap-2">
        {note.kind === 'REVERSAL' ? (
          <h2 className="min-w-0 text-lg font-semibold text-pretty wrap-anywhere">{transferTitle(note)}</h2>
        ) : (
          <h2 className="min-w-60 flex-1">
            <TransferDirection note={note} />
          </h2>
        )}
        <TransferNoteStatus note={note} />
      </div>
      {note.kind === 'RECEIPT' && note.sourceNumber && (
        <p className="text-sm tabular-nums">Numer w sklepie, który wydał towar: {note.sourceNumber}</p>
      )}
      {note.kind === 'REVERSAL' && note.targetName && <p className="text-sm">Sklep: {note.targetName}</p>}
      {children}
    </div>
  )
}

function Warning({ children }: { children: ReactNode }) {
  return (
    <p className="flex items-start gap-2 rounded-lg bg-amber-200 px-3 py-2 text-sm text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
      <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
      <span>{children}</span>
    </p>
  )
}

function DraftView({ storeId, note }: { storeId: string; note: TransferNote }) {
  const canEdit = useCanEditTransferNotes(note.kind)
  const { approve, cancel } = useTransferNoteActions(storeId)
  const [copies, setCopies] = useTransferCopies()
  const { unknown, ready } = openIssues(note)
  const reversal = note.kind === 'REVERSAL'
  const receipt = note.kind === 'RECEIPT'
  const linked = note.sourceNoteId !== null || note.sourceDocumentId !== null
  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 py-4 sm:px-5">
        <NoteHeader note={note}>
          {!reversal && !(receipt && linked) && <TargetField storeId={storeId} note={note} disabled={!canEdit} />}
          {note.warnings.map((warning) => (
            <Warning key={warning}>{warning}</Warning>
          ))}
          {receipt && linked && (
            <p className="text-sm text-muted-foreground">
              Wpisz, ile naprawdę przyszło. Pominięta pozycja zostanie do przyjęcia później.
            </p>
          )}
          {reversal && (
            <p className="text-sm text-muted-foreground">
              Ilość ze znakiem minus wraca na stan tego sklepu, z plusem dodatkowo z niego schodzi.
            </p>
          )}
        </NoteHeader>
        <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
          {note.lines.map((line) => (
            <DraftLine key={line.id} storeId={storeId} note={note} line={line} canEdit={canEdit} />
          ))}
          {note.lines.length === 0 && <li className="px-3 py-6 text-center text-sm">Szkic nie ma jeszcze pozycji.</li>}
        </ul>
        {canEdit && !reversal && <AddLine storeId={storeId} noteId={note.id} />}
      </div>
      {canEdit && (
        <div className="grid gap-3 border-t bg-card px-4 py-3 max-md:pl-16 sm:px-5">
          {needsTarget(note) && (
            <p className="text-sm font-medium text-red-800 dark:text-red-300">
              {receipt ? 'Wybierz sklep, od którego przyszedł towar.' : 'Wybierz sklep, dla którego jest MM.'}
            </p>
          )}
          {unknown.length > 0 && (
            <p className="text-sm font-medium text-red-800 dark:text-red-300">
              Wybierz artykuł albo {receipt ? 'pomiń' : 'usuń'}: {positions(unknown.length)}.
            </p>
          )}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <CopiesField value={copies} onChange={setCopies} />
            <div className="flex flex-wrap gap-2">
              <Button
                variant="ghost"
                loading={cancel.isPending}
                disabled={approve.isPending}
                onClick={() => cancel.mutate(note.id)}
              >
                Odrzuć szkic
              </Button>
              <Button
                loading={approve.isPending}
                disabled={needsTarget(note) || unknown.length > 0 || ready.length === 0}
                onClick={() => approve.mutate({ id: note.id, copies: Number(copies) })}
              >
                {receipt ? 'Przyjmij MM' : 'Utwórz MM'} ({positions(ready.length)})
              </Button>
            </div>
          </div>
        </div>
      )}
    </>
  )
}

/** Zamówienie albo sam sklep. Zamówienie wypełnia też ilości „zamówiono” i zostaje zrealizowane razem z MM. */
function TargetField({ storeId, note, disabled }: { storeId: string; note: TransferNote; disabled: boolean }) {
  const targets = useTransferTargets(storeId, !disabled)
  const { target } = useTransferNoteActions(storeId)
  const receipt = note.kind === 'RECEIPT'
  const options = useMemo(() => {
    const orders = receipt ? [] : (targets.data?.orders ?? [])
    const known = note.order && !orders.some(({ id }) => id === note.order?.id) ? [note.order, ...orders] : orders
    return [
      ...known.map((order) => ({
        value: `order:${order.id}`,
        label: `${order.storeNumber} ${order.storeName}, zamówienie na ${formatShortDate(order.deliveryDate)}${order.fulfilled ? ' (zrealizowane)' : ''}`,
      })),
      ...(targets.data?.stores ?? []).map((store) => ({
        value: `store:${store.id}`,
        label: `${store.number} ${store.name}${receipt ? '' : ', bez zamówienia'}`,
      })),
    ]
  }, [targets.data, note.order, receipt])
  const value = note.order ? `order:${note.order.id}` : note.targetStoreId ? `store:${note.targetStoreId}` : ''
  if (disabled) {
    return note.order && <p className="text-sm">Zamówienie na {formatShortDate(note.order.deliveryDate)}</p>
  }
  return (
    <SearchableSelectField
      label={receipt ? 'Od którego sklepu' : 'Dla kogo (zamówienie albo sklep)'}
      options={options}
      value={value}
      hint={
        receipt
          ? 'Tylko sklepy z tym samym NIP-em. Z innym NIP-em potrzebna jest faktura.'
          : !note.order
            ? note.targetName && !note.targetStoreId
              ? `Na kartce: ${note.targetName}. Nie znaleziono pasującego zamówienia.`
              : 'Bez wybranego zamówienia żadne nie zostanie oznaczone jako zrealizowane.'
            : undefined
      }
      onChange={(next) => {
        if (next === value) return
        const [kind, id] = next.split(':')
        target.mutate({
          id: note.id,
          orderId: kind === 'order' ? id : null,
          storeId: kind === 'store' ? id : null,
        })
      }}
    />
  )
}

function DraftLine({
  storeId,
  note,
  line,
  canEdit,
}: {
  storeId: string
  note: TransferNote
  line: TransferNoteLine
  canEdit: boolean
}) {
  const { change } = useTransferNoteActions(storeId)
  const reversal = line.source === 'CORRECTION'
  const receipt = note.kind === 'RECEIPT'
  const remove = receipt ? 'Pomiń' : 'Usuń z MM'
  const name = line.name ?? line.readName ?? line.ean ?? 'Pozycja'
  const update = (json: { code?: string; quantity?: number; removed?: boolean }) =>
    change.mutate({ id: note.id, lineId: line.id, ...json })

  if (line.removed) {
    return (
      <li className="flex items-center justify-between gap-3 px-3 py-2 text-sm text-muted-foreground">
        <span className="min-w-0 truncate line-through">{name}</span>
        {canEdit && (
          <Button variant="ghost" size="sm" disabled={change.isPending} onClick={() => update({ removed: false })}>
            <Undo2Icon data-icon="inline-start" />
            Przywróć
          </Button>
        )}
      </li>
    )
  }
  return (
    <li className={cn('grid gap-2 px-3 py-2.5', !line.itm8 && 'bg-red-100 dark:bg-red-950/50')}>
      <div className="flex items-start gap-3">
        <div className="min-w-0 flex-1">
          <p className="flex items-center gap-1 font-medium">
            <span className="min-w-0 wrap-anywhere">{name}</span>
            {line.itm8 && <ArticleStatsButton article={{ itm8: line.itm8, name: line.name, ean: line.ean }} />}
          </p>
          <p className="flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground tabular-nums">
            {line.ean && <span>EAN {line.ean}</span>}
            {line.sourceEan && line.sourceEan !== line.ean && <span>w tamtym sklepie EAN {line.sourceEan}</span>}
            {line.orderedQuantity !== null && (
              <span>
                {reversal ? 'Na MM' : receipt ? 'Do przyjęcia' : 'Zamówiono'}: {quantityText(line.orderedQuantity)}
              </span>
            )}
            {line.source === 'HANDWRITTEN' && (
              <span className="inline-flex items-center gap-1 rounded bg-sky-200 px-1.5 py-0.5 font-medium text-sky-950 dark:bg-sky-900/70 dark:text-sky-100">
                <PenLineIcon aria-hidden className="size-3" />
                dopisane{line.itm8 && line.readName && line.readName !== line.name ? `: „${line.readName}”` : ''}
              </span>
            )}
          </p>
        </div>
        <QuantityInput
          key={line.quantity}
          label={`Ilość: ${name}`}
          value={line.quantity}
          signed={reversal}
          disabled={!canEdit || change.isPending}
          onSave={(quantity) => update({ quantity })}
        />
        {canEdit && (
          <Button
            variant="ghost"
            size="icon-sm"
            aria-label={`${remove}: ${name}`}
            title={remove}
            disabled={change.isPending}
            onClick={() => update({ removed: true })}
          >
            <Trash2Icon />
          </Button>
        )}
      </div>
      {line.readNote && (
        <p className="flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
          <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
          {line.readNote}
        </p>
      )}
      {line.itm8 &&
        line.unit?.toLowerCase().startsWith('szt') &&
        line.quantity !== null &&
        !Number.isInteger(line.quantity) && (
          <p className="flex items-start gap-1 text-sm font-medium text-amber-900 dark:text-amber-200">
            <CircleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
            Towar na sztuki, a ilość jest z przecinkiem
          </p>
        )}
      {!line.itm8 && canEdit && (
        <div className="grid gap-2">
          <p className="text-sm font-medium">
            {line.candidates.length === 1
              ? 'Czy to ten artykuł?'
              : line.candidates.length > 1
                ? 'Który to artykuł?'
                : 'Nie ma podobnego artykułu, znajdź go w kartotece.'}
          </p>
          <div className="flex flex-wrap gap-2">
            {line.candidates.map((candidate) => (
              <Button
                key={candidate.itm8}
                variant="outline"
                className="h-auto min-h-9 flex-col items-start gap-0 py-1.5 text-left whitespace-normal"
                disabled={change.isPending}
                onClick={() => update({ code: candidate.itm8 })}
              >
                <span>
                  {candidate.name}
                  {candidate.brand && <> - {candidate.brand}</>}
                </span>
                <span className="text-xs text-muted-foreground tabular-nums">EAN {candidate.ean}</span>
              </Button>
            ))}
          </div>
          <ArticleSearch storeId={storeId} disabled={change.isPending} onPick={({ code }) => update({ code })} />
          {receipt && (
            <Button
              variant="outline"
              className="w-fit"
              disabled={change.isPending}
              onClick={() => update({ removed: true })}
            >
              Pomiń{line.sourceItm8 && ', przyjmę później'}
            </Button>
          )}
        </div>
      )}
    </li>
  )
}

/** Ilość zapisuje się po wyjściu z pola albo Enterze; zły wpis wraca do poprzedniej wartości. */
function QuantityInput({
  label,
  value,
  signed,
  disabled,
  onSave,
}: {
  label: string
  value: number | null
  signed: boolean
  disabled: boolean
  onSave: (value: number) => void
}) {
  const initial = value === null ? '' : quantityText(value)
  const [text, setText] = useState(initial)
  const save = () => {
    if (text === initial) return
    const next = parseQuantity(text, signed)
    if (next === null) {
      if (text.trim()) toast.error('Wpisz ilość, np. 2 albo 1,25')
      setText(initial)
      return
    }
    if (next === value) setText(initial)
    else onSave(next)
  }
  return (
    <div className="flex shrink-0 items-center gap-1.5">
      <Input
        aria-label={label}
        inputMode={signed ? 'text' : 'decimal'}
        autoComplete="off"
        placeholder="brak"
        value={text}
        disabled={disabled}
        onChange={(event) => setText(event.target.value)}
        onBlur={save}
        onKeyDown={(event) => {
          if (event.key === 'Enter') event.currentTarget.blur()
        }}
        className={cn(
          'h-9 w-20 bg-background text-right tabular-nums',
          value === null && 'border-amber-500 dark:border-amber-600',
        )}
      />
    </div>
  )
}

type PickedArticle = { code: string; name: string }

const NO_PRODUCTS = new Set<string>()

/** Artykuł z kartoteki po nazwie, marce albo kodzie; zeskanowany EAN działa od razu, bez wybierania z listy. */
function ArticleSearch({
  storeId,
  onPick,
  disabled,
}: {
  storeId: string
  onPick: (article: PickedArticle) => void
  disabled?: boolean
}) {
  return (
    <ProductSearchField
      source={{ storeId }}
      addedProductIds={NO_PRODUCTS}
      disabled={disabled}
      placeholder="Szukaj w kartotece: nazwa, marka, EAN"
      onAdd={({ itm8, name, ean }) => onPick({ code: itm8, name: name ?? ean })}
      onCode={(code) => onPick({ code, name: `EAN ${code}` })}
    />
  )
}

function AddLine({ storeId, noteId }: { storeId: string; noteId: string }) {
  const { add } = useTransferNoteActions(storeId)
  const [article, setArticle] = useState<PickedArticle | null>(null)
  const [quantity, setQuantity] = useState('')
  const parsed = parseQuantity(quantity)
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!article || !parsed) return
    add.mutate(
      { id: noteId, items: [{ code: article.code, quantity: parsed }] },
      {
        onSuccess: () => {
          setArticle(null)
          setQuantity('')
        },
      },
    )
  }
  return (
    <section className="grid gap-2">
      <h3 className="font-medium">Dodaj artykuł</h3>
      {article ? (
        <form className="flex flex-wrap items-center gap-2" onSubmit={submit}>
          <p className="min-w-48 flex-1 font-medium wrap-anywhere">{article.name}</p>
          <TextField
            label="Ilość"
            inputMode="decimal"
            autoComplete="off"
            autoFocus
            className="w-28"
            value={quantity}
            onChange={(event) => setQuantity(event.target.value)}
          />
          <Button type="submit" variant="outline" size="lg" loading={add.isPending} disabled={!parsed}>
            <PlusIcon data-icon="inline-start" />
            Dodaj
          </Button>
          <Button variant="ghost" size="lg" disabled={add.isPending} onClick={() => setArticle(null)}>
            Zmień
          </Button>
        </form>
      ) : (
        <ArticleSearch storeId={storeId} onPick={setArticle} />
      )}
    </section>
  )
}

const FILES = [
  { format: 'proto', label: 'Protokół' },
  { format: 'xlsx', label: 'Excel' },
  { format: 'xml', label: 'XML dla sklepu' },
] as const

function CreatedView({ storeId, note }: { storeId: string; note: TransferNote }) {
  const canEdit = useCanEditTransferNotes(note.kind)
  const receipt = note.kind === 'RECEIPT'
  const { retry, restore, cancel } = useTransferNoteActions(storeId)
  const busy = retry.isPending || restore.isPending || cancel.isPending
  const { status } = note
  const lines = openIssues(note).ready
  const download = (format: (typeof FILES)[number]['format']) =>
    downloadFile(transferFilePath(storeId, note.id, format)).catch((error: Error) =>
      toast.error('Nie udało się pobrać pliku', { description: describeError(error) }),
    )
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 py-4 sm:px-5">
      <NoteHeader note={note}>
        {note.documentNumber && <p className="text-sm tabular-nums">Numer w Mercalys: {note.documentNumber}</p>}
        {note.order && (
          <p className="text-sm">
            Zamówienie na {formatShortDate(note.order.deliveryDate)}:{' '}
            {note.order.fulfilled ? 'zrealizowane' : 'otwarte'}
          </p>
        )}
        {note.orderMessage && <Warning>{note.orderMessage}</Warning>}
        {status === 'FAILED' && (
          <div className="grid gap-1 text-sm">
            {note.failure && <p className="wrap-anywhere whitespace-pre-line text-destructive">{note.failure}</p>}
            <p>
              Zanim klikniesz „Ponów”, sprawdź w Mercalys, czy {receipt ? 'ten dokument' : 'ta MM'} już nie powstał
              {receipt ? '' : 'a'}.
            </p>
          </div>
        )}
        {canEdit && (status === 'FAILED' || status === 'WAITING' || status === 'CANCELLED') && (
          <div className="flex flex-wrap gap-2">
            {status === 'FAILED' && (
              <Button loading={retry.isPending} disabled={busy} onClick={() => retry.mutate(note.id)}>
                Ponów
              </Button>
            )}
            {status === 'CANCELLED' ? (
              <Button
                variant="outline"
                loading={restore.isPending}
                disabled={busy}
                onClick={() => restore.mutate(note.id)}
              >
                Przywróć
              </Button>
            ) : (
              <Button variant="ghost" loading={cancel.isPending} disabled={busy} onClick={() => cancel.mutate(note.id)}>
                {receipt ? 'Anuluj przyjęcie' : 'Anuluj MM'}
              </Button>
            )}
          </div>
        )}
      </NoteHeader>
      {note.approvedAt && (
        <section className="grid gap-2">
          <h3 className="font-medium">Wydruk i pliki</h3>
          <div className="flex flex-wrap gap-2">
            <TransferPrintButtons storeId={storeId} note={note} />
            {FILES.filter(({ format }) => !receipt || format !== 'xml').map(({ format, label }) => (
              <Button key={format} variant="outline" onClick={() => void download(format)}>
                <DownloadIcon data-icon="inline-start" />
                {label}
              </Button>
            ))}
          </div>
          <p className="text-sm text-muted-foreground">
            {note.kind === 'ISSUE' &&
              'Gdy komputer sklepu utworzy MM, drugi sklep zobaczy ją w Dokumentach i kliknie „Przyjmij MM”. '}
            Protokół pobieraj tylko do ręcznego wczytania: komputer sklepu wczytuje go sam.
          </p>
        </section>
      )}
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {lines.map((line) => (
          <li key={line.id} className="flex items-center gap-3 px-3 py-2">
            <div className="min-w-0 flex-1">
              <p className="flex items-center gap-1 text-sm font-medium">
                <span className="min-w-0 wrap-anywhere">{line.name}</span>
                {line.itm8 && <ArticleStatsButton article={{ itm8: line.itm8, name: line.name, ean: line.ean }} />}
              </p>
              <p className="text-xs text-muted-foreground tabular-nums">EAN {line.ean}</p>
            </div>
            <span className="text-sm font-medium whitespace-nowrap tabular-nums">
              {line.quantity !== null && quantityText(line.quantity)}
            </span>
          </li>
        ))}
      </ul>
    </div>
  )
}

// --- wycofanie i poprawa ---

function SourcePicker({ storeId, onCreated }: { storeId: string; onCreated: (note: TransferNote) => void }) {
  const sources = useTransferSources(storeId)
  const [query, setQuery] = useState('')
  const [selected, setSelected] = useState<TransferSource | null>(null)
  if (selected) {
    return (
      <CorrectionView
        key={sourceKey(selected)}
        storeId={storeId}
        source={selected}
        onBack={() => setSelected(null)}
        onCreated={onCreated}
      />
    )
  }
  if (sources.isPending) return <LoadingPanel className="m-4 h-64 rounded-xl" />
  if (sources.isError) return <Message>Nie udało się wczytać listy MM. {describeError(sources.error)}</Message>
  if (sources.data.length === 0) return <Message>W ostatnich 60 dniach nie ma MM, którą można wycofać.</Message>
  const visible = sources.data.filter((source) =>
    matchesSearch([source.number, source.targetName ?? '', formatShortDate(source.date)], query),
  )
  return (
    <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto px-4 py-4 sm:px-5">
      <TextField label="Szukaj: numer albo sklep" value={query} onChange={(event) => setQuery(event.target.value)} />
      <ul className="divide-y rounded-lg border bg-background dark:bg-input/20">
        {visible.map((source) => (
          <li key={sourceKey(source)}>
            <button
              type="button"
              onClick={() => setSelected(source)}
              className="flex w-full items-center gap-3 px-3 py-2.5 text-left transition-colors outline-none hover:bg-muted focus-visible:bg-muted"
            >
              <span className="w-24 shrink-0 text-sm tabular-nums">{formatShortDate(source.date)}</span>
              <span className="min-w-0 flex-1">
                <span className="block truncate font-medium">{source.targetName ?? 'Sklep nieznany'}</span>
                <span className="block text-xs text-muted-foreground tabular-nums">
                  {source.number} · {positions(source.lineCount)}
                </span>
              </span>
              <ChevronRightIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
            </button>
          </li>
        ))}
        {visible.length === 0 && <li className="px-3 py-6 text-center text-sm">Żadna MM nie pasuje.</li>}
      </ul>
    </div>
  )
}

function CorrectionView({
  storeId,
  source,
  onBack,
  onCreated,
}: {
  storeId: string
  source: TransferSource
  onBack: () => void
  onCreated: (note: TransferNote) => void
}) {
  const canEdit = useCanEditTransferNotes()
  const details = useTransferSource(storeId, source)
  const { correct } = useTransferNoteActions(storeId)
  /** Ile ma zostać na MM; brak wpisu = bez zmian. */
  const [left, setLeft] = useState<Record<string, string>>({})
  const lines = details.data?.lines ?? []
  const changes = lines.flatMap((line) => {
    const text = left[line.itm8]
    if (text === undefined) return []
    const quantity = parseQuantity(text)
    return quantity === line.quantity ? [] : [{ itm8: line.itm8, quantity, before: line.quantity }]
  })
  const invalid = changes.some(({ quantity }) => quantity === null)
  const all = lines.length > 0 && lines.every((line) => parseQuantity(left[line.itm8] ?? '') === 0)

  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 py-4 sm:px-5">
        <div>
          <Button variant="ghost" size="sm" className="-ml-2" onClick={onBack}>
            <ArrowLeftIcon data-icon="inline-start" />
            Lista MM
          </Button>
          <h2 className="mt-1 text-lg font-semibold wrap-anywhere">{source.targetName ?? 'Sklep nieznany'}</h2>
          <p className="text-sm text-muted-foreground tabular-nums">
            {source.number} · {formatShortDate(source.date)}
          </p>
        </div>
        {details.isPending ? (
          <LoadingPanel className="h-64 rounded-xl" />
        ) : details.isError ? (
          <Message>Nie udało się wczytać MM. {describeError(details.error)}</Message>
        ) : lines.length === 0 ? (
          <Message>Ta MM jest już cała wycofana.</Message>
        ) : (
          <>
            {canEdit && (
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-sm">Wpisz, ile ma zostać na MM. Zero wycofuje pozycję.</p>
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() => setLeft(all ? {} : Object.fromEntries(lines.map((line) => [line.itm8, '0'])))}
                >
                  {all ? 'Przywróć ilości' : 'Wycofaj całą MM'}
                </Button>
              </div>
            )}
            <div className="overflow-x-auto rounded-lg border bg-background dark:bg-input/20">
              <table className="w-full text-sm tabular-nums">
                <thead className="text-xs text-muted-foreground">
                  <tr className="border-b">
                    <th className="px-3 py-2 text-left font-medium">Artykuł</th>
                    <th className="px-2 py-2 text-right font-medium">Na MM</th>
                    <th className="px-2 py-2 text-right font-medium">Ma zostać</th>
                    <th className="px-3 py-2 text-right font-medium">Zmiana</th>
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {lines.map((line) => {
                    const text = left[line.itm8] ?? quantityText(line.quantity)
                    const quantity = parseQuantity(text)
                    const difference = quantity === null ? null : Math.round((quantity - line.quantity) * 1000) / 1000
                    return (
                      <tr key={line.itm8}>
                        <td className="px-3 py-2">
                          <span className="flex items-center gap-1 font-medium">
                            <span className="min-w-0 wrap-anywhere">{line.name}</span>
                            <ArticleStatsButton article={{ itm8: line.itm8, name: line.name, ean: line.ean }} />
                          </span>
                          <span className="text-xs text-muted-foreground">EAN {line.ean}</span>
                        </td>
                        <td className="px-2 py-2 text-right whitespace-nowrap">{quantityText(line.quantity)}</td>
                        <td className="px-2 py-2 text-right">
                          <Input
                            aria-label={`Ma zostać: ${line.name ?? line.itm8}`}
                            aria-invalid={quantity === null ? true : undefined}
                            inputMode="decimal"
                            autoComplete="off"
                            disabled={!canEdit}
                            value={text}
                            onFocus={(event) => event.currentTarget.select()}
                            onChange={(event) => {
                              const { value } = event.target
                              setLeft((current) => ({ ...current, [line.itm8]: value }))
                            }}
                            className="ml-auto h-9 w-20 text-right tabular-nums"
                          />
                        </td>
                        <td
                          className={cn(
                            'px-3 py-2 text-right font-semibold whitespace-nowrap',
                            difference !== null && difference < 0 && 'text-red-700 dark:text-red-300',
                            difference !== null && difference > 0 && 'text-emerald-700 dark:text-emerald-300',
                          )}
                        >
                          {difference ? `${difference > 0 ? '+' : ''}${quantityText(difference)}` : ''}
                        </td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            </div>
          </>
        )}
      </div>
      {canEdit && (
        <div className="flex flex-wrap items-center justify-between gap-3 border-t bg-card px-4 py-3 max-md:pl-16 sm:px-5">
          <p className="text-sm text-muted-foreground">
            {invalid ? 'Popraw ilości zaznaczone na czerwono.' : `Zmienia się: ${positions(changes.length)}`}
          </p>
          <Button
            loading={correct.isPending}
            disabled={changes.length === 0 || invalid}
            onClick={() =>
              correct.mutate(
                {
                  noteId: source.noteId,
                  documentId: source.noteId ? null : source.documentId,
                  lines: changes.map(({ itm8, quantity }) => ({ itm8, quantity: quantity ?? 0 })),
                },
                { onSuccess: onCreated },
              )
            }
          >
            Dalej, sprawdź i utwórz
          </Button>
        </div>
      )}
    </>
  )
}
