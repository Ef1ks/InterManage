import { CheckIcon, LayoutTemplateIcon, RotateCcwIcon } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

import {
  MAX_ITEM_ROWS,
  MAX_TOOLBAR_ROWS,
  TOOLBAR_COLUMNS,
  TOOLBAR_ITEMS,
  TOOLBAR_LABELS,
  TOOLBAR_MIN,
  TOOLBAR_ROW,
  overlaps,
  type Placement,
  type ToolbarItemId,
  type ToolbarLayout,
} from './layout'

type Drag = {
  id: ToolbarItemId
  mode: 'move' | 'resize'
  startX: number
  startY: number
  start: Placement
  /** Kandydat na nowe położenie (podgląd), z przyciskiem do zamiany miejscami albo null. */
  target: Placement
  swap: ToolbarItemId | null
  valid: boolean
}

/**
 * Pasek jako siatka: każdy przycisk ma swoje pole (kolumna, rząd, szerokość, wysokość) z układu konta, a przycisk
 * wypełnia całe pole. Przycisk, którego teraz nie ma (np. „Za mała marża” bez takich wierszy), zostawia puste miejsce.
 *
 * W trybie edycji przyciski nie działają: przeciągnięcie przenosi przycisk (na zajęte pole: zamiana miejscami, gdy
 * tamten mieści się w zwolnionym), róg zmienia rozmiar, a strzałki (z Shift rozmiar) robią to samo z klawiatury.
 * Widać wtedy wszystkie przyciski, także te ukryte, i jeden pusty rząd na dole do przeniesienia przycisku niżej.
 */
export function ToolbarGrid({
  layout,
  items,
  editing,
  onChange,
}: {
  layout: ToolbarLayout
  /** Treść przycisku; null albo undefined = przycisku teraz nie ma. */
  items: Partial<Record<ToolbarItemId, React.ReactNode>>
  editing: boolean
  onChange: (layout: ToolbarLayout) => void
}) {
  const gridRef = useRef<HTMLDivElement>(null)
  const [drag, setDrag] = useState<Drag | null>(null)
  // Szerokość kolumny siatki w px, odstęp i rem: z nich minimalny rozmiar przycisku w kolumnach.
  const [metrics, setMetrics] = useState<{ colStep: number; gapX: number; rem: number } | null>(null)
  useEffect(() => {
    const grid = gridRef.current
    if (!grid) return
    const observer = new ResizeObserver(() => {
      const gapX = parseFloat(getComputedStyle(grid).columnGap) || 0
      setMetrics({
        colStep: (grid.getBoundingClientRect().width + gapX) / TOOLBAR_COLUMNS,
        gapX,
        rem: parseFloat(getComputedStyle(document.documentElement).fontSize) || 16,
      })
    })
    observer.observe(grid)
    return () => observer.disconnect()
  }, [])

  const shown = TOOLBAR_ITEMS.filter((id) => editing || (items[id] !== null && items[id] !== undefined))
  const usedRows = Math.max(1, ...shown.map((id) => layout[id].y + layout[id].h))
  const rows = editing ? Math.min(MAX_TOOLBAR_ROWS, usedRows + 1) : usedRows

  /**
   * Najmniejsza szerokość przycisku w kolumnach przy danej wysokości: rem z {@link TOOLBAR_MIN} przeliczone na kolumny
   * bieżącej szerokości siatki, żeby zmniejszony przycisk nie ucinał napisu ani ikony.
   */
  const minColumns = (id: ToolbarItemId, h: number) => {
    if (!metrics) return 1
    const min = TOOLBAR_MIN[id]
    const width = (h >= 2 ? (min.tallWidth ?? min.width) : min.width) * metrics.rem
    return clamp(Math.ceil((width + metrics.gapX) / metrics.colStep), 1, TOOLBAR_COLUMNS)
  }

  /** Rozmiar po zmianie: nie mniejszy niż treść przycisku i nie poza siatkę. */
  const resized = (id: ToolbarItemId, start: Placement, w: number, h: number): Placement => {
    const height = clamp(h, TOOLBAR_MIN[id].rows, Math.min(MAX_ITEM_ROWS, MAX_TOOLBAR_ROWS - start.y))
    const width = clamp(w, Math.min(minColumns(id, height), TOOLBAR_COLUMNS - start.x), TOOLBAR_COLUMNS - start.x)
    return { ...start, w: width, h: height }
  }

  /** Przycisk mniejszy niż jego treść (układ z szerszego ekranu albo sprzed tej zasady): w edycji widać ostrzeżenie. */
  const tooSmall = (id: ToolbarItemId) => {
    const { w, h } = layout[id]
    return h < TOOLBAR_MIN[id].rows || w < minColumns(id, h)
  }

  /** Nowe położenie przycisku: dozwolone, gdy nic nie zasłania, albo zamiana miejscami z jednym przyciskiem. */
  const resolve = (id: ToolbarItemId, start: Placement, target: Placement, mode: Drag['mode']) => {
    const others = TOOLBAR_ITEMS.filter((other) => other !== id)
    const hit = others.filter((other) => overlaps(layout[other], target))
    if (hit.length === 0) return { swap: null, valid: true }
    if (mode === 'resize' || hit.length > 1) return { swap: null, valid: false }
    const other = hit[0]
    const moved = { ...layout[other], x: start.x, y: start.y }
    const fits =
      moved.x + moved.w <= TOOLBAR_COLUMNS &&
      moved.y + moved.h <= MAX_TOOLBAR_ROWS &&
      !overlaps(moved, target) &&
      !others.some((rest) => rest !== other && overlaps(layout[rest], moved))
    return { swap: fits ? other : null, valid: fits }
  }

  const apply = (id: ToolbarItemId, target: Placement, swap: ToolbarItemId | null, start: Placement) => {
    const next = { ...layout, [id]: target }
    if (swap) next[swap] = { ...layout[swap], x: start.x, y: start.y }
    onChange(next)
  }

  /** Kandydat z przesunięcia myszy: rozmiar pola siatki z jej szerokości, wysokości i odstępów. */
  const candidate = (current: Drag, clientX: number, clientY: number): Placement => {
    const grid = gridRef.current!
    const rect = grid.getBoundingClientRect()
    const style = getComputedStyle(grid)
    const gapX = parseFloat(style.columnGap) || 0
    const gapY = parseFloat(style.rowGap) || 0
    const colStep = (rect.width + gapX) / TOOLBAR_COLUMNS
    const rowStep = (rect.height + gapY) / rows
    const dx = Math.round((clientX - current.startX) / colStep)
    const dy = Math.round((clientY - current.startY) / rowStep)
    const { start } = current
    if (current.mode === 'resize') return resized(current.id, start, start.w + dx, start.h + dy)
    return {
      ...start,
      x: clamp(start.x + dx, 0, TOOLBAR_COLUMNS - start.w),
      y: clamp(start.y + dy, 0, MAX_TOOLBAR_ROWS - start.h),
    }
  }

  const startDrag = (event: React.PointerEvent, id: ToolbarItemId, mode: Drag['mode']) => {
    if (event.button !== 0) return
    event.preventDefault()
    event.stopPropagation()
    const start = layout[id]
    let current: Drag = {
      id,
      mode,
      startX: event.clientX,
      startY: event.clientY,
      start,
      target: start,
      swap: null,
      valid: true,
    }
    setDrag(current)
    const move = (e: PointerEvent) => {
      const target = candidate(current, e.clientX, e.clientY)
      current = { ...current, target, ...resolve(id, start, target, mode) }
      setDrag(current)
    }
    const end = (e: PointerEvent) => {
      window.removeEventListener('pointermove', move)
      window.removeEventListener('pointerup', end)
      window.removeEventListener('pointercancel', cancel)
      const target = candidate(current, e.clientX, e.clientY)
      const result = resolve(id, start, target, mode)
      if (result.valid) apply(id, target, result.swap, start)
      setDrag(null)
    }
    const cancel = () => {
      window.removeEventListener('pointermove', move)
      window.removeEventListener('pointerup', end)
      window.removeEventListener('pointercancel', cancel)
      setDrag(null)
    }
    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', end)
    window.addEventListener('pointercancel', cancel)
  }

  /** Strzałki przesuwają przycisk o pole, Shift+strzałki zmieniają jego rozmiar. */
  const onKeyDown = (event: React.KeyboardEvent, id: ToolbarItemId) => {
    const step = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[event.key]
    if (!step) return
    event.preventDefault()
    const start = layout[id]
    const target = event.shiftKey
      ? resized(id, start, start.w + step[0], start.h + step[1])
      : {
          ...start,
          x: clamp(start.x + step[0], 0, TOOLBAR_COLUMNS - start.w),
          y: clamp(start.y + step[1], 0, MAX_TOOLBAR_ROWS - start.h),
        }
    const result = resolve(id, start, target, event.shiftKey ? 'resize' : 'move')
    if (result.valid) apply(id, target, result.swap, start)
  }

  return (
    <div
      ref={gridRef}
      className={cn(
        'relative grid min-w-0 flex-1 gap-1.5',
        // Siatka pól w tle pokazuje, gdzie da się postawić przycisk.
        editing && 'rounded-md outline-2 outline-offset-2 outline-blue-500/60 outline-dashed',
      )}
      style={{
        gridTemplateColumns: `repeat(${TOOLBAR_COLUMNS}, minmax(0, 1fr))`,
        gridTemplateRows: `repeat(${rows}, ${TOOLBAR_ROW})`,
      }}
    >
      {shown.map((id) => {
        const placement = layout[id]
        const content = items[id]
        const dragged = drag?.id === id
        const small = editing && tooSmall(id)
        return (
          <div
            key={id}
            // Kafelki w polu na jeden rząd kładą ikonę obok napisu (`in-data-[rows=1]:` w ich treści).
            data-rows={placement.h}
            className={cn(
              // Przycisk wypełnia pole: nadpisuje stałe szerokości i wysokości kafelków.
              // Kafelki mają w środku najmniejszą wysokość (min-h-18), która w niskim polu też musi zniknąć.
              // @container: dopiski (liczba nowych, wariant wydruku) chowają się w wąskim polu.
              '@container relative flex min-h-0 min-w-0 *:min-h-0! *:w-auto! *:min-w-0 *:flex-1 *:shrink *:h-auto! *:overflow-hidden [&_.min-h-18]:min-h-0',
              dragged && 'opacity-40',
            )}
            style={{
              gridColumn: `${placement.x + 1} / span ${placement.w}`,
              gridRow: `${placement.y + 1} / span ${placement.h}`,
            }}
          >
            {content ?? (editing ? <span className="rounded-md border border-dashed bg-card/60" aria-hidden /> : null)}
            {editing && (
              <div
                role="button"
                tabIndex={0}
                aria-label={`${TOOLBAR_LABELS[id]}: przeciągnij, żeby przenieść; strzałki przesuwają, Shift+strzałki zmieniają rozmiar`}
                title={
                  small
                    ? `${TOOLBAR_LABELS[id]} · za mały, treść się nie mieści: powiększ go (róg)`
                    : `${TOOLBAR_LABELS[id]} · przeciągnij, róg zmienia rozmiar`
                }
                onPointerDown={(event) => startDrag(event, id, 'move')}
                onKeyDown={(event) => onKeyDown(event, id)}
                className={cn(
                  'absolute! inset-0 z-10 flex! cursor-grab items-end justify-start overflow-hidden rounded-md border-2 border-blue-500 bg-blue-500/10 outline-none select-none focus-visible:ring-3 focus-visible:ring-blue-500/50 active:cursor-grabbing dark:border-blue-400 dark:bg-blue-400/10',
                  small && 'border-amber-500 bg-amber-500/15 dark:border-amber-400',
                )}
              >
                <span
                  className={cn(
                    'm-0.5 max-w-full truncate rounded px-1 text-[0.65rem] leading-4 font-medium',
                    small ? 'bg-amber-300 text-amber-950' : 'bg-blue-600 text-white dark:bg-blue-500',
                  )}
                >
                  {TOOLBAR_LABELS[id]}
                  {content === null || content === undefined ? ' (teraz ukryty)' : ''}
                  {small ? ' · za mały' : ''}
                </span>
                <span
                  aria-hidden
                  onPointerDown={(event) => startDrag(event, id, 'resize')}
                  className="absolute right-0 bottom-0 size-3 cursor-se-resize rounded-tl-sm bg-blue-600 dark:bg-blue-400"
                />
              </div>
            )}
          </div>
        )
      })}
      {drag && (
        <div
          aria-hidden
          className={cn(
            'pointer-events-none z-20 rounded-md border-2 border-dashed',
            drag.valid
              ? 'border-emerald-600 bg-emerald-500/20 dark:border-emerald-400'
              : 'border-red-600 bg-red-500/20 dark:border-red-400',
          )}
          style={{
            gridColumn: `${drag.target.x + 1} / span ${drag.target.w}`,
            gridRow: `${drag.target.y + 1} / span ${drag.target.h}`,
          }}
        />
      )}
    </div>
  )
}

const clamp = (value: number, min: number, max: number) => Math.max(min, Math.min(max, value))

/** Pasek trybu edycji nad paskiem działań: co można zrobić i przyciski zakończenia. */
export function LayoutEditBar({
  onDefault,
  onCancel,
  onDone,
  columnsChanged,
  onDefaultColumns,
}: {
  onDefault: () => void
  onCancel: () => void
  onDone: () => void
  columnsChanged: boolean
  onDefaultColumns: () => void
}) {
  return (
    <div
      data-keep-grid-selection
      className="mb-2 flex flex-wrap items-center gap-x-3 gap-y-2 rounded-lg border border-blue-300 bg-blue-100 px-3 py-2 text-sm text-blue-950 dark:border-blue-800 dark:bg-blue-950 dark:text-blue-50"
    >
      <LayoutTemplateIcon aria-hidden className="size-4 shrink-0" />
      <p className="min-w-0 flex-1 text-pretty">
        <span className="font-semibold">Edycja układu.</span> Przeciągnij przycisk, żeby go przenieść (na inny: zamiana
        miejscami), a róg, żeby zmienić rozmiar. Szerokość kolumn tabeli zmieniasz, przeciągając krawędź nagłówka. Układ
        zapisuje się dla Twojego konta.
      </p>
      <div className="flex flex-wrap gap-2">
        {columnsChanged && (
          <Button variant="ghost" size="sm" onClick={onDefaultColumns}>
            Domyślne kolumny
          </Button>
        )}
        <Button variant="ghost" size="sm" onClick={onDefault}>
          <RotateCcwIcon />
          Domyślny układ
        </Button>
        <Button variant="outline" size="sm" onClick={onCancel}>
          Anuluj
        </Button>
        <Button size="sm" onClick={onDone}>
          <CheckIcon />
          Gotowe
        </Button>
      </div>
    </div>
  )
}
