import { useCallback, useEffect, useImperativeHandle, useRef, useState, type Ref } from 'react'

import { cn } from '@/lib/utils'

import type { MapElement, MapElementView, Risk } from './api'
import { RISK_FILL } from './format'
import {
  alignMove,
  alignResize,
  bounds,
  center,
  resizeTo,
  sameSizeMarks,
  type Guide,
  type Point,
  type SizeMark,
} from './geometry'

/** Widok płótna: lewy górny róg w cm i skala (piksele na centymetr). */
type View = { x: number; y: number; scale: number }

export type MapCanvasHandle = { fit: () => void; zoom: (factor: number) => void; centerPoint: () => Point }

type Drag =
  | { kind: 'pan'; startX: number; startY: number; view: View; moved: boolean; onElement: boolean }
  | { kind: 'move'; id: string; offset: Point; moved: boolean }
  | { kind: 'resize'; id: string }

const MIN_SCALE = 0.05
const MAX_SCALE = 4

/**
 * Płótno mapy w SVG: kółko myszy przybliża wokół kursora, przeciągnięcie tła przesuwa widok, a w trybie edycji
 * przeciągnięcie elementu przesuwa go z wyrównaniem do krawędzi i środków innych elementów (prowadnice jak w Canvie,
 * Alt wyłącza) albo do siatki 10 cm, róg zmienia rozmiar. Tekst ma stałą wielkość
 * na ekranie bez względu na przybliżenie.
 */
export function MapCanvas({
  elements,
  selectedId,
  editing,
  highlightShelfElement,
  selectedShelfId,
  onSelect,
  onChange,
  onCommit,
  onDropProduct,
  ref,
}: {
  elements: MapElementView[]
  selectedId: string | null
  editing: boolean
  /** Element z półką otwartą z adresu (np. z listy dat ważności). */
  highlightShelfElement?: string | null
  /** Półka otwarta w panelu: jej pas na regale dostaje obwódkę. */
  selectedShelfId?: string | null
  /** Klik w element; klik w pas półki podaje też półkę. */
  onSelect: (id: string | null, shelfId?: string) => void
  /** Zmiana w trakcie przeciągania (bez wpisu do historii). */
  onChange: (id: string, patch: Partial<MapElement>) => void
  /** Koniec przeciągania: wpis do historii cofania. */
  onCommit: () => void
  /** Produkt upuszczony z panelu półki na element. */
  onDropProduct?: (elementId: string) => void
  ref?: Ref<MapCanvasHandle>
}) {
  const container = useRef<HTMLDivElement>(null)
  const [size, setSize] = useState({ width: 0, height: 0 })
  const [view, setView] = useState<View>({ x: -100, y: -100, scale: 0.5 })
  const drag = useRef<Drag | null>(null)
  const [guides, setGuides] = useState<Guide[]>([])
  // Dopóki ktoś nie przesunie ani nie przybliży widoku, mapa dopasowuje się do zmieniającego się płótna.
  const touched = useRef(false)

  useEffect(() => {
    const node = container.current
    if (!node) return
    const observer = new ResizeObserver(([entry]) => {
      setSize({ width: entry.contentRect.width, height: entry.contentRect.height })
    })
    observer.observe(node)
    return () => observer.disconnect()
  }, [])

  const fit = useCallback(() => {
    const box = bounds(elements)
    const margin = 100
    const width = box.maxX - box.minX + margin * 2
    const height = box.maxY - box.minY + margin * 2
    const scale = Math.min(MAX_SCALE, Math.max(MIN_SCALE, Math.min(size.width / width, size.height / height)))
    setView({
      scale,
      x: box.minX - margin - (size.width / scale - width) / 2,
      y: box.minY - margin - (size.height / scale - height) / 2,
    })
  }, [elements, size])

  // Całość mapy po zmierzeniu płótna i przy każdej zmianie jego rozmiaru, dopóki widok jest nieruszony.
  useEffect(() => {
    if (!touched.current && size.width > 0 && size.height > 0 && elements.length > 0) fit()
  }, [elements.length, fit, size.width, size.height])

  const toWorld = useCallback(
    (clientX: number, clientY: number): Point => {
      const rect = container.current!.getBoundingClientRect()
      return { x: view.x + (clientX - rect.left) / view.scale, y: view.y + (clientY - rect.top) / view.scale }
    },
    [view],
  )

  const zoomAt = useCallback((factor: number, clientX?: number, clientY?: number) => {
    setView((current) => {
      const rect = container.current!.getBoundingClientRect()
      const px = clientX === undefined ? rect.width / 2 : clientX - rect.left
      const py = clientY === undefined ? rect.height / 2 : clientY - rect.top
      const scale = Math.min(MAX_SCALE, Math.max(MIN_SCALE, current.scale * factor))
      const worldX = current.x + px / current.scale
      const worldY = current.y + py / current.scale
      return { scale, x: worldX - px / scale, y: worldY - py / scale }
    })
  }, [])

  useImperativeHandle(
    ref,
    () => ({
      fit,
      zoom: (factor: number) => {
        touched.current = true
        zoomAt(factor)
      },
      centerPoint: () => ({ x: view.x + size.width / view.scale / 2, y: view.y + size.height / view.scale / 2 }),
    }),
    [fit, size, view, zoomAt],
  )

  // Kółko myszy z passive: false, żeby nie przewijać strony.
  useEffect(() => {
    const node = container.current
    if (!node) return
    const onWheel = (event: WheelEvent) => {
      event.preventDefault()
      touched.current = true
      zoomAt(Math.exp(-event.deltaY * 0.0015), event.clientX, event.clientY)
    }
    node.addEventListener('wheel', onWheel, { passive: false })
    return () => node.removeEventListener('wheel', onWheel)
  }, [zoomAt])

  const onPointerDown = (event: React.PointerEvent) => {
    if (event.button !== 0) return
    const target = event.target as Element
    const handle = target.closest('[data-handle]')
    const elementNode = target.closest('[data-element]')
    ;(event.currentTarget as Element).setPointerCapture(event.pointerId)
    if (editing && handle && selectedId) {
      drag.current = { kind: 'resize', id: selectedId }
      return
    }
    if (elementNode) {
      const id = elementNode.getAttribute('data-element')!
      onSelect(id, editing ? undefined : (target.closest('[data-shelf]')?.getAttribute('data-shelf') ?? undefined))
      const element = elements.find((candidate) => candidate.id === id)
      if (editing && element) {
        const point = toWorld(event.clientX, event.clientY)
        drag.current = { kind: 'move', id, offset: { x: point.x - element.x, y: point.y - element.y }, moved: false }
        return
      }
    }
    drag.current = {
      kind: 'pan',
      startX: event.clientX,
      startY: event.clientY,
      view,
      moved: false,
      onElement: elementNode !== null,
    }
  }

  const onPointerMove = (event: React.PointerEvent) => {
    const current = drag.current
    if (!current) return
    if (current.kind === 'pan') {
      const dx = event.clientX - current.startX
      const dy = event.clientY - current.startY
      if (Math.abs(dx) + Math.abs(dy) > 3) {
        current.moved = true
        touched.current = true
      }
      setView({
        ...current.view,
        x: current.view.x - dx / current.view.scale,
        y: current.view.y - dy / current.view.scale,
      })
      return
    }
    const element = elements.find((candidate) => candidate.id === current.id)
    if (!element) return
    const point = toWorld(event.clientX, event.clientY)
    // Wyrównanie do innych elementów w zasięgu 8 pikseli ekranu; Alt przesuwa bez przyciągania do elementów.
    const threshold = event.altKey ? -1 : 8 / view.scale
    // Alejka przesuwa się razem ze swoimi regałami, więc nie wyrównuje się do nich.
    const others = elements.filter(
      (candidate) => candidate.id !== element.id && !(element.kind === 'AISLE' && candidate.aisleId === element.id),
    )
    if (current.kind === 'move') {
      const aligned = alignMove(element, point.x - current.offset.x, point.y - current.offset.y, others, threshold)
      setGuides(aligned.guides)
      if (aligned.x !== element.x || aligned.y !== element.y) {
        current.moved = true
        onChange(current.id, { x: aligned.x, y: aligned.y })
      }
    } else {
      const aligned = alignResize(element, resizeTo(element, point), others, threshold)
      setGuides(aligned.guides)
      onChange(current.id, aligned.size)
    }
  }

  const onPointerUp = () => {
    const current = drag.current
    drag.current = null
    setGuides([])
    if (!current) return
    // Klik w puste tło zdejmuje zaznaczenie; klik w element już go zaznaczył.
    if (current.kind === 'pan' && !current.moved && !current.onElement) onSelect(null)
    if ((current.kind === 'move' && current.moved) || current.kind === 'resize') onCommit()
  }

  // Najpierw strefy i alejki (pod spodem), potem regały i palety.
  const layers = [...elements].sort((a, b) => layer(a.kind) - layer(b.kind))
  const fontSize = 12 / view.scale
  // Ten sam rozmiar co elementy obok (jak w Canvie): przy zaznaczonym elemencie w edycji, także w trakcie przeciągania.
  const selectedElement = editing ? elements.find((candidate) => candidate.id === selectedId) : undefined
  const sizeMarks: SizeMark[] = selectedElement
    ? sameSizeMarks(
        selectedElement,
        elements.filter((candidate) => candidate.id !== selectedElement.id),
        14 / view.scale,
      )
    : []
  const gridStep = view.scale < 0.15 ? 500 : 100

  return (
    <div
      ref={container}
      className="relative size-full touch-none overflow-hidden bg-muted/40 select-none"
      onPointerDown={onPointerDown}
      onPointerMove={onPointerMove}
      onPointerUp={onPointerUp}
      onPointerCancel={onPointerUp}
      onDragOver={(event) => {
        if (onDropProduct && (event.target as Element).closest('[data-element]')) event.preventDefault()
      }}
      onDrop={(event) => {
        const id = (event.target as Element).closest('[data-element]')?.getAttribute('data-element')
        if (id && onDropProduct) {
          event.preventDefault()
          onDropProduct(id)
        }
      }}
    >
      <svg
        className="absolute inset-0 size-full"
        viewBox={`${view.x} ${view.y} ${size.width / view.scale} ${size.height / view.scale}`}
        role="img"
        aria-label="Mapa sklepu"
      >
        <defs>
          <pattern id="shelf-grid" width={gridStep} height={gridStep} patternUnits="userSpaceOnUse">
            <path
              d={`M ${gridStep} 0 L 0 0 0 ${gridStep}`}
              fill="none"
              className="stroke-foreground/10"
              strokeWidth={1 / view.scale}
            />
          </pattern>
        </defs>
        <rect
          x={view.x}
          y={view.y}
          width={size.width / view.scale}
          height={size.height / view.scale}
          fill="url(#shelf-grid)"
        />
        {layers.map((element) => (
          <ElementShape
            key={element.id}
            element={element}
            selected={element.id === selectedId}
            highlighted={element.id === highlightShelfElement}
            selectedShelfId={selectedShelfId}
            editing={editing}
            fontSize={fontSize}
            stroke={1 / view.scale}
          />
        ))}
        {guides.map((guide, index) => (
          <line
            key={index}
            x1={guide.axis === 'x' ? guide.at : guide.from}
            x2={guide.axis === 'x' ? guide.at : guide.to}
            y1={guide.axis === 'x' ? guide.from : guide.at}
            y2={guide.axis === 'x' ? guide.to : guide.at}
            className="pointer-events-none stroke-fuchsia-500"
            strokeWidth={1.5 / view.scale}
          />
        ))}
        {sizeMarks.map((mark, index) => (
          <SizeMarkLine key={index} mark={mark} scale={view.scale} />
        ))}
      </svg>
      <div className="pointer-events-none absolute bottom-2 left-2 rounded-md bg-background/80 px-2 py-1 text-xs tabular-nums text-muted-foreground">
        {gridStep === 100 ? 'kratka 1 m' : 'kratka 5 m'}
        {!editing && elements.some((element) => element.kind === 'RACK' && element.shelfCount > 1) && (
          <span className="ms-2 border-s ps-2">pasy regału = półki 1, 2, … (1 = dół) · mruga = krótki termin</span>
        )}
      </div>
    </div>
  )
}

/** Odcinek wymiaru z kreskami na końcach i podpisem, w kolorze prowadnic. */
function SizeMarkLine({ mark, scale }: { mark: SizeMark; scale: number }) {
  const tick = 5 / scale
  const stroke = 1.5 / scale
  const horizontal = mark.axis === 'x'
  const middle = (mark.from + mark.to) / 2
  const line = horizontal
    ? { x1: mark.from, x2: mark.to, y1: mark.at, y2: mark.at }
    : { x1: mark.at, x2: mark.at, y1: mark.from, y2: mark.to }
  const ends = [mark.from, mark.to].map((end) =>
    horizontal
      ? { x1: end, x2: end, y1: mark.at - tick, y2: mark.at + tick }
      : { x1: mark.at - tick, x2: mark.at + tick, y1: end, y2: end },
  )
  const fontSize = 11 / scale
  return (
    <g className="pointer-events-none">
      <line {...line} className="stroke-fuchsia-500" strokeWidth={stroke} />
      {ends.map((end, index) => (
        <line key={index} {...end} className="stroke-fuchsia-500" strokeWidth={stroke} />
      ))}
      <text
        x={horizontal ? middle : mark.at - tick}
        y={horizontal ? mark.at - tick : middle}
        textAnchor={horizontal ? 'middle' : 'end'}
        dominantBaseline={horizontal ? 'auto' : 'middle'}
        fontSize={fontSize}
        className="fill-fuchsia-700 font-medium dark:fill-fuchsia-300"
        paintOrder="stroke"
        style={{ stroke: 'var(--card)', strokeWidth: 3 / scale }}
      >
        {mark.label}
      </text>
    </g>
  )
}

function layer(kind: MapElement['kind']) {
  return kind === 'ZONE' ? 0 : kind === 'AISLE' ? 1 : 2
}

function worstRisk(element: MapElementView): Risk | null {
  const order: Risk[] = ['HIGH_RISK', 'MEDIUM_RISK', 'LIKELY_SOLD']
  for (const risk of order) {
    if (element.shelves.some((shelf) => shelf.worstRisk === risk)) return risk
  }
  return null
}

/**
 * Regał i paleta dzielona z kilkoma półkami: prostokąt podzielony wzdłuż długości na pasy, po jednym na półkę albo
 * część (od lewej numer 1, 2, …; numer półki 1 = dół), każdy w kolorze najgorszego alertu swojej półki.
 */
function ShelfStrips({
  element,
  selectedShelfId,
  editing,
  fontSize,
  stroke,
}: {
  element: MapElementView
  selectedShelfId?: string | null
  editing: boolean
  fontSize: number
  stroke: number
}) {
  const count = Math.max(element.shelfCount, element.shelves.length)
  const strip = element.length / count
  const byPosition = new Map(element.shelves.map((shelf) => [shelf.position, shelf]))
  const word = element.kind === 'SPLIT_PALLET' ? 'Część' : 'Półka'
  // Numer w pasie, gdy się mieści; przy oddaleniu zostają same kolory.
  const numberSize = Math.min(fontSize * 0.8, strip * 0.5, element.width * 0.32)
  const showNumbers = numberSize >= fontSize * 0.45
  return (
    <>
      {Array.from({ length: count }, (_, index) => {
        const position = index + 1
        const shelf = byPosition.get(position)
        const risk = shelf?.worstRisk ?? null
        const x = element.x + strip * index
        // Krótki termin (partia w oknie alertu) mruga kolorem alertu; poza edycją i bez ograniczonego ruchu.
        const blink = !editing && (shelf?.alertCount ?? 0) > 0
        return (
          <g key={position} data-shelf={shelf?.id}>
            {shelf && (
              <title>
                {`${word} ${position}: ${shelf.productCount} art.` +
                  (shelf.alertCount > 0 ? `, ${shelf.alertCount} do sprawdzenia` : '')}
              </title>
            )}
            <rect
              x={x}
              y={element.y}
              width={strip}
              height={element.width}
              className={cn(risk ? RISK_FILL[risk] : 'fill-transparent', blink && 'shelf-blink')}
            />
            {index > 0 && (
              <line
                x1={x}
                x2={x}
                y1={element.y}
                y2={element.y + element.width}
                className="stroke-foreground/40"
                strokeWidth={stroke}
              />
            )}
            {showNumbers && (
              <text
                x={x + numberSize * 0.45}
                y={element.y + numberSize * 0.75}
                fontSize={numberSize}
                className="pointer-events-none fill-foreground/60 font-semibold tabular-nums"
              >
                {position}
              </text>
            )}
            {shelf && shelf.id === selectedShelfId && (
              <rect
                x={x + stroke}
                y={element.y + stroke}
                width={Math.max(0, strip - 2 * stroke)}
                height={Math.max(0, element.width - 2 * stroke)}
                fill="none"
                className="pointer-events-none stroke-primary"
                strokeWidth={stroke * 2.5}
              />
            )}
          </g>
        )
      })}
    </>
  )
}

function ElementShape({
  element,
  selected,
  highlighted,
  selectedShelfId,
  editing,
  fontSize,
  stroke,
}: {
  element: MapElementView
  selected: boolean
  highlighted: boolean
  selectedShelfId?: string | null
  editing: boolean
  fontSize: number
  stroke: number
}) {
  const c = center(element)
  const risk = worstRisk(element)
  const strips = (element.kind === 'RACK' || element.kind === 'SPLIT_PALLET') && element.shelfCount > 1
  const alerts = element.shelves.reduce((sum, shelf) => sum + shelf.alertCount, 0)
  const products = element.shelves.reduce((sum, shelf) => sum + shelf.productCount, 0)
  const { length: l, width: w } = element
  const body =
    element.kind === 'AISLE'
      ? 'fill-sky-100/60 stroke-sky-500/60 dark:fill-sky-950/40'
      : element.kind === 'ZONE'
        ? 'stroke-foreground/30'
        : risk && !strips
          ? cn(RISK_FILL[risk], 'stroke-foreground/60', !editing && alerts > 0 && 'shelf-blink')
          : element.kind === 'RACK'
            ? 'fill-card stroke-foreground/60'
            : 'fill-orange-100 stroke-orange-700/70 dark:fill-orange-950/60'
  // Podpis tylko, gdy mieści się wzdłuż elementu (przy oddaleniu regały zostają bez napisów).
  const showLabel = fontSize * element.name.length * 0.62 < l * 0.92 || selected
  return (
    <g
      data-element={element.id}
      transform={`rotate(${element.rotation} ${c.x} ${c.y})`}
      className={cn(editing ? 'cursor-move' : 'cursor-pointer')}
    >
      <rect
        x={element.x}
        y={element.y}
        width={l}
        height={w}
        rx={element.kind === 'AISLE' ? 0 : Math.min(l, w) * 0.06}
        className={body}
        style={element.kind === 'ZONE' ? { fill: element.color ?? '#94a3b8', fillOpacity: 0.18 } : undefined}
        strokeWidth={stroke * (element.kind === 'AISLE' ? 1.5 : 1.2)}
        strokeDasharray={
          element.kind === 'AISLE' || element.kind === 'ZONE' ? `${6 * stroke} ${4 * stroke}` : undefined
        }
      />
      {strips && (
        <ShelfStrips
          element={element}
          selectedShelfId={selectedShelfId}
          editing={editing}
          fontSize={fontSize}
          stroke={stroke}
        />
      )}
      {strips && (
        // Obrys jeszcze raz nad pasami, żeby kolor półek nie zjadał krawędzi.
        <rect
          x={element.x}
          y={element.y}
          width={l}
          height={w}
          rx={Math.min(l, w) * 0.06}
          fill="none"
          className="pointer-events-none stroke-foreground/60"
          strokeWidth={stroke * 1.2}
        />
      )}
      {element.kind === 'RACK' && (
        // Front regału (strona do klienta): grubsza krawędź na dole.
        <line
          x1={element.x}
          x2={element.x + l}
          y1={element.y + w}
          y2={element.y + w}
          className="stroke-foreground/80"
          strokeWidth={stroke * 3}
        />
      )}
      {(selected || highlighted) && (
        <rect
          x={element.x - 4 * stroke}
          y={element.y - 4 * stroke}
          width={l + 8 * stroke}
          height={w + 8 * stroke}
          fill="none"
          className={highlighted && !selected ? 'stroke-red-600' : 'stroke-primary'}
          strokeWidth={stroke * 2}
        />
      )}
      {showLabel && (
        <text
          x={c.x}
          y={element.kind === 'AISLE' ? element.y + w - fontSize : c.y}
          fontSize={fontSize}
          textAnchor="middle"
          dominantBaseline="central"
          className="pointer-events-none fill-foreground font-medium"
          transform={element.rotation > 90 && element.rotation < 270 ? `rotate(180 ${c.x} ${c.y})` : undefined}
        >
          {element.name}
        </text>
      )}
      {alerts > 0 && (
        <g className="pointer-events-none">
          <circle
            cx={element.x + l}
            cy={element.y}
            r={fontSize * 0.95}
            className={
              risk === 'HIGH_RISK' ? 'fill-red-600' : risk === 'MEDIUM_RISK' ? 'fill-amber-500' : 'fill-zinc-500'
            }
          />
          <text
            x={element.x + l}
            y={element.y}
            fontSize={fontSize * 0.9}
            textAnchor="middle"
            dominantBaseline="central"
            className="fill-white font-semibold tabular-nums"
          >
            {alerts}
          </text>
        </g>
      )}
      {!editing && products === 0 && element.shelves.length > 0 && <title>{`${element.name}: bez produktów`}</title>}
      {editing && selected && (
        <rect
          data-handle
          x={element.x + l - 6 * stroke}
          y={element.y + w - 6 * stroke}
          width={12 * stroke}
          height={12 * stroke}
          className="cursor-nwse-resize fill-primary"
        />
      )}
    </g>
  )
}
