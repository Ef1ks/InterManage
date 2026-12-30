import { type KeyboardEvent, useDeferredValue, useRef, useState } from 'react'
import { MessageSquarePlusIcon, Trash2Icon } from 'lucide-react'
import { toast } from 'sonner'

import { TextField } from '@/components/form/text-field'
import { LoadingPanel } from '@/components/LoadingPanel'
import { SearchInput } from '@/components/SearchInput'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { positions } from '@/features/assistant/transfer-notes'
import { formatDocumentDate, formatQuantity } from '@/features/documents/format'
import { ApiError } from '@/lib/api'
import { matchesSearch } from '@/lib/search'
import { cn } from '@/lib/utils'

import { type CountItem, type CountSheet, type TransferMovement, useCountSheet, useSubmitCount } from './api'
import { ArticleSearch, type PickedArticle } from './note-parts'
import { parseQuantity } from './quantity'

type Props = {
  storeId: string
  movement: TransferMovement
  open: boolean
  onOpenChange: (open: boolean) => void
}

/** „Przyjęcie MM” na komputerze: to samo liczenie co w telefonie magazyniera, z ilością z dokumentu obok. */
export function CountDialog({ storeId, movement, open, onOpenChange }: Props) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="flex max-h-[min(90dvh,52rem)] flex-col gap-0 overflow-hidden p-0 sm:max-w-2xl">
        {open && <CountView storeId={storeId} movement={movement} onClose={() => onOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

function CountView({ storeId, movement, onClose }: Omit<Props, 'open' | 'onOpenChange'> & { onClose: () => void }) {
  const sheet = useCountSheet(storeId, movement)
  return (
    <>
      <DialogHeader className="border-b px-4 py-3 pr-12 sm:px-5">
        <DialogTitle>Przyjęcie MM od {movement.fromStore}</DialogTitle>
        <DialogDescription className="tabular-nums">
          {movement.number} · {formatDocumentDate(movement.date)}
        </DialogDescription>
      </DialogHeader>
      {sheet.isPending ? (
        <LoadingPanel className="m-4 h-64 rounded-xl" />
      ) : sheet.isError ? (
        <p className="px-4 py-10 text-center text-sm">
          {sheet.error instanceof ApiError ? sheet.error.message : 'Nie udało się wczytać artykułów.'}
        </p>
      ) : (
        <CountForm storeId={storeId} movement={movement} sheet={sheet.data} onClose={onClose} />
      )}
    </>
  )
}

type Extra = PickedArticle & { quantity: string }
type Draft = { quantities: Record<string, string>; notes: Record<string, string>; extras: Extra[] }

const EMPTY: Draft = { quantities: {}, notes: {}, extras: [] }

/** Wpisane ilości przeżywają zamknięcie okna i odświeżenie strony, aż do zatwierdzenia. */
function useCountDraft(key: string) {
  const [draft, setDraft] = useState<Draft>(() => {
    try {
      return { ...EMPTY, ...(JSON.parse(localStorage.getItem(key) ?? '{}') as Partial<Draft>) }
    } catch {
      return EMPTY
    }
  })
  const change = (next: Draft) => {
    setDraft(next)
    try {
      localStorage.setItem(key, JSON.stringify(next))
    } catch {
      // Bez pamięci przeglądarki ilości zostają tylko w otwartym oknie.
    }
  }
  return [draft, change] as const
}

function CountForm({
  storeId,
  movement,
  sheet,
  onClose,
}: {
  storeId: string
  movement: TransferMovement
  sheet: CountSheet
  onClose: () => void
}) {
  const { task, items } = sheet
  const key = `intermanage.transferCount.${storeId}.${task.noteId ?? task.documentId}${task.recount ? '.2' : ''}`
  const [draft, setDraft] = useCountDraft(key)
  const [query, setQuery] = useState('')
  const deferredQuery = useDeferredValue(query)
  const [checking, setChecking] = useState(false)
  const checkingSince = useRef(0)
  const submit = useSubmitCount(storeId, movement)
  const listRef = useRef<HTMLUListElement>(null)
  const searchRef = useRef<HTMLInputElement>(null)

  const typed = (item: CountItem) => (draft.quantities[item.key] ?? '').trim()
  const visible = items.filter((item) =>
    matchesSearch([item.name, item.brand, item.ean, ...item.codes], deferredQuery.trim()),
  )
  /** Puste pole przyjmuje ilość z dokumentu; brak towaru wpisuje się jako 0. */
  const arrived = (item: CountItem) => (typed(item) ? parseQuantity(typed(item)) : item.issued)
  const empty = items.filter((item) => !typed(item))
  const different = items.filter((item) => arrived(item) !== item.issued)
  const wrong =
    items.filter((item) => typed(item) && parseQuantity(typed(item)) === null).length +
    draft.extras.filter((extra) => !parseQuantity(extra.quantity)).length

  const setQuantity = (item: CountItem, value: string) =>
    setDraft({ ...draft, quantities: { ...draft.quantities, [item.key]: value } })
  const setExtra = (code: string, quantity: string) =>
    setDraft({
      ...draft,
      extras: draft.extras.map((extra) => (extra.code === code ? { ...extra, quantity } : extra)),
    })

  /** Zeskanowany kod albo jedyny wynik: od razu do pola ilości tej pozycji. */
  const goToResult = () => {
    const input = listRef.current?.querySelector('input')
    input?.focus()
    input?.select()
  }

  /** Enter wraca do szukania następnego towaru, a bez szukania przechodzi do następnego pola. */
  const onEnter = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key !== 'Enter') return
    event.preventDefault()
    if (query) {
      setQuery('')
      searchRef.current?.focus()
      return
    }
    const all = [...(listRef.current?.querySelectorAll<HTMLInputElement>('input[data-quantity]') ?? [])]
    all[all.indexOf(event.currentTarget) + 1]?.focus()
  }

  const check = () => {
    checkingSince.current = Date.now()
    setChecking(true)
  }

  /** „Zatwierdź” stoi w miejscu „Dalej”: drugie stuknięcie podwójnego kliknięcia nie zatwierdza bez czytania. */
  const save = () => {
    if (Date.now() - checkingSince.current < 600) return
    submit.mutate(
      {
        lines: items.map((item) => ({
          key: item.key,
          quantity: arrived(item),
          note: draft.notes[item.key]?.trim() || undefined,
        })),
        extras: draft.extras.map((extra) => ({ code: extra.code, quantity: parseQuantity(extra.quantity) ?? 0 })),
      },
      {
        onSuccess: ({ confirmed }) => {
          localStorage.removeItem(key)
          toast.success(confirmed ? 'Potwierdzono wcześniejsze ilości' : 'MM przyjęta', {
            description: confirmed
              ? `${task.fromStore} zobaczy, że po ponownym przeliczeniu ilości są te same.`
              : 'Teraz trzeba kliknąć „Przyjmij MM” na komputerze.',
          })
          onClose()
        },
        onError: (error) => {
          setChecking(false)
          toast.error(error instanceof ApiError ? error.message : 'Nie udało się zapisać przeliczenia')
        },
      },
    )
  }

  if (checking) {
    return (
      <>
        <div className="min-h-0 flex-1 overflow-y-auto px-4 py-4 sm:px-5">
          <h3 className="font-medium">
            {different.length > 0
              ? `Inaczej niż na dokumencie: ${positions(different.length)}`
              : 'Zgadza się z dokumentem'}
          </h3>
          <p className="mt-1 text-sm text-muted-foreground">
            {empty.length > 0
              ? `Z ilością z dokumentu zapisze się bez wpisywania: ${positions(empty.length)}. Zatwierdź tylko wtedy, gdy ten towar naprawdę przyszedł.`
              : 'Każda pozycja ma wpisaną ilość.'}
          </p>
          {different.length > 0 && (
            <ul className="mt-3 divide-y rounded-lg border bg-background dark:bg-input/20">
              {different.map((item) => (
                <li key={item.key} className="flex items-center gap-3 px-3 py-2">
                  <ItemName item={item} />
                  <p className="shrink-0 text-right text-sm tabular-nums">
                    <span className="block text-muted-foreground">Dokument: {formatQuantity(item.issued)}</span>
                    <span className="block font-semibold">Przyszło: {formatQuantity(arrived(item) ?? 0)}</span>
                  </p>
                </li>
              ))}
            </ul>
          )}
        </div>
        <div className="flex flex-wrap justify-end gap-2 border-t bg-card px-4 py-3 sm:px-5">
          <Button variant="outline" size="lg" disabled={submit.isPending} onClick={() => setChecking(false)}>
            Wróć do liczenia
          </Button>
          <Button size="lg" loading={submit.isPending} onClick={save}>
            Zatwierdź przyjęcie
          </Button>
        </div>
      </>
    )
  }

  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 py-4 sm:px-5">
        {task.recount && task.reason && (
          <p className="rounded-lg bg-amber-200 px-3 py-2 text-sm wrap-anywhere text-amber-950 dark:bg-amber-900/70 dark:text-amber-100">
            <strong>Przelicz jeszcze raz:</strong> {task.reason}
          </p>
        )}
        <p className="text-sm">
          Wpisz tylko to, co przyszło inaczej niż na dokumencie. Puste pole przyjmie ilość z dokumentu, a gdy towaru nie
          ma, wpisz 0.
        </p>
        <SearchInput
          inputRef={searchRef}
          autoFocus
          value={query}
          onChange={setQuery}
          onEnter={goToResult}
          placeholder="Szukaj: nazwa, marka, EAN"
        />
        <ul ref={listRef} className="divide-y rounded-lg border bg-background dark:bg-input/20">
          {visible.map((item) => {
            const value = draft.quantities[item.key] ?? ''
            const invalid = value.trim() !== '' && parseQuantity(value) === null
            const note = draft.notes[item.key]
            const name = item.name ?? item.ean ?? 'Pozycja'
            return (
              <li key={item.key} className="grid gap-2 px-3 py-2.5">
                <div className="flex items-center gap-3">
                  <ItemName item={item} issued />
                  <Button
                    variant="ghost"
                    size="icon"
                    aria-label={`Uwaga: ${name}`}
                    title="Dodaj uwagę"
                    className={cn(note !== undefined && 'invisible')}
                    onClick={() => setDraft({ ...draft, notes: { ...draft.notes, [item.key]: '' } })}
                  >
                    <MessageSquarePlusIcon />
                  </Button>
                  <Input
                    data-quantity
                    aria-label={`Ile przyszło: ${name}`}
                    aria-invalid={invalid ? true : undefined}
                    inputMode="decimal"
                    autoComplete="off"
                    placeholder={formatQuantity(item.issued)}
                    value={value}
                    onFocus={(event) => event.currentTarget.select()}
                    onChange={(event) => setQuantity(item, event.target.value)}
                    onKeyDown={onEnter}
                    className="h-10 w-24 shrink-0 bg-background text-right text-base tabular-nums"
                  />
                </div>
                {note !== undefined && (
                  <Input
                    aria-label={`Uwaga: ${name}`}
                    placeholder="Uwaga, np. uszkodzone opakowanie"
                    maxLength={300}
                    value={note}
                    onChange={(event) =>
                      setDraft({ ...draft, notes: { ...draft.notes, [item.key]: event.target.value } })
                    }
                    className="h-9 bg-background"
                  />
                )}
              </li>
            )
          })}
          {visible.length === 0 && (
            <li className="px-3 py-6 text-center text-sm">
              Tego towaru nie ma na MM. Jeśli przyszedł, dodaj go niżej.
            </li>
          )}
        </ul>
        <section className="grid gap-2">
          <h3 className="font-medium">Przyszło coś spoza listy?</h3>
          {draft.extras.map((extra) => (
            <div key={extra.code} className="flex items-center gap-3 rounded-lg border px-3 py-2">
              <p className="min-w-0 flex-1 font-medium wrap-anywhere">{extra.name}</p>
              <TextField
                label="Ilość"
                inputMode="decimal"
                autoComplete="off"
                autoFocus={!extra.quantity}
                className="w-24"
                value={extra.quantity}
                onChange={(event) => setExtra(extra.code, event.target.value)}
              />
              <Button
                variant="ghost"
                size="icon"
                aria-label={`Usuń: ${extra.name}`}
                title="Usuń"
                onClick={() => setDraft({ ...draft, extras: draft.extras.filter(({ code }) => code !== extra.code) })}
              >
                <Trash2Icon />
              </Button>
            </div>
          ))}
          <ArticleSearch
            storeId={storeId}
            onPick={(article) => {
              if (draft.extras.some(({ code }) => code === article.code)) return
              setDraft({ ...draft, extras: [...draft.extras, { ...article, quantity: '' }] })
            }}
          />
        </section>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3 border-t bg-card px-4 py-3 sm:px-5">
        <p className="text-sm tabular-nums">
          {wrong > 0
            ? `Popraw ilości: ${wrong}`
            : different.length + draft.extras.length > 0
              ? `Inaczej niż na dokumencie: ${different.length + draft.extras.length}`
              : positions(items.length)}
        </p>
        <Button size="lg" disabled={wrong > 0} onClick={check}>
          {wrong + different.length + draft.extras.length > 0 ? 'Dalej' : 'Wszystko się zgadza'}
        </Button>
      </div>
    </>
  )
}

function ItemName({ item, issued = false }: { item: CountItem; issued?: boolean }) {
  return (
    <div className="min-w-0 flex-1">
      <p className="font-medium wrap-anywhere">{item.name ?? 'Artykuł bez nazwy'}</p>
      <p className="text-xs text-muted-foreground tabular-nums">
        {[item.brand, item.ean && `EAN ${item.ean}`].filter(Boolean).join(' · ')}
      </p>
      {issued && (
        <p className="text-sm tabular-nums">
          Na dokumencie:{' '}
          <strong>
            {formatQuantity(item.issued)} {item.unit}
          </strong>
        </p>
      )}
    </div>
  )
}
