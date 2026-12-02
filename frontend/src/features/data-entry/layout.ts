import { COLUMNS, type ColumnKey } from './grid-values'

/**
 * Układ paska i tabeli Wprowadzania danych zapisany dla konta (`/api/auth/layouts/data-entry`): położenie i rozmiar
 * każdego przycisku paska na siatce oraz szerokości kolumn tabeli. Budowę zna tylko front, więc odczyt pomija
 * nieznane pola, a brakujące przyciski (np. nowe w kolejnej wersji) stawia w wolnym miejscu.
 */
export const LAYOUT_KEY = 'data-entry'

/** Kolumny siatki paska: pozycja i szerokość przycisku to ich liczba, więc układ rośnie z szerokością ekranu. */
export const TOOLBAR_COLUMNS = 60
/** Wysokość rzędu paska (h-9, wysokość zwykłego przycisku); kafelki zajmują dwa rzędy. */
export const TOOLBAR_ROW = '2.25rem'
/** Najwięcej rzędów zajmowanych przez jeden przycisk. */
export const MAX_ITEM_ROWS = 4
/** Najwięcej rzędów paska (żeby przeciągnięty w dół przycisk nie zrobił wysokiego paska). */
export const MAX_TOOLBAR_ROWS = 8

export const TOOLBAR_ITEMS = [
  'supplier',
  'load',
  'make',
  'save',
  'clear',
  'list',
  'selectAll',
  'flipSign',
  'deleteRows',
  'codes24',
  'ai',
  'agreed',
  'invoiceFiles',
  'suggestedPrices',
  'split',
  'quantity',
  'duplicates',
  'lowMargin',
  'deposit',
  'showAll',
  'undo',
  'redo',
] as const

export type ToolbarItemId = (typeof TOOLBAR_ITEMS)[number]

/** Położenie przycisku na siatce paska (od 0, w kolumnach i rzędach). */
export type Placement = { x: number; y: number; w: number; h: number }
export type ToolbarLayout = Record<ToolbarItemId, Placement>
export type ColumnWidths = Partial<Record<ColumnKey, number>>
export type DataEntryLayout = { toolbar: ToolbarLayout; columns: ColumnWidths }

/** Nazwy przycisków w trybie edycji (także tych, których teraz nie widać, np. ostrzeżeń tabeli). */
export const TOOLBAR_LABELS: Record<ToolbarItemId, string> = {
  supplier: 'Nr dostawcy',
  load: 'Wczytaj',
  make: 'Wytwórz',
  save: 'Zapisz',
  clear: 'Wyczyść',
  list: 'Lista towarów',
  selectAll: 'Zaznacz wszystkie',
  flipSign: 'Zmień znak',
  deleteRows: 'Usuń wiersze',
  codes24: 'Kody 24',
  ai: 'Uzupełnij (AI)',
  agreed: 'Zatwierdź zgodne',
  invoiceFiles: 'Druk faktury',
  suggestedPrices: 'Ceny sugerowane',
  split: 'Podziel ilość',
  quantity: 'Ilość: 0 / 1',
  duplicates: 'Ten sam EAN',
  lowMargin: 'Za mała marża',
  deposit: 'Brakująca kaucja',
  showAll: 'Pokaż wszystkie',
  undo: 'Cofnij',
  redo: 'Ponów',
}

/** Układ domyślny, jak pasek przed edycją: kafelki na dwa rzędy, ostrzeżenia tabeli w trzecim (gdy są). */
export const DEFAULT_TOOLBAR: ToolbarLayout = {
  supplier: { x: 0, y: 0, w: 5, h: 2 },
  load: { x: 5, y: 0, w: 5, h: 2 },
  make: { x: 10, y: 0, w: 5, h: 2 },
  save: { x: 15, y: 0, w: 5, h: 2 },
  clear: { x: 20, y: 0, w: 4, h: 2 },
  list: { x: 24, y: 0, w: 3, h: 1 },
  selectAll: { x: 24, y: 1, w: 1, h: 1 },
  flipSign: { x: 25, y: 1, w: 1, h: 1 },
  deleteRows: { x: 26, y: 1, w: 1, h: 1 },
  codes24: { x: 27, y: 0, w: 5, h: 1 },
  ai: { x: 32, y: 0, w: 8, h: 1 },
  agreed: { x: 40, y: 0, w: 6, h: 1 },
  invoiceFiles: { x: 46, y: 0, w: 8, h: 1 },
  suggestedPrices: { x: 27, y: 1, w: 9, h: 1 },
  split: { x: 36, y: 1, w: 6, h: 1 },
  quantity: { x: 42, y: 1, w: 6, h: 1 },
  duplicates: { x: 48, y: 1, w: 7, h: 1 },
  lowMargin: { x: 27, y: 2, w: 8, h: 1 },
  deposit: { x: 35, y: 2, w: 9, h: 1 },
  showAll: { x: 44, y: 2, w: 8, h: 1 },
  undo: { x: 58, y: 0, w: 2, h: 1 },
  redo: { x: 58, y: 1, w: 2, h: 1 },
}

export const DEFAULT_LAYOUT: DataEntryLayout = { toolbar: DEFAULT_TOOLBAR, columns: {} }

/** Szerokość kolumny tabeli w em: najmniej 2, najwięcej 60. */
export const MIN_COLUMN_EM = 2
export const MAX_COLUMN_EM = 60

export const overlaps = (a: Placement, b: Placement) =>
  a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h

const isInt = (value: unknown): value is number => typeof value === 'number' && Number.isInteger(value)

function validPlacement(value: unknown): Placement | null {
  if (!value || typeof value !== 'object') return null
  const { x, y, w, h } = value as Record<string, unknown>
  if (!isInt(x) || !isInt(y) || !isInt(w) || !isInt(h)) return null
  if (w < 1 || h < 1 || h > MAX_ITEM_ROWS || x < 0 || y < 0 || x + w > TOOLBAR_COLUMNS) return null
  if (y + h > MAX_TOOLBAR_ROWS) return null
  return { x, y, w, h }
}

/** Pierwsze wolne miejsce na przycisk tej wielkości: rząd po rzędzie od góry, od lewej. */
export function freeSpot(placed: Placement[], w: number, h: number): Placement {
  const width = Math.min(w, TOOLBAR_COLUMNS)
  for (let y = 0; y + h <= MAX_TOOLBAR_ROWS; y++) {
    for (let x = 0; x + width <= TOOLBAR_COLUMNS; x++) {
      const spot = { x, y, w: width, h }
      if (!placed.some((other) => overlaps(other, spot))) return spot
    }
  }
  const bottom = Math.max(0, ...placed.map((p) => p.y + p.h))
  return { x: 0, y: bottom, w: width, h }
}

/**
 * Układ z zapisu: zły albo brakujący przycisk dostaje miejsce z układu domyślnego, a gdy jest ono zajęte, pierwsze wolne.
 * Nakładające się przyciski (np. ręcznie poprawiony zapis) też są rozsuwane, więc pasek zawsze da się kliknąć.
 */
export function parseLayout(raw: string | null): DataEntryLayout {
  if (!raw) return DEFAULT_LAYOUT
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    return DEFAULT_LAYOUT
  }
  if (!parsed || typeof parsed !== 'object') return DEFAULT_LAYOUT
  const { toolbar, columns } = parsed as { toolbar?: Record<string, unknown>; columns?: Record<string, unknown> }
  return { toolbar: normalizeToolbar(toolbar ?? {}), columns: normalizeColumns(columns ?? {}) }
}

function normalizeToolbar(saved: Record<string, unknown>): ToolbarLayout {
  const placed: Placement[] = []
  const result = {} as ToolbarLayout
  // Najpierw zapisane, potem brakujące: nowy przycisk nie wypycha tych, które ktoś ustawił.
  const fromSave = TOOLBAR_ITEMS.filter((id) => validPlacement(saved[id]))
  const missing = TOOLBAR_ITEMS.filter((id) => !validPlacement(saved[id]))
  for (const id of fromSave) {
    const placement = validPlacement(saved[id])!
    result[id] = placed.some((other) => overlaps(other, placement))
      ? freeSpot(placed, placement.w, placement.h)
      : placement
    placed.push(result[id])
  }
  for (const id of missing) {
    const fallback = DEFAULT_TOOLBAR[id]
    result[id] = placed.some((other) => overlaps(other, fallback)) ? freeSpot(placed, fallback.w, fallback.h) : fallback
    placed.push(result[id])
  }
  return result
}

function normalizeColumns(saved: Record<string, unknown>): ColumnWidths {
  const widths: ColumnWidths = {}
  for (const column of COLUMNS) {
    const value = saved[column.key]
    if (typeof value === 'number' && Number.isFinite(value))
      widths[column.key] = Math.round(Math.min(MAX_COLUMN_EM, Math.max(MIN_COLUMN_EM, value)) * 4) / 4
  }
  return widths
}

/** Zapis układu; układ równy domyślnemu to null (konto wraca do domyślnego i dostaje jego przyszłe zmiany). */
export function serializeLayout(layout: DataEntryLayout): string | null {
  const sameToolbar = TOOLBAR_ITEMS.every((id) => {
    const a = layout.toolbar[id]
    const b = DEFAULT_TOOLBAR[id]
    return a.x === b.x && a.y === b.y && a.w === b.w && a.h === b.h
  })
  const columns = Object.fromEntries(
    Object.entries(layout.columns).filter(
      ([key, width]) => COLUMNS.find((column) => column.key === key)?.width !== width,
    ),
  )
  if (sameToolbar && Object.keys(columns).length === 0) return null
  return JSON.stringify({ version: 1, toolbar: sameToolbar ? undefined : layout.toolbar, columns })
}
