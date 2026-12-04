import { Popover } from '@base-ui/react/popover'
import { CheckIcon, ChevronRightIcon, ChevronsDownUpIcon, MinusIcon, SearchIcon, XIcon } from 'lucide-react'
import { type ReactNode, useId, useMemo, useRef, useState } from 'react'

import { Button } from '@/components/ui/button'
import type { NomenclatureOption } from '@/lib/types'
import { cn } from '@/lib/utils'

const LEVEL_NAMES = ['Rejon', 'Rodzina', 'Podrodzina']

/** "250401" -> "25 04 01" jak w kartotece. */
const displayCode = (code: string) => code.match(/\d{2}/g)?.join(' ') ?? code

/** Nazwa bez przedrostka z raportu ("12_KAWA" -> "KAWA"). */
const cleanName = (name: string) => name.replace(/^\d+_/, '')

/** Wielkie litery bez polskich znaków, do szukania po nazwie. */
const plain = (text: string) => text.toUpperCase().replace(/Ł/g, 'L').normalize('NFD').replace(/\p{M}/gu, '')

/** Kody nadrzędne: dla 250401 to 25 i 2504. */
const ancestorsOf = (code: string) => {
  const result: string[] = []
  for (let length = 2; length < code.length; length += 2) result.push(code.slice(0, length))
  return result
}

const parentOf = (code: string) => (code.length > 2 ? code.slice(0, -2) : '')

type Item = { code: string; name: string }

type NomenclatureTreeFieldProps = {
  label: string
  /** Opis nad polem. */
  description?: ReactNode
  /** Podpowiedź pod polem, jak w `TextField`. */
  hint?: ReactNode
  /** Nomenklatura sklepu (`useSalesNomenclatures`). */
  options: NomenclatureOption[] | undefined
  loading?: boolean
  /** Wybrane kody (bez spacji). */
  value: string[]
  onChange: (value: string[]) => void
  /** Napis w pustym polu. */
  placeholder?: string
  error?: string
  /** Etykieta tylko dla czytników ekranu, gdy pole opisuje otaczający wiersz. */
  hideLabel?: boolean
  className?: string
}

/**
 * Filtr nomenklatury drzewem: wybrane pozycje są etykietami w polu, a klik otwiera drzewo rejonów, rodzin
 * i podrodzin z polami wyboru. Zaznaczony rejon obejmuje wszystko pod nim (filtr działa po początku kodu), więc
 * jego dzieci są zaznaczone razem z nim; odznaczenie jednego z nich zostawia zaznaczone pozostałe. Pole szukania
 * nad drzewem zawęża je do pasujących pozycji z ich ścieżką.
 */
export function NomenclatureTreeField({
  label,
  description,
  hint,
  options,
  loading = false,
  value,
  onChange,
  placeholder = 'Wszystkie',
  error,
  hideLabel = false,
  className,
}: NomenclatureTreeFieldProps) {
  const id = useId()
  const anchorRef = useRef<HTMLDivElement | null>(null)
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [expanded, setExpanded] = useState<Set<string>>(new Set())

  const { byCode, children } = useMemo(() => {
    const items = [...(options ?? [])].sort((a, b) => a.code.localeCompare(b.code))
    const byCode = new Map<string, Item>(
      items.map((item) => [item.code, { code: item.code, name: cleanName(item.name) }]),
    )
    const children = new Map<string, Item[]>()
    for (const item of byCode.values()) {
      const parent = parentOf(item.code)
      const list = children.get(parent) ?? []
      list.push(item)
      children.set(parent, list)
    }
    return { byCode, children }
  }, [options])

  const selectedSet = useMemo(() => new Set(value), [value])
  /** Kody, pod którymi coś jest zaznaczone (stan „częściowo”). */
  const partial = useMemo(() => {
    const result = new Set<string>()
    for (const code of value) for (const ancestor of ancestorsOf(code)) result.add(ancestor)
    return result
  }, [value])

  const coveredBy = (code: string) => ancestorsOf(code).find((ancestor) => selectedSet.has(ancestor))

  const toggleCode = (code: string) => {
    if (selectedSet.has(code)) {
      onChange(value.filter((item) => item !== code))
      return
    }
    const covering = coveredBy(code)
    if (covering) {
      // Odznaczenie pozycji pod zaznaczonym przodkiem: przodek schodzi, zostaje rodzeństwo na każdym poziomie ścieżki.
      const path = [...ancestorsOf(code).filter((ancestor) => ancestor.length >= covering.length), code]
      const siblings: string[] = []
      for (let index = 0; index < path.length - 1; index++) {
        for (const child of children.get(path[index]) ?? [])
          if (child.code !== path[index + 1]) siblings.push(child.code)
      }
      onChange([...value.filter((item) => item !== covering), ...siblings].sort())
      return
    }
    // Zaznaczenie pozycji obejmuje jej dzieci, więc osobno zaznaczone dzieci są zbędne.
    onChange([...value.filter((item) => !item.startsWith(code)), code].sort())
  }

  const toggleExpanded = (code: string) =>
    setExpanded((current) => {
      const next = new Set(current)
      if (next.has(code)) next.delete(code)
      else next.add(code)
      return next
    })

  const needle = plain(query.trim())
  const matches = useMemo(() => {
    if (!needle) return []
    const words = needle.split(/\s+/)
    const digits = needle.replace(/\s/g, '')
    return [...byCode.values()]
      .filter(
        (item) =>
          (/^\d+$/.test(digits) && item.code.startsWith(digits)) ||
          words.every((word) => plain(item.name).includes(word)),
      )
      .slice(0, 200)
  }, [byCode, needle])

  const checkbox = (state: boolean | 'mixed', implied: boolean) => (
    <span
      aria-hidden
      className={cn(
        'grid size-4 shrink-0 place-items-center rounded-[0.3rem] border transition-colors duration-100',
        state === false && 'border-input bg-background dark:bg-input/30',
        state === 'mixed' && 'border-primary bg-primary text-primary-foreground',
        state === true && !implied && 'border-primary bg-primary text-primary-foreground',
        state === true && implied && 'border-primary/50 bg-primary/50 text-primary-foreground',
      )}
    >
      {state === true && <CheckIcon className="size-3" strokeWidth={3} />}
      {state === 'mixed' && <MinusIcon className="size-3" strokeWidth={3} />}
    </span>
  )

  const stateOf = (code: string): { state: boolean | 'mixed'; implied: boolean } => {
    if (selectedSet.has(code)) return { state: true, implied: false }
    if (coveredBy(code)) return { state: true, implied: true }
    if (partial.has(code)) return { state: 'mixed', implied: false }
    return { state: false, implied: false }
  }

  const checkRow = (item: Item, extra?: ReactNode) => {
    const { state, implied } = stateOf(item.code)
    return (
      <button
        type="button"
        role="checkbox"
        aria-checked={state}
        onClick={() => toggleCode(item.code)}
        title={`${LEVEL_NAMES[item.code.length / 2 - 1] ?? ''}: ${item.name}`}
        className={cn(
          'flex min-w-0 flex-1 items-center gap-2 rounded-md px-1.5 py-1.5 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30',
          state === true && !implied && 'font-medium',
        )}
      >
        {checkbox(state, implied)}
        <span className="shrink-0 text-xs text-muted-foreground tabular-nums">{displayCode(item.code)}</span>
        <span className="min-w-0 truncate">{item.name}</span>
        {extra}
      </button>
    )
  }

  const row = (item: Item, depth: number): ReactNode => {
    const kids = children.get(item.code) ?? []
    const isOpen = expanded.has(item.code)
    return (
      <li key={item.code}>
        <div className="flex items-center gap-0.5" style={{ paddingLeft: `${depth * 1.25}rem` }}>
          {kids.length > 0 ? (
            <button
              type="button"
              onClick={() => toggleExpanded(item.code)}
              aria-label={`${isOpen ? 'Zwiń' : 'Rozwiń'}: ${item.name}`}
              aria-expanded={isOpen}
              className="grid size-7 shrink-0 place-items-center rounded-md text-muted-foreground outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/30"
            >
              <ChevronRightIcon className={cn('size-4 transition-transform duration-150', isOpen && 'rotate-90')} />
            </button>
          ) : (
            <span className="size-7 shrink-0" aria-hidden />
          )}
          {checkRow(item)}
        </div>
        {kids.length > 0 && isOpen && <ul>{kids.map((child) => row(child, depth + 1))}</ul>}
      </li>
    )
  }

  const openTree = (next: boolean) => {
    setOpen(next)
    if (next) {
      // Drzewo otwiera się na wybranych pozycjach, żeby było widać, gdzie są.
      setExpanded(new Set(value.flatMap(ancestorsOf)))
    } else setQuery('')
  }

  const chipLabel = (code: string) => {
    const item = byCode.get(code)
    return item ? `${displayCode(code)} ${item.name}` : displayCode(code)
  }

  return (
    <div className={cn('grid min-w-0 grid-cols-1 gap-2', className)}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : 'text-sm font-medium'}>
        {label}
      </label>
      {description && <p className="-mt-1 text-xs text-muted-foreground">{description}</p>}

      <Popover.Root open={open} onOpenChange={openTree}>
        <div
          ref={anchorRef}
          onClick={(event) => {
            if (event.target === event.currentTarget) openTree(true)
          }}
          className={cn(
            'flex min-h-12 cursor-pointer flex-wrap items-center gap-1.5 rounded-xl border border-input bg-background px-2 py-2 text-sm transition-[border-color,box-shadow] duration-150 dark:bg-input/30',
            'has-focus-visible:border-ring has-focus-visible:ring-3 has-focus-visible:ring-ring/30',
            open && 'border-ring ring-3 ring-ring/30',
            error && 'border-destructive',
          )}
        >
          {value.map((code) => (
            <span
              key={code}
              className="flex h-7 max-w-full items-center gap-1 rounded-lg bg-muted pr-1 pl-2.5 text-xs font-medium tabular-nums"
            >
              <span className="truncate">{chipLabel(code)}</span>
              <button
                type="button"
                aria-label={`Usuń ${chipLabel(code)}`}
                onClick={() => onChange(value.filter((item) => item !== code))}
                className="flex size-5 shrink-0 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-foreground/10 hover:text-foreground"
              >
                <XIcon className="size-3.5" />
              </button>
            </span>
          ))}
          <Popover.Trigger
            id={id}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? `${id}-error` : hint ? `${id}-hint` : undefined}
            className="flex h-7 min-w-24 flex-1 items-center justify-between gap-2 rounded-md px-1.5 text-left outline-none"
          >
            <span className="truncate text-muted-foreground">{value.length === 0 ? placeholder : ''}</span>
            <ChevronRightIcon
              className={cn(
                'size-4 shrink-0 text-muted-foreground transition-transform duration-150',
                open ? '-rotate-90' : 'rotate-90',
              )}
              aria-hidden
            />
          </Popover.Trigger>
        </div>

        <Popover.Portal>
          <Popover.Positioner
            anchor={anchorRef}
            side="bottom"
            align="start"
            sideOffset={6}
            collisionPadding={12}
            className="isolate z-50"
          >
            <Popover.Popup className="flex max-h-[min(70svh,34rem)] w-(--anchor-width) min-w-80 max-w-[calc(100vw-2rem)] origin-(--transform-origin) flex-col overflow-hidden rounded-xl glass-float text-sm text-popover-foreground outline-none transition-[opacity,scale] duration-150 ease-out data-ending-style:scale-[0.98] data-ending-style:opacity-0 data-starting-style:scale-[0.98] data-starting-style:opacity-0 motion-reduce:transition-none">
              <div className="flex items-center gap-1 p-2 pb-1">
                <label className="flex min-w-0 flex-1 items-center gap-2 rounded-lg border border-input bg-background px-2 dark:bg-input/30">
                  <SearchIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
                  <input
                    autoFocus
                    value={query}
                    onChange={(event) => setQuery(event.target.value)}
                    onKeyDown={(event) => {
                      if (event.key === 'Enter' && matches.length > 0) {
                        event.preventDefault()
                        toggleCode(matches[0].code)
                      }
                    }}
                    placeholder="Szukaj: kod albo nazwa, np. kawa"
                    aria-label="Szukaj w nomenklaturze"
                    className="h-8 min-w-0 flex-1 bg-transparent outline-none"
                  />
                </label>
                {!needle && expanded.size > 0 && (
                  <Button
                    type="button"
                    variant="ghost"
                    size="icon"
                    aria-label="Zwiń wszystko"
                    title="Zwiń wszystko"
                    onClick={() => setExpanded(new Set())}
                  >
                    <ChevronsDownUpIcon className="size-4" />
                  </Button>
                )}
              </div>
              <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-1 pb-1">
                {loading && byCode.size === 0 ? (
                  <p className="px-2 py-3 text-muted-foreground">Wczytuję nomenklaturę…</p>
                ) : byCode.size === 0 ? (
                  <p className="px-2 py-3 text-muted-foreground">Sklep nie ma wgranej nomenklatury.</p>
                ) : needle ? (
                  matches.length === 0 ? (
                    <p className="px-2 py-3 text-muted-foreground">Nic nie pasuje.</p>
                  ) : (
                    <ul>
                      {matches.map((item) => {
                        const path = ancestorsOf(item.code)
                          .map((code) => byCode.get(code)?.name)
                          .filter(Boolean)
                          .join(' › ')
                        return (
                          <li key={item.code} className="flex">
                            {checkRow(
                              item,
                              path ? (
                                <span className="ml-auto max-w-[45%] shrink-0 truncate text-xs text-muted-foreground">
                                  {path}
                                </span>
                              ) : undefined,
                            )}
                          </li>
                        )
                      })}
                    </ul>
                  )
                ) : (
                  <ul>{(children.get('') ?? []).map((item) => row(item, 0))}</ul>
                )}
              </div>
              <div className="flex items-center gap-2 border-t px-3 py-2">
                <span className="text-xs text-muted-foreground tabular-nums">
                  {value.length === 0 ? 'Nic nie wybrano: wszystkie' : `Wybrano: ${value.length}`}
                </span>
                {value.length > 0 && (
                  <Button type="button" variant="ghost" size="sm" className="ml-auto" onClick={() => onChange([])}>
                    Wyczyść
                  </Button>
                )}
                <Button
                  type="button"
                  size="sm"
                  className={value.length === 0 ? 'ml-auto' : undefined}
                  onClick={() => openTree(false)}
                >
                  Gotowe
                </Button>
              </div>
            </Popover.Popup>
          </Popover.Positioner>
        </Popover.Portal>
      </Popover.Root>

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
