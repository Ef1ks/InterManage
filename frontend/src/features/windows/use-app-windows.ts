import { useEffect, useRef, useState } from 'react'
import { useLocation, useNavigate, useNavigationType } from 'react-router'

import { pageKey } from '@/components/layout/navigation'
import { useCurrentUser } from '@/features/auth/api'
import { STORE_PARAM, useCurrentStore, useSelectStore } from '@/features/stores/current-store'
import { recordWindowVisit, setActiveWindow } from '@/lib/window-history'
import { switchingWindow } from '@/lib/window-switch'

export const MAX_WINDOWS = 10
/** Karta nieotwierana tak długo zamyka się sama (bieżąca nigdy). */
const EXPIRE_MS = 2 * 60 * 60 * 1000
const CHECK_MS = 60 * 1000
const STORAGE_KEY = 'intermanage.windows'
/** Karty działają od md, tam gdzie widać ich pasek. */
const WIDE_SCREEN = '(min-width: 48rem)'

/**
 * Karta = jedna strona aplikacji (`page` z `pageKey`) z ostatnim adresem, na którym była (filtry, podstrona), i ze
 * swoim sklepem (`storeId`, `null` = jeszcze nieprzypisany, dostanie bieżący).
 */
export type AppWindow = { id: string; page: string; url: string; seenAt: number; storeId: string | null }

export const pathOf = (url: string) => url.split(/[?#]/)[0]

/** Karty i ta, która jest teraz otwarta (po id, bo jedna strona może mieć kilka kart). */
export type WindowsState = { windows: AppWindow[]; activeId: string | null }

/** Karty nieotwierane od 2 godzin wypadają; bieżąca zostaje zawsze. */
function withoutExpired(state: WindowsState, now: number): WindowsState {
  const kept = state.windows.filter((item) => item.id === state.activeId || now - item.seenAt < EXPIRE_MS)
  return kept.length === state.windows.length ? state : { ...state, windows: kept }
}

/**
 * Nowa karta z adresem, wstawiona za kartą `afterId` (bez niej na końcu). Gdy kart jest już najwięcej, nowa zajmuje
 * miejsce karty najdawniej oglądanej (nigdy bieżącej).
 */
function withNewWindow(
  state: WindowsState,
  created: AppWindow,
  { afterId = null, activate }: { afterId?: string | null; activate: boolean },
): WindowsState {
  let windows = state.windows
  if (windows.length >= MAX_WINDOWS) {
    const candidates = windows.filter((item) => item.id !== state.activeId && item.id !== afterId)
    if (candidates.length === 0) return state
    const oldest = candidates.reduce((old, other) => (other.seenAt < old.seenAt ? other : old))
    windows = windows.filter((item) => item !== oldest)
  }
  const index = afterId ? windows.findIndex((item) => item.id === afterId) : -1
  const next =
    index < 0 ? [...windows, created] : [...windows.slice(0, index + 1), created, ...windows.slice(index + 1)]
  return { windows: next, activeId: activate ? created.id : state.activeId }
}

const newWindow = (url: string, now: number, storeId: string | null = null): AppWindow => ({
  id: crypto.randomUUID(),
  page: pageKey(pathOf(url)),
  url,
  seenAt: now,
  storeId,
})

/** Sklep wskazany w adresie (`?w_sklepie=`), np. odnośnik zadania otwarty w nowej karcie. */
function storeInUrl(url: string): string | null {
  const query = url.split('#')[0].split('?')[1]
  return query ? new URLSearchParams(query).get(STORE_PARAM) : null
}

/**
 * Karty po przejściu na adres, jak w przeglądarce:
 * - klik w kartę (`targetId`): adres idzie do tej karty;
 * - „Wstecz” / „Dalej” (`pop`, historia jest wspólna dla kart): przełącza na kartę z tym adresem albo tą stroną;
 * - każde inne przejście (lewy klik w menu, link, przycisk): zostaje w bieżącej karcie. Nową kartę otwiera tylko
 *   środkowy przycisk, „Otwórz w nowej karcie” i „+” (`withNewWindow`).
 */
function visit(
  state: WindowsState,
  url: string,
  now: number,
  options: { targetId?: string | null; pop?: boolean } = {},
): WindowsState {
  // Opuszczana karta liczy swoje 2 godziny od teraz, a nie od wejścia na nią.
  const windows = state.windows.map((item) => (item.id === state.activeId ? { ...item, seenAt: now } : item))
  const page = pageKey(pathOf(url))
  const update = (target: AppWindow): WindowsState => ({
    windows: windows.map((item) => (item.id === target.id ? { ...item, page, url, seenAt: now } : item)),
    activeId: target.id,
  })
  const target = options.targetId ? windows.find((item) => item.id === options.targetId) : undefined
  if (target) return update(target)
  const active = windows.find((item) => item.id === state.activeId)
  if (options.pop) {
    if (active?.url === url) return update(active)
    const exact = windows.find((item) => item.url === url)
    if (exact) return update(exact)
    const samePage = windows
      .filter((item) => item.page === page)
      .reduce<AppWindow | undefined>((best, item) => (!best || item.seenAt > best.seenAt ? item : best), undefined)
    if (samePage) return update(samePage)
  }
  if (active) return update(active)
  return withNewWindow({ ...state, windows }, newWindow(url, now), { activate: true })
}

function load(key: string): AppWindow[] {
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? '[]') as unknown
    if (!Array.isArray(saved)) return []
    return (
      (saved as AppWindow[])
        .filter(
          (item) =>
            typeof item?.id === 'string' &&
            typeof item.url === 'string' &&
            item.url.startsWith('/') &&
            typeof item.seenAt === 'number',
        )
        // Karty zapisane przed sklepem w karcie nie mają `storeId`: dostaną bieżący sklep przy otwarciu.
        .map((item) => ({
          ...item,
          page: pageKey(pathOf(item.url)),
          storeId: typeof item.storeId === 'string' ? item.storeId : null,
        }))
        .slice(0, MAX_WINDOWS)
    )
  } catch {
    return []
  }
}

export function save(key: string, value: unknown) {
  try {
    localStorage.setItem(key, JSON.stringify(value))
  } catch {
    // Bez localStorage karty działają do odświeżenia strony.
  }
}

export const wideScreen = () => window.matchMedia(WIDE_SCREEN).matches

/** Bieżący adres dla odliczania w tle (poza renderem, więc z `window.location`). */
const currentUrl = () => `${window.location.pathname}${window.location.search}`

/**
 * Przejście na kartę w toku: liczy się, gdy aplikacja naprawdę trafi na `url` (strona z niezapisanymi zmianami może je
 * zatrzymać). `closing`: karty zamykane razem z tym przejściem; do tego czasu ich strony zostają.
 */
type PendingOpen = { windowId: string; url: string; closing?: ReadonlySet<string> }

type ControllerState = WindowsState & {
  /** Przejście (wpis historii i adres), które karty już uwzględniają. */
  visited: string
  /** Sklep aplikacji, który karty już uwzględniają. */
  seenStoreId: string | null
  pending: PendingOpen | null
  /** Karta otwarta przy wpisie historii: „Wstecz” / „Dalej” wracają do niej i jej sklepu. Tylko w pamięci strony. */
  history: Record<string, string>
}

export type AppWindowsController = ReturnType<typeof useAppWindows>

/**
 * Karty aplikacji: lista, bieżąca karta i przejścia między nimi. Stan idzie za adresem i sklepem już w trakcie
 * renderowania, a nie w efekcie: strona nowej karty nie może ani na chwilę stanąć w miejscu poprzedniej (jej formularze
 * by przepadły) ani pokazać się w sklepie poprzedniej karty.
 */
export function useAppWindows() {
  const me = useCurrentUser()
  const location = useLocation()
  const navigate = useNavigate()
  const navigationType = useNavigationType()
  const selectStore = useSelectStore()
  const currentStoreId = useCurrentStore()?.id ?? null
  const url = `${location.pathname}${location.search}`
  const visited = `${location.key} ${url}`
  const storageKey = `${STORAGE_KEY}.${me.id}`
  const hasStore = (storeId: string | null) => me.stores.some((store) => store.id === storeId)

  /** Bieżąca karta po przejściu: ma swój sklep, a bez niego (albo bez paska kart, na telefonie) bierze bieżący. */
  const entered = (before: ControllerState, after: WindowsState): ControllerState => ({
    ...before,
    windows: after.windows.map((item) =>
      item.id !== after.activeId || (hasStore(item.storeId) && (before.activeId === item.id || wideScreen()))
        ? item
        : { ...item, storeId: currentStoreId },
    ),
    activeId: after.activeId,
    pending: null,
    history: after.activeId ? { ...before.history, [location.key]: after.activeId } : before.history,
  })
  const withoutClosing = (current: ControllerState, closing?: ReadonlySet<string>): ControllerState =>
    closing ? { ...current, windows: current.windows.filter((item) => !closing.has(item.id)) } : current

  const [saved, setState] = useState<ControllerState>(() => {
    const empty = { activeId: null, visited, seenStoreId: currentStoreId, pending: null, history: {} }
    const start = { ...empty, windows: load(storageKey) }
    return entered(start, visit(start, url, Date.now(), { pop: true }))
  })
  let state = saved
  if (state.visited !== visited) {
    const pop = navigationType === 'POP'
    const pending = state.pending?.url === url ? state.pending : null
    const targetId = pending?.windowId ?? (pop ? (state.history[location.key] ?? null) : null)
    const after = visit(state, url, Date.now(), { targetId, pop })
    state = { ...withoutClosing(entered(state, after), pending?.closing), visited }
  }
  // Sklep zmieniony przełącznikiem albo odnośnikiem z `?w_sklepie=` zapisuje się w bieżącej karcie.
  if (state.seenStoreId !== currentStoreId) {
    const { activeId } = state
    state = {
      ...state,
      seenStoreId: currentStoreId,
      windows: state.windows.map((item) => (item.id === activeId ? { ...item, storeId: currentStoreId } : item)),
    }
  }
  if (state !== saved) setState(state)

  const { windows, activeId } = state
  const activeWindow = windows.find((item) => item.id === activeId) ?? windows[windows.length - 1]

  // Otwarcie karty innego sklepu przełącza na niego całą aplikację (nagłówek, menu).
  const activeStoreId = activeWindow?.storeId ?? null
  useEffect(() => {
    if (activeStoreId && activeStoreId !== currentStoreId) selectStore(activeStoreId)
    // Tylko zmiana karty; zmiana sklepu aplikacji trafia do karty wyżej.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeId, activeStoreId, selectStore])

  // Historia każdej karty osobno (`lib/window-history`): strzałki w aplikacji cofają w bieżącej karcie, a nie we
  // wspólnej historii przeglądarki. Przejście na inną kartę niczego w historii nie zmienia.
  const lastSeen = useRef<{ windowId: string; url: string } | null>(null)
  useEffect(() => {
    if (!activeId) return
    const last = lastSeen.current
    if (last?.windowId === activeId && last.url === url) return
    if (last && last.windowId !== activeId) setActiveWindow(activeId)
    else recordWindowVisit(activeId, last?.url ?? null, url, navigationType)
    lastSeen.current = { windowId: activeId, url }
  }, [activeId, url, navigationType])

  useEffect(() => {
    const timer = window.setInterval(
      () =>
        setState((current) => {
          const kept = withoutExpired(current, Date.now())
          return kept === current ? current : { ...current, windows: kept.windows }
        }),
      CHECK_MS,
    )
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => save(storageKey, windows), [storageKey, windows])

  const setWindows = (update: (current: AppWindow[]) => AppWindow[]) =>
    setState((current) => ({ ...current, windows: update(current.windows) }))

  /** Przejście na kartę; `closing` to karty zamykane razem z nim (zamknięcie bieżącej). */
  const openWindow = (target: AppWindow, closing?: ReadonlySet<string>) => {
    if (target.url === currentUrl()) {
      setState((current) =>
        withoutClosing(entered(current, visit(current, target.url, Date.now(), { targetId: target.id })), closing),
      )
      return
    }
    setState((current) => ({ ...current, pending: { windowId: target.id, url: target.url, closing } }))
    // Przełączenie karty niczego nie gubi, więc strona nie pyta o niezapisane zmiany; zamknięcie karty gubi.
    if (closing) void navigate(target.url)
    else switchingWindow(() => void navigate(target.url))
  }

  /** Sklep nowej karty z linku: wskazany w adresie, a bez niego bieżący. */
  const linkStore = (target: string) => {
    const pointed = storeInUrl(target)
    return hasStore(pointed) ? pointed : currentStoreId
  }

  // Karty otwierane w tle z jednej karty stają kolejno za nią (jak w przeglądarce), nie każda tuż obok.
  const openedFrom = useRef<{ activeId: string | null; lastId: string } | null>(null)

  /** Nowa karta w tle za bieżącą (środkowy przycisk, „Otwórz w nowej karcie”). */
  const openInBackground = (target: string) => {
    const created = newWindow(target, Date.now(), linkStore(target))
    setState((current) => {
      const chain = openedFrom.current
      const afterId =
        chain && chain.activeId === current.activeId && current.windows.some((item) => item.id === chain.lastId)
          ? chain.lastId
          : current.activeId
      openedFrom.current = { activeId: current.activeId, lastId: created.id }
      return { ...current, ...withNewWindow(current, created, { afterId, activate: false }) }
    })
  }

  /** Nowa karta od razu otwarta („+”, „Duplikuj kartę”) w podanym sklepie (`null` = bieżący). */
  const openInNew = (target: string, afterId: string | null, storeId: string | null) => {
    const created = newWindow(target, Date.now(), storeId ?? currentStoreId)
    setState((current) => ({ ...current, ...withNewWindow(current, created, { afterId, activate: false }) }))
    openWindow(created)
  }

  return { windows, activeId, activeWindow, url, currentStoreId, setWindows, openWindow, openInNew, openInBackground }
}
