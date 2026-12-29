import { ChevronRightIcon } from 'lucide-react'
import { useSearchParams } from 'react-router'

import { LoadingPanel } from '@/components/LoadingPanel'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { countFormat } from '@/features/documents/format'
import type { InventoryProgressGroup, InventoryProgressPart } from '@/lib/types'
import { cn } from '@/lib/utils'

import { useInventoryProgress } from './api'

const share = (part: InventoryProgressPart) => (part.total === 0 ? 0 : part.counted / part.total)

/** W dół, żeby 100% znaczyło „wszystko policzone”; zaczęte liczenie nigdy nie pokazuje 0%. */
function percent(part: InventoryProgressPart, digits = 0) {
  const step = 10 ** digits
  const value = Math.floor((part.counted * 100 * step) / Math.max(part.total, 1)) / step
  if (value === 0 && part.counted > 0) return `<${(1 / step).toLocaleString('pl-PL')}%`
  return `${value.toLocaleString('pl-PL')}%`
}

const ofTotal = (part: InventoryProgressPart) =>
  `${countFormat.format(part.counted)} z ${countFormat.format(part.total)}`

/** Najmniej policzone na początku, bo tam jeszcze trzeba liczyć. */
const byProgress = (a: InventoryProgressGroup, b: InventoryProgressGroup) =>
  share(a.part) - share(b.part) || (a.code ?? '~').localeCompare(b.code ?? '~')

/** Nazwy grup od rejonu do wybranej pozycji; zły kod w adresie pokazuje ostatni znany poziom. */
function pathTo(groups: InventoryProgressGroup[], code: string) {
  const path: InventoryProgressGroup[] = []
  let level = groups
  for (;;) {
    const found = level.find((group) => group.code !== null && code.startsWith(group.code))
    if (!found) return path
    path.push(found)
    level = found.groups
  }
}

const LEVELS = ['Rejony', 'Rodziny', 'Podrodziny']

/**
 * Ile sklepu jest policzone: koło z całego sklepu i paski nomenklatur. Klik w pasek wchodzi poziom niżej, a z podrodziny
 * do jej artykułów w Różnicach. Poziom jest w adresie (`dzial`), więc „wstecz” wraca wyżej.
 */
export function InventoryProgressPanel({
  storeId,
  inventoryId,
  onShowArticles,
}: {
  storeId: string
  inventoryId: string
  /** Lista jest pod panelem, zwykle poza ekranem: strona do niej przewija. */
  onShowArticles: () => void
}) {
  const progress = useInventoryProgress(storeId, inventoryId)
  const [params, setParams] = useSearchParams()
  if (progress.isPending) return <LoadingPanel className="h-96 rounded-xl" />
  if (progress.isError) {
    return (
      <Card className="flex-row flex-wrap items-center justify-between gap-3 p-4">
        <p className="text-sm">Nie udało się policzyć postępu inwentury.</p>
        <Button size="sm" variant="outline" onClick={() => progress.refetch()}>
          Spróbuj ponownie
        </Button>
      </Card>
    )
  }
  const { all, onStock, negative, groups } = progress.data
  if (all.total === 0) return null

  const path = pathTo(groups, params.get('dzial') ?? '')
  const current = path.at(-1)
  const shown = [...(current ? current.groups : groups)].sort(byProgress)

  const open = (code: string | null) =>
    setParams((previous) => {
      const next = new URLSearchParams(previous)
      if (code) next.set('dzial', code)
      else next.delete('dzial')
      return next
    })
  const showUncounted = (code?: string | null) => {
    setParams((previous) => {
      const next = new URLSearchParams({ widok: 'artykuly', zakres: 'niepoliczone' })
      const level = previous.get('dzial')
      if (level) next.set('dzial', level)
      if (code) next.set('nom', code)
      return next
    })
    onShowArticles()
  }

  return (
    <Card className="gap-6 p-5">
      <div className="flex flex-wrap items-center justify-center gap-x-10 gap-y-5 sm:justify-start">
        <Ring part={all} />
        <dl className="grid min-w-56 flex-1 gap-4 sm:max-w-md">
          <Line label="Na stanie" part={onStock} />
          <Line label="Na minusie" part={negative} />
          <div className="flex flex-wrap items-center justify-between gap-2 border-t pt-4">
            <div>
              <dt className="text-sm text-muted-foreground">Zostało do policzenia</dt>
              <dd className="text-2xl font-semibold tracking-tight tabular-nums">
                {countFormat.format(all.total - all.counted)}
              </dd>
            </div>
            {all.counted < all.total && (
              <Button variant="outline" onClick={() => showUncounted()}>
                Pokaż niepoliczone
              </Button>
            )}
          </div>
        </dl>
      </div>

      <section className="grid gap-3 border-t pt-5" aria-label="Postęp nomenklatur">
        <div className="flex min-h-8 flex-wrap items-center justify-between gap-2">
          <nav aria-label="Poziom nomenklatury" className="flex flex-wrap items-center gap-1 text-sm">
            <Crumb current={!current} onClick={() => open(null)}>
              Cały sklep
            </Crumb>
            {path.map((group, index) => (
              <span key={group.code} className="flex items-center gap-1">
                <ChevronRightIcon aria-hidden className="size-3.5 text-muted-foreground" />
                <Crumb current={index === path.length - 1} onClick={() => open(group.code)}>
                  {group.name}
                </Crumb>
              </span>
            ))}
            <span className="ml-1 text-muted-foreground">
              {current ? `${percent(current.part)}, ${ofTotal(current.part)}` : LEVELS[0]}
            </span>
          </nav>
          {current && current.part.counted < current.part.total && (
            <Button size="sm" variant="outline" onClick={() => showUncounted(current.code)}>
              Pokaż niepoliczone
            </Button>
          )}
        </div>
        <ul
          key={current?.code ?? 'sklep'}
          aria-label={LEVELS[path.length]}
          className="grid gap-x-6 gap-y-1 transition-[opacity,translate] duration-200 ease-snappy sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4 starting:translate-y-1.5 starting:opacity-0 motion-reduce:starting:translate-y-0"
        >
          {shown.map((group) => (
            <li key={group.code ?? 'brak'}>
              <Bar
                group={group}
                hint={group.groups.length > 0 ? 'Pokaż niższy poziom' : 'Pokaż niepoliczone artykuły'}
                onClick={
                  group.groups.length > 0
                    ? () => open(group.code)
                    : group.code && group.part.counted < group.part.total
                      ? () => showUncounted(group.code)
                      : undefined
                }
              />
            </li>
          ))}
        </ul>
      </section>
    </Card>
  )
}

const RADIUS = 52
const LENGTH = 2 * Math.PI * RADIUS

function Ring({ part }: { part: InventoryProgressPart }) {
  return (
    <div
      role="img"
      aria-label={`Policzono ${percent(part, 1)} artykułów sklepu: ${ofTotal(part)}`}
      className="relative size-52 shrink-0"
    >
      <svg viewBox="0 0 120 120" className="size-full -rotate-90" aria-hidden>
        <circle cx="60" cy="60" r={RADIUS} fill="none" strokeWidth="11" className="stroke-border" />
        {part.counted > 0 && (
          <circle
            cx="60"
            cy="60"
            r={RADIUS}
            fill="none"
            strokeWidth="11"
            strokeLinecap="round"
            strokeDasharray={LENGTH}
            strokeDashoffset={LENGTH * (1 - share(part))}
            className="stroke-success transition-[stroke-dashoffset] duration-500 ease-snappy motion-reduce:transition-none"
          />
        )}
      </svg>
      <div className="absolute inset-0 grid place-content-center text-center" aria-hidden>
        <span className="text-4xl font-semibold tracking-tight">{percent(part, 1)}</span>
        <span className="text-sm text-muted-foreground">policzone</span>
        <span className="text-xs text-muted-foreground tabular-nums">{ofTotal(part)}</span>
      </div>
    </div>
  )
}

function Line({ label, part }: { label: string; part: InventoryProgressPart }) {
  return (
    <div className="grid gap-1.5">
      <div className="flex items-baseline justify-between gap-3">
        <dt className="font-medium">{label}</dt>
        <dd className="text-sm tabular-nums">
          {part.total === 0 ? (
            <span className="text-muted-foreground">brak artykułów</span>
          ) : (
            <>
              <span className="text-muted-foreground">{ofTotal(part)}</span>{' '}
              <span className="font-semibold">{percent(part)}</span>
            </>
          )}
        </dd>
      </div>
      <Track part={part} />
    </div>
  )
}

function Track({ part }: { part: InventoryProgressPart }) {
  return (
    <span aria-hidden className="block h-2 overflow-hidden rounded-full bg-border">
      <span
        className="block h-full origin-left rounded-full bg-success transition-transform duration-500 ease-snappy motion-reduce:transition-none"
        style={{ transform: `translateX(${(share(part) - 1) * 100}%)` }}
      />
    </span>
  )
}

function Bar({ group, hint, onClick }: { group: InventoryProgressGroup; hint: string; onClick?: () => void }) {
  return (
    <button
      type="button"
      disabled={!onClick}
      title={onClick && hint}
      onClick={onClick}
      className="-mx-2 grid w-[calc(100%+1rem)] gap-1.5 rounded-lg px-2 py-2 text-left outline-none transition-colors duration-150 enabled:cursor-pointer enabled:hover:bg-muted/60 focus-visible:ring-3 focus-visible:ring-ring/40"
    >
      <span className="flex items-baseline justify-between gap-3 text-sm">
        <span className="min-w-0 truncate font-medium" title={group.name}>
          {group.code && <span className="font-normal text-muted-foreground tabular-nums">{group.code} </span>}
          {group.name}
        </span>
        <span className="shrink-0 tabular-nums">
          <span className="text-xs text-muted-foreground">{ofTotal(group.part)}</span>{' '}
          <span className="font-semibold">{percent(group.part)}</span>
        </span>
      </span>
      <Track part={group.part} />
    </button>
  )
}

function Crumb({ current, onClick, children }: { current: boolean; onClick: () => void; children: string }) {
  return (
    <button
      type="button"
      aria-current={current ? 'true' : undefined}
      disabled={current}
      onClick={onClick}
      className={cn(
        'rounded-md px-1.5 py-1 font-medium outline-none focus-visible:ring-3 focus-visible:ring-ring/40',
        !current &&
          'cursor-pointer text-muted-foreground transition-colors duration-150 hover:bg-muted hover:text-foreground',
      )}
    >
      {children}
    </button>
  )
}
