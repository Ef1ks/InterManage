import { Popover } from '@base-ui/react/popover'
import { CheckIcon, ChevronRightIcon, ListTreeIcon, SearchIcon } from 'lucide-react'
import { type ReactElement, useMemo, useState } from 'react'

import { Button } from '@/components/ui/button'
import { useSalesNomenclatures } from '@/features/sales/api'
import { cn } from '@/lib/utils'
import { LoadingPanel } from '@/components/LoadingPanel'

type Item = { code: string; name: string }

/** "250401" -> "25 04 01" jak w kartotece. */
const formatNomenclatureCode = (code: string) => code.replace(/(\d{2})(?=\d)/g, '$1 ')

const LEVEL_NAMES = ['Rejon', 'Rodzina', 'Podrodzina']

/** Wielkie litery bez polskich znaków, do szukania po nazwie. */
const plain = (text: string) => text.toUpperCase().replace(/Ł/g, 'L').normalize('NFD').replace(/\p{M}/gu, '')

/** Kody nadrzędne: dla 250401 to 25 i 2504. */
const ancestorsOf = (code: string) => {
  const result: string[] = []
  for (let length = 2; length < code.length; length += 2) result.push(code.slice(0, length))
  return result
}

/**
 * Wybór nomenklatury drzewem dla osób, które nie znają kodów ani nazw: rejony rozwijają się do rodzin, rodziny do
 * podrodzin, a klik w nazwę wybiera pozycję. Pole szukania nad drzewem pokazuje pasujące pozycje z ich ścieżką.
 * Nomenklatura to słownik sklepu (`/reports/nomenclatures`), więc widzi ją każdy z dostępem do sklepu.
 *
 * Jeden wybór (filtr): `selected` z jednym kodem, okno zamyka się po wyborze. Kilka (np. wyjątki marży):
 * `keepOpen`, a `onChoose` sam dokłada albo zdejmuje kod.
 */
export function NomenclatureTreePicker({
  storeId,
  selected,
  onChoose,
  onClear,
  keepOpen = false,
  trigger,
  triggerLabel = 'Wybierz nomenklaturę z drzewa',
  chooseTitle,
  disabled,
}: {
  storeId: string
  /** Zaznaczone kody (podświetlone z ptaszkiem). */
  selected: string[]
  onChoose: (code: string) => void
  /** Przycisk „Wyczyść” przy wybranej pozycji. */
  onClear?: () => void
  keepOpen?: boolean
  /** Własny przycisk otwierający; domyślnie kwadrat z ikoną drzewa. */
  trigger?: ReactElement
  triggerLabel?: string
  /** Podpowiedź pozycji w drzewie. */
  chooseTitle?: (item: Item) => string
  disabled?: boolean
}) {
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [expanded, setExpanded] = useState<Set<string>>(new Set())
  const nomenclature = useSalesNomenclatures(storeId, open)

  const { byCode, children } = useMemo(() => {
    const items = [...(nomenclature.data ?? [])].sort((a, b) => a.code.localeCompare(b.code))
    const byCode = new Map<string, Item>(items.map((item) => [item.code, item]))
    const children = new Map<string, Item[]>()
    for (const item of items) {
      const parent = item.code.length > 2 ? item.code.slice(0, -2) : ''
      const list = children.get(parent) ?? []
      list.push(item)
      children.set(parent, list)
    }
    return { byCode, children }
  }, [nomenclature.data])

  const selectedSet = useMemo(() => new Set(selected), [selected])
  const single = selected.length === 1 ? byCode.get(selected[0]) : undefined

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

  const toggle = (code: string) =>
    setExpanded((current) => {
      const next = new Set(current)
      if (next.has(code)) next.delete(code)
      else next.add(code)
      return next
    })

  const choose = (code: string) => {
    onChoose(code)
    if (!keepOpen) setOpen(false)
  }

  const row = (item: Item, depth: number) => {
    const hasChildren = (children.get(item.code)?.length ?? 0) > 0
    const isOpen = expanded.has(item.code)
    const isSelected = selectedSet.has(item.code)
    return (
      <li key={item.code}>
        <div className="flex items-center gap-0.5" style={{ paddingLeft: `${depth * 1.25}rem` }}>
          {hasChildren ? (
            <button
              type="button"
              onClick={() => toggle(item.code)}
              aria-label={`${isOpen ? 'Zwiń' : 'Rozwiń'}: ${item.name}`}
              aria-expanded={isOpen}
              className="grid size-7 shrink-0 place-items-center rounded-md text-muted-foreground outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/30"
            >
              <ChevronRightIcon className={cn('size-4 transition-transform duration-150', isOpen && 'rotate-90')} />
            </button>
          ) : (
            <span className="size-7 shrink-0" aria-hidden />
          )}
          <button
            type="button"
            onClick={() => choose(item.code)}
            title={chooseTitle?.(item) ?? `${LEVEL_NAMES[item.code.length / 2 - 1] ?? ''}: ${item.name}`}
            aria-pressed={keepOpen ? isSelected : undefined}
            className={cn(
              'flex min-w-0 flex-1 items-center gap-2 rounded-md px-1.5 py-1 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30',
              isSelected &&
                'bg-blue-200 font-medium text-blue-950 hover:bg-blue-300 dark:bg-blue-900 dark:text-blue-50',
              depth === 0 && 'font-medium',
            )}
          >
            <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
              {formatNomenclatureCode(item.code)}
            </span>
            <span className="min-w-0 truncate">{item.name}</span>
            {isSelected && <CheckIcon className="ml-auto size-4 shrink-0" aria-hidden />}
          </button>
        </div>
        {hasChildren && isOpen && <ul>{children.get(item.code)!.map((child) => row(child, depth + 1))}</ul>}
      </li>
    )
  }

  return (
    <Popover.Root
      open={open}
      onOpenChange={(next) => {
        setOpen(next)
        if (next) {
          // Otwiera drzewo na wybranej pozycji, żeby było widać, gdzie się jest.
          if (selected.length === 1) setExpanded(new Set(ancestorsOf(selected[0])))
        } else setQuery('')
      }}
    >
      <Popover.Trigger
        disabled={disabled}
        aria-label={triggerLabel}
        title={
          trigger
            ? undefined
            : single
              ? `Nomenklatura: ${formatNomenclatureCode(single.code)} ${single.name}`
              : 'Wybierz rejon, rodzinę albo podrodzinę z drzewa'
        }
        render={trigger}
        className={
          trigger
            ? undefined
            : cn(
                'grid size-8 shrink-0 place-items-center rounded-md border border-input bg-background text-muted-foreground outline-none hover:bg-muted hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/30 data-popup-open:bg-muted dark:bg-input/30',
                single && 'border-blue-700 bg-blue-600 text-white hover:bg-blue-700 hover:text-white dark:bg-blue-500',
              )
        }
      >
        {trigger ? undefined : <ListTreeIcon className="size-4" />}
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Positioner side="bottom" align="end" sideOffset={4} collisionPadding={12} className="z-50">
          <Popover.Popup className="flex max-h-[min(70svh,36rem)] w-96 max-w-[calc(100vw-2rem)] flex-col gap-2 rounded-xl glass-float p-2 text-sm text-popover-foreground outline-none">
            <label className="flex items-center gap-2 rounded-lg border border-input bg-background px-2 dark:bg-input/30">
              <SearchIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
              <input
                autoFocus
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter' && matches.length > 0) {
                    event.preventDefault()
                    choose(matches[0].code)
                  }
                }}
                placeholder="Szukaj w nomenklaturze, np. kawa"
                aria-label="Szukaj w nomenklaturze"
                className="h-8 min-w-0 flex-1 bg-transparent outline-none"
              />
            </label>
            {single && onClear && (
              <div className="flex items-center gap-2 px-1 text-xs text-muted-foreground">
                <span className="min-w-0 truncate">
                  Wybrano:{' '}
                  <span className="text-foreground">
                    {formatNomenclatureCode(single.code)} {single.name}
                  </span>
                </span>
                <Button
                  variant="ghost"
                  size="sm"
                  className="ml-auto"
                  onClick={() => {
                    onClear()
                    setOpen(false)
                  }}
                >
                  Wyczyść
                </Button>
              </div>
            )}
            <div className="min-h-0 flex-1 overflow-y-auto">
              {nomenclature.isPending ? (
                <LoadingPanel className="m-1 h-40 rounded-lg" label="Wczytuję nomenklaturę…" />
              ) : nomenclature.isError ? (
                <p className="px-2 py-3 text-destructive">Nie udało się wczytać nomenklatury.</p>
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
                      const isSelected = selectedSet.has(item.code)
                      return (
                        <li key={item.code}>
                          <button
                            type="button"
                            onClick={() => choose(item.code)}
                            aria-pressed={keepOpen ? isSelected : undefined}
                            className={cn(
                              'flex w-full flex-col rounded-md px-2 py-1 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30',
                              isSelected &&
                                'bg-blue-200 text-blue-950 hover:bg-blue-300 dark:bg-blue-900 dark:text-blue-50',
                            )}
                          >
                            <span className="flex items-baseline gap-2">
                              <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
                                {formatNomenclatureCode(item.code)}
                              </span>
                              <span className="min-w-0 truncate font-medium">{item.name}</span>
                              <span className="ml-auto shrink-0 text-[0.7rem] text-muted-foreground">
                                {LEVEL_NAMES[item.code.length / 2 - 1]}
                              </span>
                            </span>
                            {path && <span className="truncate text-xs text-muted-foreground">{path}</span>}
                          </button>
                        </li>
                      )
                    })}
                  </ul>
                )
              ) : (
                <ul>{(children.get('') ?? []).map((item) => row(item, 0))}</ul>
              )}
            </div>
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}
