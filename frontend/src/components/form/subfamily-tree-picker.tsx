import { Popover } from '@base-ui/react/popover'
import { CheckIcon, ChevronRightIcon, SearchIcon, SparklesIcon } from 'lucide-react'
import { type ReactNode, useMemo, useRef, useState } from 'react'

import type { NomenclatureOption } from '@/lib/types'
import { cn } from '@/lib/utils'

import { ancestorsOf, cleanName, displayCode, parentOf, plain } from './nomenclature-codes'
import { LoadingPanel } from '@/components/LoadingPanel'

type Item = { code: string; name: string }

/** Podrodzina ma 6 cyfr; tylko ją da się wybrać, rejon i rodzina tylko się rozwijają. */
const SUBFAMILY_LENGTH = 6

type SubfamilyTreePickerProps = {
  /** Nomenklatura sklepu (`useSalesNomenclatures`). */
  options: NomenclatureOption[] | undefined
  loading?: boolean
  /** Kod podrodziny bez spacji albo pusty. */
  value: string | null
  onChange: (code: string) => void
  /** Propozycje (np. od AI), pokazane nad drzewem. */
  proposals?: string[]
  invalid?: boolean
  'aria-label': string
  className?: string
}

/**
 * Wybór jednej podrodziny drzewem nomenklatury, jak filtr w raportach (`NomenclatureTreeField`): w polu kod z nazwą,
 * klik otwiera rejony, rodziny i podrodziny z wyszukiwarką; propozycje są na górze. Wybór podrodziny zamyka listę.
 */
export function SubfamilyTreePicker({
  options,
  loading = false,
  value,
  onChange,
  proposals = [],
  invalid = false,
  'aria-label': ariaLabel,
  className,
}: SubfamilyTreePickerProps) {
  const anchorRef = useRef<HTMLButtonElement | null>(null)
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
      const list = children.get(parentOf(item.code)) ?? []
      list.push(item)
      children.set(parentOf(item.code), list)
    }
    return { byCode, children }
  }, [options])

  const pathOf = (code: string) =>
    ancestorsOf(code)
      .map((ancestor) => byCode.get(ancestor)?.name)
      .filter(Boolean)
      .join(' › ')

  const needle = plain(query.trim())
  const matches = useMemo(() => {
    if (!needle) return []
    const words = needle.split(/\s+/)
    const digits = needle.replace(/\s/g, '')
    return [...byCode.values()]
      .filter((item) => item.code.length === SUBFAMILY_LENGTH)
      .filter((item) => {
        if (/^\d+$/.test(digits)) return item.code.startsWith(digits)
        const text = plain([item.name, ...ancestorsOf(item.code).map((code) => byCode.get(code)?.name ?? '')].join(' '))
        return words.every((word) => text.includes(word))
      })
      .slice(0, 200)
  }, [byCode, needle])

  const openTree = (next: boolean) => {
    setOpen(next)
    if (next) setExpanded(new Set(value ? ancestorsOf(value) : []))
    else setQuery('')
  }

  const pick = (code: string) => {
    onChange(code)
    openTree(false)
  }

  const toggleExpanded = (code: string) =>
    setExpanded((current) => {
      const next = new Set(current)
      if (next.has(code)) next.delete(code)
      else next.add(code)
      return next
    })

  const pickRow = (item: Item, extra?: ReactNode) => (
    <button
      type="button"
      onClick={() => pick(item.code)}
      className={cn(
        'flex min-w-0 flex-1 items-center gap-2 rounded-md px-1.5 py-1.5 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30',
        item.code === value && 'bg-muted font-medium',
      )}
    >
      <span className="shrink-0 text-xs text-muted-foreground tabular-nums">{displayCode(item.code)}</span>
      <span className="min-w-0 truncate">{item.name}</span>
      {extra}
      {item.code === value && <CheckIcon className="ml-auto size-4 shrink-0" aria-label="wybrana" />}
    </button>
  )

  const row = (item: Item, depth: number): ReactNode => {
    const kids = children.get(item.code) ?? []
    const isOpen = expanded.has(item.code)
    const leaf = item.code.length >= SUBFAMILY_LENGTH
    return (
      <li key={item.code}>
        <div className="flex items-center gap-0.5" style={{ paddingLeft: `${depth * 1.25}rem` }}>
          {leaf ? (
            <>
              <span className="size-7 shrink-0" aria-hidden />
              {pickRow(item)}
            </>
          ) : (
            <button
              type="button"
              onClick={() => toggleExpanded(item.code)}
              aria-expanded={isOpen}
              className="flex min-w-0 flex-1 items-center gap-0.5 rounded-md py-0.5 pr-1.5 text-left outline-none hover:bg-muted focus-visible:ring-3 focus-visible:ring-ring/30"
            >
              <span className="grid size-7 shrink-0 place-items-center text-muted-foreground">
                <ChevronRightIcon className={cn('size-4 transition-transform duration-150', isOpen && 'rotate-90')} />
              </span>
              <span className="mr-2 shrink-0 text-xs text-muted-foreground tabular-nums">{displayCode(item.code)}</span>
              <span className="min-w-0 truncate">{item.name}</span>
            </button>
          )}
        </div>
        {!leaf && isOpen && kids.length > 0 && <ul>{kids.map((child) => row(child, depth + 1))}</ul>}
      </li>
    )
  }

  const current = value ? byCode.get(value) : undefined
  const proposed = proposals.map((code) => byCode.get(code)).filter((item): item is Item => item !== undefined)

  return (
    <Popover.Root open={open} onOpenChange={openTree}>
      <Popover.Trigger
        ref={anchorRef}
        aria-label={ariaLabel}
        aria-invalid={invalid || undefined}
        title={current ? `${pathOf(current.code)} › ${current.name}` : undefined}
        className={cn(
          'flex h-8 min-w-0 items-center gap-1.5 rounded-md border border-input bg-background px-2 text-left text-xs outline-none focus-visible:ring-3 focus-visible:ring-ring/40 dark:bg-input/30',
          open && 'border-ring ring-3 ring-ring/30',
          invalid && 'border-destructive',
          className,
        )}
      >
        {value ? (
          <>
            <span className="shrink-0 text-muted-foreground tabular-nums">{displayCode(value)}</span>
            <span className="min-w-0 truncate font-medium">{current?.name ?? 'spoza nomenklatury'}</span>
          </>
        ) : (
          <span className="min-w-0 truncate text-muted-foreground">Wybierz podrodzinę</span>
        )}
        <ChevronRightIcon
          className={cn(
            'ml-auto size-3.5 shrink-0 text-muted-foreground transition-transform duration-150',
            open ? '-rotate-90' : 'rotate-90',
          )}
          aria-hidden
        />
      </Popover.Trigger>

      <Popover.Portal>
        <Popover.Positioner
          anchor={anchorRef}
          side="bottom"
          align="start"
          sideOffset={6}
          collisionPadding={12}
          className="isolate z-50"
        >
          <Popover.Popup className="flex max-h-[min(70svh,34rem)] w-[28rem] max-w-[calc(100vw-2rem)] origin-(--transform-origin) flex-col overflow-hidden rounded-xl glass-float text-sm text-popover-foreground outline-none transition-[opacity,scale] duration-150 ease-out data-ending-style:scale-[0.98] data-ending-style:opacity-0 data-starting-style:scale-[0.98] data-starting-style:opacity-0 motion-reduce:transition-none">
            <div className="p-2 pb-1">
              <label className="flex items-center gap-2 rounded-lg border border-input bg-background px-2 dark:bg-input/30">
                <SearchIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
                <input
                  autoFocus
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter' && matches.length > 0) {
                      event.preventDefault()
                      pick(matches[0].code)
                    }
                  }}
                  placeholder="Szukaj: kod albo nazwa, np. kawa"
                  aria-label="Szukaj podrodziny"
                  className="h-8 min-w-0 flex-1 bg-transparent outline-none"
                />
              </label>
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-1 pb-1">
              {loading && byCode.size === 0 ? (
                <LoadingPanel className="m-1 h-40 rounded-lg" label="Wczytuję nomenklaturę…" />
              ) : byCode.size === 0 ? (
                <p className="px-2 py-3 text-muted-foreground">Sklep nie ma wgranej nomenklatury.</p>
              ) : needle ? (
                matches.length === 0 ? (
                  <p className="px-2 py-3 text-muted-foreground">Nic nie pasuje.</p>
                ) : (
                  <ul>
                    {matches.map((item) => (
                      <li key={item.code} className="flex">
                        {pickRow(
                          item,
                          <span className="ml-auto max-w-[45%] shrink-0 truncate text-xs text-muted-foreground">
                            {pathOf(item.code)}
                          </span>,
                        )}
                      </li>
                    ))}
                  </ul>
                )
              ) : (
                <>
                  {proposed.length > 0 && (
                    <div className="mb-1 border-b pb-1">
                      <p className="flex items-center gap-1 px-2 pt-1 pb-0.5 text-xs text-muted-foreground">
                        <SparklesIcon className="size-3.5" aria-hidden />
                        Propozycje
                      </p>
                      <ul>
                        {proposed.map((item) => (
                          <li key={item.code} className="flex">
                            {pickRow(
                              item,
                              <span className="ml-auto max-w-[45%] shrink-0 truncate text-xs text-muted-foreground">
                                {pathOf(item.code)}
                              </span>,
                            )}
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                  <ul>{(children.get('') ?? []).map((item) => row(item, 0))}</ul>
                </>
              )}
            </div>
          </Popover.Popup>
        </Popover.Positioner>
      </Popover.Portal>
    </Popover.Root>
  )
}
