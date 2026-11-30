import type { MapElement } from './api'

/** Siatka przyciągania w centymetrach. */
export const SNAP = 10

export type Point = { x: number; y: number }

export function snap(value: number, step = SNAP) {
  return Math.round(value / step) * step
}

export function center(element: Pick<MapElement, 'x' | 'y' | 'length' | 'width'>): Point {
  return { x: element.x + element.length / 2, y: element.y + element.width / 2 }
}

export function rotate(point: Point, degrees: number): Point {
  const rad = (degrees * Math.PI) / 180
  const cos = Math.cos(rad)
  const sin = Math.sin(rad)
  return { x: point.x * cos - point.y * sin, y: point.x * sin + point.y * cos }
}

/** Czy punkt leży w obróconym prostokącie elementu. */
export function contains(element: MapElement, point: Point) {
  const c = center(element)
  const local = rotate({ x: point.x - c.x, y: point.y - c.y }, -element.rotation)
  return Math.abs(local.x) <= element.length / 2 && Math.abs(local.y) <= element.width / 2
}

/**
 * Zmiana rozmiaru za prawy dolny róg w układzie elementu: lewy górny róg (przed obrotem) stoi w miejscu, więc przy
 * obróconym elemencie przesuwa się środek.
 */
export function resizeTo(element: MapElement, pointer: Point): Pick<MapElement, 'x' | 'y' | 'length' | 'width'> {
  const c = center(element)
  const anchor = rotate({ x: -element.length / 2, y: -element.width / 2 }, element.rotation)
  const anchorWorld = { x: c.x + anchor.x, y: c.y + anchor.y }
  const local = rotate({ x: pointer.x - anchorWorld.x, y: pointer.y - anchorWorld.y }, -element.rotation)
  const length = Math.max(SNAP, snap(local.x))
  const width = Math.max(SNAP, snap(local.y))
  const half = rotate({ x: length / 2, y: width / 2 }, element.rotation)
  const newCenter = { x: anchorWorld.x + half.x, y: anchorWorld.y + half.y }
  return { x: Math.round(newCenter.x - length / 2), y: Math.round(newCenter.y - width / 2), length, width }
}

/** Prostokąt obejmujący wszystkie elementy (do „Pokaż całość”). */
export function bounds(elements: MapElement[]) {
  if (elements.length === 0) return { minX: 0, minY: 0, maxX: 2000, maxY: 1200 }
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  for (const element of elements) {
    const c = center(element)
    // Połowy prostokąta obejmującego obrócony element.
    const rad = (element.rotation * Math.PI) / 180
    const cos = Math.abs(Math.cos(rad))
    const sin = Math.abs(Math.sin(rad))
    const halfX = (element.length * cos + element.width * sin) / 2
    const halfY = (element.length * sin + element.width * cos) / 2
    minX = Math.min(minX, c.x - halfX)
    minY = Math.min(minY, c.y - halfY)
    maxX = Math.max(maxX, c.x + halfX)
    maxY = Math.max(maxY, c.y + halfY)
  }
  return { minX, minY, maxX, maxY }
}

/** Prostokąt obejmujący obrócony element (osie mapy). */
export type Box = { minX: number; minY: number; maxX: number; maxY: number; cx: number; cy: number }

export function box(element: Pick<MapElement, 'x' | 'y' | 'length' | 'width' | 'rotation'>): Box {
  const c = center(element)
  const rad = (element.rotation * Math.PI) / 180
  const cos = Math.abs(Math.cos(rad))
  const sin = Math.abs(Math.sin(rad))
  const halfX = (element.length * cos + element.width * sin) / 2
  const halfY = (element.length * sin + element.width * cos) / 2
  return { minX: c.x - halfX, minY: c.y - halfY, maxX: c.x + halfX, maxY: c.y + halfY, cx: c.x, cy: c.y }
}

/** Prowadnica wyrównania: pionowa (x) albo pozioma (y) linia na wysokości wspólnej krawędzi lub środka. */
export type Guide = { axis: 'x' | 'y'; at: number; from: number; to: number }

/** Krawędzie i środek w osi: lewa/środek/prawa albo góra/środek/dół. */
function lines(b: Box, axis: 'x' | 'y') {
  return axis === 'x' ? [b.minX, b.cx, b.maxX] : [b.minY, b.cy, b.maxY]
}

/**
 * Przyciąganie jak w Canvie: krawędź albo środek przesuwanego elementu łapie najbliższą krawędź albo środek innego
 * elementu w zasięgu {@code threshold} (cm); bez trafienia w danej osi zostaje siatka 10 cm. Zwraca też prowadnice
 * do narysowania, od jednego elementu do drugiego.
 */
export function alignMove(
  moving: MapElement,
  rawX: number,
  rawY: number,
  others: MapElement[],
  threshold: number,
): { x: number; y: number; guides: Guide[] } {
  const probe = box({ ...moving, x: rawX, y: rawY })
  const targets = others.map(box)
  const result = { x: snap(rawX), y: snap(rawY), guides: [] as Guide[] }
  for (const axis of ['x', 'y'] as const) {
    let best: { delta: number; at: number } | null = null
    for (const target of targets) {
      for (const own of lines(probe, axis)) {
        for (const line of lines(target, axis)) {
          const delta = line - own
          if (Math.abs(delta) <= threshold && (!best || Math.abs(delta) < Math.abs(best.delta))) {
            best = { delta, at: line }
          }
        }
      }
    }
    if (!best) continue
    if (axis === 'x') result.x = Math.round(rawX + best.delta)
    else result.y = Math.round(rawY + best.delta)
  }
  // Prowadnice po dociągnięciu: każda wspólna linia z każdym elementem, rozciągnięta między nimi.
  const placed = box({ ...moving, x: result.x, y: result.y })
  for (const axis of ['x', 'y'] as const) {
    const seen = new Set<number>()
    for (const target of targets) {
      for (const own of lines(placed, axis)) {
        for (const line of lines(target, axis)) {
          if (Math.abs(line - own) < 0.5 && !seen.has(Math.round(line))) {
            seen.add(Math.round(line))
            const from = axis === 'x' ? Math.min(placed.minY, target.minY) : Math.min(placed.minX, target.minX)
            const to = axis === 'x' ? Math.max(placed.maxY, target.maxY) : Math.max(placed.maxX, target.maxX)
            result.guides.push({ axis, at: line, from, to })
          }
        }
      }
    }
  }
  return result
}

/**
 * Znacznik „ten sam rozmiar” jak w Canvie: odcinek wymiaru wzdłuż osi (x = szerokość w poziomie, y = w pionie)
 * z podpisem, rysowany przy zmienianym elemencie i przy każdym elemencie o tym samym wymiarze.
 */
export type SizeMark = { axis: 'x' | 'y'; from: number; to: number; at: number; label: string }

/** „Obok” dla znaczników tego samego rozmiaru: przerwa do 3 m. */
const NEAR_GAP = 300

/** Wymiar elementu w osi mapy (prostokąt obejmujący obrócony element). */
function extent(b: Box, axis: 'x' | 'y') {
  return axis === 'x' ? b.maxX - b.minX : b.maxY - b.minY
}

/** Odcinek wymiaru tuż nad (x) albo na lewo (y) od prostokąta. */
function sizeMark(b: Box, axis: 'x' | 'y', offset: number): SizeMark {
  const value = Math.round(extent(b, axis))
  const label =
    value >= 100 ? `${(value / 100).toLocaleString('pl-PL', { maximumFractionDigits: 2 })} m` : `${value} cm`
  return axis === 'x'
    ? { axis, from: b.minX, to: b.maxX, at: b.minY - offset, label }
    : { axis, from: b.minY, to: b.maxY, at: b.minX - offset, label }
}

/**
 * Elementy o tym samym wymiarze co {@code element} w danej osi (do 0,5 cm). Dla rozróżnienia półek: regały i palety
 * porównujemy z regałami i paletami, alejki z alejkami, strefy ze strefami.
 */
export function sameSizeMarks(element: MapElement, others: MapElement[], offset: number): SizeMark[] {
  const own = box(element)
  const marks: SizeMark[] = []
  // Tylko „te obok”: przerwa między prostokątami najwyżej NEAR_GAP, inaczej przy wielu jednakowych regałach
  // znaczniki byłyby w całym sklepie.
  others = others.filter((other) => {
    const b = box(other)
    const gapX = Math.max(0, b.minX - own.maxX, own.minX - b.maxX)
    const gapY = Math.max(0, b.minY - own.maxY, own.minY - b.maxY)
    return gapX <= NEAR_GAP && gapY <= NEAR_GAP
  })
  for (const axis of ['x', 'y'] as const) {
    const value = extent(own, axis)
    const matches = others.filter(
      (other) => sameFamily(other.kind, element.kind) && Math.abs(extent(box(other), axis) - value) < 0.5,
    )
    if (matches.length === 0) continue
    marks.push(sizeMark(own, axis, offset))
    for (const match of matches) marks.push(sizeMark(box(match), axis, offset))
  }
  return marks
}

function sameFamily(a: MapElement['kind'], b: MapElement['kind']) {
  const family = (kind: MapElement['kind']) => (kind === 'AISLE' ? 'aisle' : kind === 'ZONE' ? 'zone' : 'holder')
  return family(a) === family(b)
}

/**
 * Zmiana rozmiaru elementu bez obrotu (0° albo 180°): prawa i dolna krawędź łapią krawędzie innych elementów,
 * a długość i szerokość łapią ten sam wymiar co inne elementy (jak w Canvie, z odcinkami wymiaru). Bliższe trafienie
 * wygrywa. Obrócone o inny kąt zostają przy siatce.
 */
export function alignResize(
  element: MapElement,
  size: Pick<MapElement, 'x' | 'y' | 'length' | 'width'>,
  others: MapElement[],
  threshold: number,
): { size: Pick<MapElement, 'x' | 'y' | 'length' | 'width'>; guides: Guide[] } {
  if (element.rotation % 180 !== 0) return { size, guides: [] }
  const guides: Guide[] = []
  let { length, width } = size
  const right = size.x + length
  const bottom = size.y + width
  // Najlepsze trafienie w osi: nowy wymiar i czy to krawędź (prowadnica), czy ten sam rozmiar (odcinek wymiaru).
  type Hit = { value: number; distance: number; edge: number | null }
  let bestX: Hit | null = null
  let bestY: Hit | null = null
  const better = (hit: Hit, current: Hit | null) =>
    hit.distance <= threshold && (!current || hit.distance < current.distance)
  for (const other of others) {
    const target = box(other)
    for (const line of [target.minX, target.maxX]) {
      const hit = { value: line - size.x, distance: Math.abs(line - right), edge: line }
      if (better(hit, bestX)) bestX = hit
    }
    for (const line of [target.minY, target.maxY]) {
      const hit = { value: line - size.y, distance: Math.abs(line - bottom), edge: line }
      if (better(hit, bestY)) bestY = hit
    }
    if (!sameFamily(other.kind, element.kind)) continue
    const sameX = { value: extent(target, 'x'), distance: Math.abs(extent(target, 'x') - length), edge: null }
    if (better(sameX, bestX)) bestX = sameX
    const sameY = { value: extent(target, 'y'), distance: Math.abs(extent(target, 'y') - width), edge: null }
    if (better(sameY, bestY)) bestY = sameY
  }
  if (bestX && bestX.value >= SNAP) {
    length = Math.round(bestX.value)
    if (bestX.edge !== null) guides.push({ axis: 'x', at: bestX.edge, from: size.y - 200, to: size.y + width + 200 })
  }
  if (bestY && bestY.value >= SNAP) {
    width = Math.round(bestY.value)
    if (bestY.edge !== null) guides.push({ axis: 'y', at: bestY.edge, from: size.x - 200, to: size.x + length + 200 })
  }
  return { size: { ...size, length, width }, guides }
}
