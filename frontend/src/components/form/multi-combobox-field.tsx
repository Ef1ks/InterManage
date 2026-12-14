import {
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
  type ReactNode,
} from 'react'
import { Combobox } from '@base-ui/react/combobox'
import { ChevronRightIcon, XIcon } from 'lucide-react'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

import { CheckBoxMark } from './check-box-mark'

export type ComboboxOption = {
  value: string
  /** Tekst pozycji; po nim działa wyszukiwanie, więc dołącz do niego wszystko, po czym szukamy (np. numer i nazwę). */
  label: string
  hint?: string
}

type MultiComboboxFieldProps = {
  label: string
  /** Opis nad polem. */
  description?: ReactNode
  /** Podpowiedź pod polem, jak w `TextField`: pola w jednym rzędzie zaczynają się na tej samej wysokości. */
  hint?: ReactNode
  options: ComboboxOption[]
  /** Wybrane wartości. */
  value: string[]
  onChange: (value: string[]) => void
  placeholder?: string
  /** Gdy wyszukiwanie nic nie znalazło. */
  emptyText?: string
  error?: string
  /** Etykieta tylko dla czytników ekranu, gdy pole opisuje otaczający wiersz (np. pasek filtrów). */
  hideLabel?: boolean
  className?: string
  /**
   * Opóźnienie (ms) przekazania wyboru do `onChange`: pole od razu pokazuje zaznaczenie, a filtr strony przelicza się
   * dopiero po chwili spokoju (np. przy zaznaczaniu kilku marek przeciągnięciem). Zamknięcie listy zatwierdza od razu.
   */
  commitDelay?: number
}

/** Wybór pokazany od razu, a do `onChange` przekazany po `delay` ms bez zmian; `flush` zatwierdza oczekujący wybór. */
function useDelayedCommit(value: string[], onChange: (value: string[]) => void, delay: number | undefined) {
  const [draft, setDraft] = useState<string[] | null>(null)
  const pending = useRef<{ next: string[]; timer: number } | null>(null)
  const latestOnChange = useRef(onChange)
  useLayoutEffect(() => {
    latestOnChange.current = onChange
  }, [onChange])

  const flush = () => {
    const waiting = pending.current
    if (!waiting) return
    window.clearTimeout(waiting.timer)
    pending.current = null
    setDraft(null)
    latestOnChange.current(waiting.next)
  }

  // Wyjście ze strony w trakcie odliczania nie gubi wyboru.
  useEffect(
    () => () => {
      const waiting = pending.current
      if (!waiting) return
      window.clearTimeout(waiting.timer)
      pending.current = null
      latestOnChange.current(waiting.next)
    },
    [],
  )

  const change = (next: string[]) => {
    if (!delay) return onChange(next)
    if (pending.current) window.clearTimeout(pending.current.timer)
    setDraft(next)
    pending.current = { next, timer: window.setTimeout(flush, delay) }
  }

  return { shown: draft ?? value, change, flush }
}

/** Małe litery bez polskich znaków, żeby „mieso” znalazło „MIĘSO”. */
const normalize = (text: string) =>
  text.toLocaleLowerCase('pl').normalize('NFD').replace(/\p{M}/gu, '').replace(/ł/g, 'l').trim()

/**
 * Pozycje pasujące do wpisanego tekstu, od najtrafniejszych: najpierw te, które się od niego zaczynają (wpisane „36”
 * daje rejon 36 i jego rodziny „36 …”), potem te, w których od niego zaczyna się dalsze słowo („01 36”), na końcu
 * dopasowania w środku słowa. W każdej grupie kolejność listy zostaje.
 */
function rankOptions(options: ComboboxOption[], query: string): ComboboxOption[] {
  const needle = normalize(query)
  if (!needle) return options
  const groups: ComboboxOption[][] = [[], [], []]
  for (const option of options) {
    const label = normalize(option.label)
    const at = label.indexOf(needle)
    if (at < 0) continue
    if (at === 0) groups[0].push(option)
    else if (label.includes(` ${needle}`)) groups[1].push(option)
    else groups[2].push(option)
  }
  return groups.flat()
}

/** Odległość od krawędzi listy (px), przy której lista przewija się sama w trakcie przeciągania. */
const EDGE = 28

/**
 * Zaznaczanie kilku pozycji przeciągnięciem myszy po liście: wciśnięcie na pozycji i przejazd po kolejnych ustawia je
 * wszystkie na stan przeciwny do pierwszej (pierwsza niezaznaczona = zaznaczanie, zaznaczona = odznaczanie). Zwykły
 * klik działa jak dotąd, bo tryb przeciągania rusza dopiero po wejściu na inną pozycję. Przy górnej i dolnej krawędzi
 * lista przewija się sama. Puszczenie przycisku po przeciągnięciu nie przełącza już pozycji pod kursorem (Base UI
 * zaznacza też pozycję, na której puszczono mysz).
 */
function useDragSelect(value: string[], onChange: (value: string[]) => void) {
  const current = useRef(value)
  useLayoutEffect(() => {
    current.current = value
  }, [value])
  const state = useRef<{ start: string; add: boolean; dragged: boolean } | null>(null)
  const scroll = useRef<{ list: HTMLElement; speed: number; frame: number } | null>(null)

  const apply = (item: string) => {
    const drag = state.current
    if (!drag) return
    const has = current.current.includes(item)
    if (has === drag.add) return
    const next = drag.add ? [...current.current, item] : current.current.filter((entry) => entry !== item)
    current.current = next
    onChange(next)
  }

  const stopScroll = () => {
    if (scroll.current) cancelAnimationFrame(scroll.current.frame)
    scroll.current = null
  }

  const end = () => {
    window.removeEventListener('pointerup', end)
    window.removeEventListener('blur', end)
    stopScroll()
    // Klik i mouseup po przeciągnięciu przychodzą po pointerup, więc znacznik zostaje do następnego wciśnięcia.
    if (state.current) state.current = { ...state.current, start: '' }
  }

  const blockAfterDrag = (event: { stopPropagation: () => void; preventDefault: () => void }) => {
    if (state.current?.dragged) {
      event.stopPropagation()
      event.preventDefault()
    }
  }

  return {
    listProps: {
      onClickCapture: blockAfterDrag,
      onMouseUpCapture: blockAfterDrag,
      onPointerMove: (event: ReactPointerEvent<HTMLElement>) => {
        if (!state.current?.start || !(event.buttons & 1)) return
        const list = event.currentTarget
        const box = list.getBoundingClientRect()
        const speed =
          event.clientY < box.top + EDGE
            ? -Math.ceil((box.top + EDGE - event.clientY) / 3)
            : event.clientY > box.bottom - EDGE
              ? Math.ceil((event.clientY - box.bottom + EDGE) / 3)
              : 0
        if (speed === 0) return stopScroll()
        if (scroll.current) {
          scroll.current.speed = speed
          return
        }
        const step = () => {
          if (!scroll.current) return
          scroll.current.list.scrollTop += scroll.current.speed
          scroll.current.frame = requestAnimationFrame(step)
        }
        scroll.current = { list, speed, frame: requestAnimationFrame(step) }
      },
    },
    itemProps: (item: string) => ({
      onPointerDown: (event: ReactPointerEvent<HTMLElement>) => {
        state.current = null
        if (event.button !== 0 || event.pointerType !== 'mouse') return
        state.current = { start: item, add: !current.current.includes(item), dragged: false }
        window.addEventListener('pointerup', end)
        window.addEventListener('blur', end)
      },
      onPointerEnter: (event: ReactPointerEvent<HTMLElement>) => {
        const drag = state.current
        if (!drag?.start || !(event.buttons & 1) || (item === drag.start && !drag.dragged)) return
        if (!drag.dragged) {
          drag.dragged = true
          apply(drag.start)
        }
        apply(item)
      },
    }),
  }
}

/**
 * Wybór wielu pozycji z długiej listy z wyszukiwarką (np. sklepy pracownika). Wybrane pozycje są etykietami
 * w polu, lista podpowiedzi filtruje się po wpisanym tekście, a kilka pozycji naraz zaznacza przeciągnięcie myszą po
 * liście. Z react-hook-form używaj przez `Controller`.
 */
export function MultiComboboxField({
  label,
  description,
  hint,
  options,
  value,
  onChange,
  placeholder = 'Szukaj…',
  emptyText = 'Nic nie znaleziono',
  error,
  hideLabel = false,
  className,
  commitDelay,
}: MultiComboboxFieldProps) {
  const id = useId()
  const anchorRef = useRef<HTMLDivElement | null>(null)
  const commit = useDelayedCommit(value, onChange, commitDelay)
  const shown = commit.shown
  const selected = useMemo(() => options.filter((option) => shown.includes(option.value)), [options, shown])
  // Lista zostaje otwarta po każdym zaznaczeniu, więc zamyka ją też przycisk „Gotowe” na dole.
  const [open, setOpenState] = useState(false)
  const setOpen = (next: boolean) => {
    if (!next) commit.flush()
    setOpenState(next)
  }
  const [query, setQuery] = useState('')
  const filtered = useMemo(() => rankOptions(options, query), [options, query])
  const drag = useDragSelect(shown, commit.change)

  return (
    <div className={cn('grid min-w-0 grid-cols-1 gap-2', className)}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : 'text-sm font-medium'}>
        {label}
      </label>
      {description && <p className="-mt-1 text-xs text-muted-foreground">{description}</p>}

      <Combobox.Root
        multiple
        open={open}
        onOpenChange={setOpen}
        items={options}
        filteredItems={filtered}
        onInputValueChange={setQuery}
        value={selected}
        onValueChange={(next) => commit.change(next.map((option) => option.value))}
        itemToStringLabel={(option) => option.label}
        isItemEqualToValue={(a, b) => a.value === b.value}
      >
        <Combobox.Chips
          ref={anchorRef}
          className={cn(
            'flex min-h-12 cursor-text flex-wrap items-center gap-1.5 rounded-xl border border-input bg-background dark:bg-input/30 px-2 py-2 text-sm transition-[border-color,box-shadow] duration-150',
            'focus-within:border-ring focus-within:ring-3 focus-within:ring-ring/30',
            error && 'border-destructive focus-within:border-destructive focus-within:ring-destructive/20',
          )}
        >
          <Combobox.Value>
            {(chosen: ComboboxOption[]) =>
              chosen.map((option) => (
                <Combobox.Chip
                  key={option.value}
                  aria-label={option.label}
                  className="flex h-7 max-w-full items-center gap-1 rounded-lg bg-muted pr-1 pl-2.5 text-xs font-medium tabular-nums data-highlighted:ring-2 data-highlighted:ring-ring/40"
                >
                  <span className="truncate">{option.label}</span>
                  <Combobox.ChipRemove
                    aria-label={`Usuń ${option.label}`}
                    className="flex size-5 shrink-0 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-foreground/10 hover:text-foreground"
                  >
                    <XIcon className="size-3.5" />
                  </Combobox.ChipRemove>
                </Combobox.Chip>
              ))
            }
          </Combobox.Value>
          <Combobox.Input
            id={id}
            placeholder={selected.length === 0 ? placeholder : undefined}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? `${id}-error` : hint ? `${id}-hint` : undefined}
            className="h-7 min-w-24 flex-1 bg-transparent px-1.5 outline-none placeholder:text-muted-foreground"
          />
          {/* Strzałka jak w filtrze nomenklatury: pole wygląda tak samo i tak samo się rozwija. */}
          <Combobox.Trigger
            aria-label={open ? `Zwiń: ${label}` : `Rozwiń: ${label}`}
            className="grid size-7 shrink-0 place-items-center rounded-md text-muted-foreground outline-none hover:text-foreground"
          >
            <ChevronRightIcon
              className={cn('size-4 transition-transform duration-150', open ? '-rotate-90' : 'rotate-90')}
              aria-hidden
            />
          </Combobox.Trigger>
        </Combobox.Chips>

        <Combobox.Portal>
          <Combobox.Positioner anchor={anchorRef} sideOffset={6} align="start" className="isolate z-50">
            <Combobox.Popup className="max-h-(--available-height) w-max min-w-(--anchor-width) max-w-(--available-width) origin-(--transform-origin) overflow-hidden rounded-xl glass-float text-popover-foreground transition-[opacity,scale] duration-150 ease-out data-ending-style:scale-[0.98] data-ending-style:opacity-0 data-starting-style:scale-[0.98] data-starting-style:opacity-0 motion-reduce:transition-none">
              <Combobox.Empty className="px-3 py-3 text-sm text-muted-foreground empty:hidden">
                {emptyText}
              </Combobox.Empty>
              <Combobox.List
                {...drag.listProps}
                className="max-h-72 scroll-py-1 overflow-y-auto overscroll-contain p-1 data-empty:p-0"
              >
                {(option: ComboboxOption) => {
                  // Pole wyboru jak w drzewie nomenklatury: widać, że pozycje się zaznacza, także kilka naraz.
                  const checked = shown.includes(option.value)
                  return (
                    <Combobox.Item
                      key={option.value}
                      value={option}
                      {...drag.itemProps(option.value)}
                      className={cn(
                        'flex cursor-pointer items-center gap-2 rounded-md px-1.5 py-1.5 text-sm outline-none select-none data-highlighted:bg-muted',
                        checked && 'font-medium',
                      )}
                    >
                      <CheckBoxMark state={checked} />
                      <span className="grid min-w-0 gap-0.5">
                        <span className="truncate tabular-nums">{option.label}</span>
                        {option.hint && (
                          <span className="text-xs font-normal text-muted-foreground">{option.hint}</span>
                        )}
                      </span>
                    </Combobox.Item>
                  )
                }}
              </Combobox.List>
              <div className="flex items-center gap-2 border-t px-3 py-2">
                <span className="text-xs text-muted-foreground tabular-nums">Wybrano: {selected.length}</span>
                {selected.length > 0 && (
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    className="ml-auto"
                    onClick={() => {
                      commit.change([])
                      commit.flush()
                    }}
                  >
                    Wyczyść
                  </Button>
                )}
                <Button
                  type="button"
                  size="sm"
                  className={selected.length === 0 ? 'ml-auto' : undefined}
                  onClick={() => setOpen(false)}
                >
                  Gotowe
                </Button>
              </div>
            </Combobox.Popup>
          </Combobox.Positioner>
        </Combobox.Portal>
      </Combobox.Root>

      {error ? (
        <p id={`${id}-error`} className="text-xs text-destructive">
          {error}
        </p>
      ) : (
        hint && (
          <p id={`${id}-hint`} className="-mt-0.5 px-1 text-xs text-muted-foreground">
            {hint}
          </p>
        )
      )}
    </div>
  )
}
