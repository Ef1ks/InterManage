import type { AisleSegment, MapElement, MapElementView } from './api'
import { holdsProducts } from './format'
import { center, rotate } from './geometry'

export type Draft = { elements: MapElementView[]; segments: AisleSegment[] }

/** Skopiowane elementy: alejka razem ze swoimi regałami, paletami i odcinkami. */
export type Clipboard = { elements: MapElementView[]; segments: AisleSegment[]; rootId: string }

/** Zmiana elementu; przesunięta alejka przesuwa też wszystko, co w niej stoi. */
export function patchWithChildren(draft: Draft, id: string, patch: Partial<MapElement>): Draft {
  const element = draft.elements.find((candidate) => candidate.id === id)
  if (!element) return draft
  const dx = patch.x === undefined ? 0 : patch.x - element.x
  const dy = patch.y === undefined ? 0 : patch.y - element.y
  const moveChildren = element.kind === 'AISLE' && (dx !== 0 || dy !== 0)
  return {
    ...draft,
    elements: draft.elements.map((candidate) => {
      if (candidate.id === id) return { ...candidate, ...patch }
      if (moveChildren && candidate.aisleId === id) return { ...candidate, x: candidate.x + dx, y: candidate.y + dy }
      return candidate
    }),
  }
}

/**
 * Zamiana miejscami dwóch regałów albo palet: każdy staje środkiem tam, gdzie stał drugi, z jego obrotem, alejką,
 * odcinkiem i kolejnością w obchodzie; wymiary, kody i towar zostają przy elemencie (tak samo liczy serwer).
 */
export function swapPlaces(draft: Draft, firstId: string, secondId: string): Draft {
  const first = draft.elements.find((element) => element.id === firstId)
  const second = draft.elements.find((element) => element.id === secondId)
  if (!first || !second || first.id === second.id) return draft
  const placeAt = (element: MapElementView, other: MapElementView): MapElementView => ({
    ...element,
    x: Math.round(other.x + (other.length - element.length) / 2),
    y: Math.round(other.y + (other.width - element.width) / 2),
    rotation: other.rotation,
    aisleId: other.aisleId,
    segmentId: other.segmentId,
    routeOrder: other.routeOrder,
  })
  return {
    ...draft,
    elements: draft.elements.map((element) =>
      element.id === first.id ? placeAt(first, second) : element.id === second.id ? placeAt(second, first) : element,
    ),
  }
}

/** Kopia zaznaczonego elementu (alejka z zawartością i odcinkami). */
export function copy(draft: Draft, id: string): Clipboard | null {
  const root = draft.elements.find((element) => element.id === id)
  if (!root) return null
  const children = root.kind === 'AISLE' ? draft.elements.filter((element) => element.aisleId === id) : []
  return {
    rootId: id,
    elements: [root, ...children],
    segments: root.kind === 'AISLE' ? draft.segments.filter((segment) => segment.aisleId === id) : [],
  }
}

/**
 * Wklejenie kopii jako kolejny element w rzędzie: regał tuż obok (wzdłuż długości, bez przerwy), paleta i strefa
 * z przerwą 40 cm, alejka obok wzdłuż szerokości z przerwą 40 cm. Kolejne wklejenia idą dalej (`step`). Nazwy
 * dostają następny wolny numer („Alejka 3” → „Alejka 4”, a regały w niej „Regał A3” → „Regał A4”), półki są puste.
 */
export function paste(draft: Draft, clipboard: Clipboard, step: number): { draft: Draft; rootId: string } {
  const root = clipboard.elements.find((element) => element.id === clipboard.rootId)!
  const gap = root.kind === 'RACK' ? 0 : 40
  const along = root.kind === 'AISLE' ? { x: 0, y: root.width + gap } : { x: root.length + gap, y: 0 }
  const offset = rotate({ x: along.x * step, y: along.y * step }, root.rotation)
  const dx = Math.round(offset.x)
  const dy = Math.round(offset.y)

  const taken = new Set(draft.elements.map((element) => element.name))
  const ids = new Map<string, string>()
  clipboard.elements.forEach((element) => ids.set(element.id, crypto.randomUUID()))
  clipboard.segments.forEach((segment) => ids.set(segment.id, crypto.randomUUID()))

  const rootName = nextName(root.name, taken)
  taken.add(rootName)
  const oldNumber = trailingNumber(root.name)
  const newNumber = trailingNumber(rootName)
  const maxRoute = Math.max(0, ...draft.elements.filter((e) => e.kind === 'AISLE').map((e) => e.routeOrder))

  const pasted: MapElementView[] = clipboard.elements.map((element) => {
    const isRoot = element.id === clipboard.rootId
    let name = rootName
    if (!isRoot) {
      // Regał „A3” w alejce 3 dostaje numer nowej alejki, potem pierwszą wolną nazwę.
      const renamed =
        oldNumber !== null && newNumber !== null && element.name.endsWith(String(oldNumber))
          ? element.name.slice(0, -String(oldNumber).length) + newNumber
          : element.name
      name = taken.has(renamed) ? nextName(renamed, taken) : renamed
      taken.add(name)
    }
    const aisleId = isRoot
      ? root.kind === 'AISLE'
        ? null
        : element.aisleId
      : element.aisleId && ids.has(element.aisleId)
        ? ids.get(element.aisleId)!
        : element.aisleId
    return {
      ...element,
      id: ids.get(element.id)!,
      // Kod regału nadaje serwer przy zapisie.
      code: null,
      name,
      x: element.x + dx,
      y: element.y + dy,
      aisleId,
      segmentId:
        element.segmentId && ids.has(element.segmentId)
          ? ids.get(element.segmentId)!
          : isRoot
            ? element.segmentId
            : null,
      routeOrder: isRoot && element.kind === 'AISLE' ? maxRoute + 1 : element.routeOrder,
      shelves: [],
    }
  })
  const segments: AisleSegment[] = clipboard.segments.map((segment) => ({
    ...segment,
    id: ids.get(segment.id)!,
    aisleId: ids.get(segment.aisleId) ?? segment.aisleId,
    name: segment.name.startsWith(root.name) ? rootName + segment.name.slice(root.name.length) : segment.name,
  }))
  let next: Draft = { elements: [...draft.elements, ...pasted], segments: [...draft.segments, ...segments] }
  // Pojedynczy regał wklejony poza swoją alejkę trafia do alejki, w której teraz stoi.
  if (root.kind !== 'AISLE') next = assignAisle(next, ids.get(root.id)!)
  return { draft: next, rootId: ids.get(root.id)! }
}

function trailingNumber(name: string): number | null {
  const match = /(\d+)$/.exec(name)
  return match ? Number(match[1]) : null
}

/** Następna wolna nazwa: „Regał B2” → „Regał B3”, bez numeru „Paleta promo 2”. */
export function nextName(name: string, taken: Set<string>): string {
  const match = /^(.*?)(\d+)$/.exec(name)
  const base = match ? match[1] : `${name} `
  let number = match ? Number(match[2]) + 1 : 2
  while (taken.has(`${base}${number}`)) number++
  return `${base}${number}`
}

/** Regał albo paleta należą do alejki, w której stoi ich środek (poza alejką: bez zmian). */
export function assignAisle(draft: Draft, id: string): Draft {
  const element = draft.elements.find((candidate) => candidate.id === id)
  if (!element || !holdsProducts(element.kind)) return draft
  const point = center(element)
  const aisle = draft.elements.find((candidate) => {
    if (candidate.kind !== 'AISLE') return false
    const c = center(candidate)
    const local = rotate({ x: point.x - c.x, y: point.y - c.y }, -candidate.rotation)
    return Math.abs(local.x) <= candidate.length / 2 && Math.abs(local.y) <= candidate.width / 2
  })
  if (!aisle || aisle.id === element.aisleId) return draft
  const routeOrder =
    Math.max(0, ...draft.elements.filter((candidate) => candidate.aisleId === aisle.id).map((e) => e.routeOrder)) + 1
  return {
    ...draft,
    elements: draft.elements.map((candidate) =>
      candidate.id === id ? { ...candidate, aisleId: aisle.id, segmentId: null, routeOrder } : candidate,
    ),
  }
}

/**
 * Układa regały i palety alejki w jednym rzędzie wzdłuż alejki: wspólna linia (jak pierwszy z lewej), obrót jak
 * alejka i równe przerwy między skrajnymi (`gap` = null) albo stała przerwa od pierwszego (np. 0 = dosunięte).
 * Kolejność obchodu idzie po kolei od początku alejki.
 */
export function arrangeInAisle(draft: Draft, aisleId: string, gap: number | null): Draft {
  const aisle = draft.elements.find((element) => element.id === aisleId)
  if (!aisle) return draft
  const c = center(aisle)
  const children = draft.elements
    .filter((element) => element.aisleId === aisleId && holdsProducts(element.kind))
    .map((element) => {
      const p = center(element)
      return { element, local: rotate({ x: p.x - c.x, y: p.y - c.y }, -aisle.rotation) }
    })
    .sort((a, b) => a.local.x - b.local.x)
  if (children.length === 0) return draft
  const start = children[0].local.x - children[0].element.length / 2
  const last = children[children.length - 1]
  const end = last.local.x + last.element.length / 2
  const total = children.reduce((sum, child) => sum + child.element.length, 0)
  const spacing = gap ?? (children.length > 1 ? Math.max(0, (end - start - total) / (children.length - 1)) : 0)
  // Wspólna linia: tył regałów (górna krawędź w układzie alejki) jak u pierwszego.
  const top = children[0].local.y - children[0].element.width / 2
  const placed = new Map<string, Partial<MapElement>>()
  let cursor = start
  children.forEach((child, index) => {
    const { length, width } = child.element
    const local = { x: cursor + length / 2, y: top + width / 2 }
    const world = rotate(local, aisle.rotation)
    placed.set(child.element.id, {
      x: Math.round(c.x + world.x - length / 2),
      y: Math.round(c.y + world.y - width / 2),
      rotation: aisle.rotation,
      routeOrder: index + 1,
    })
    cursor += length + spacing
  })
  return {
    ...draft,
    elements: draft.elements.map((element) =>
      placed.has(element.id) ? { ...element, ...placed.get(element.id) } : element,
    ),
  }
}
