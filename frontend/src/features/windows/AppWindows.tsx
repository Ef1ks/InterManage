import { createPortal } from 'react-dom'
import { useEffect, useRef, useState } from 'react'
import {
  AppWindowIcon,
  ChevronDownIcon,
  CopyIcon,
  ExternalLinkIcon,
  LayoutDashboardIcon,
  PencilIcon,
  PlusIcon,
  StarIcon,
  StarOffIcon,
  XIcon,
} from 'lucide-react'
import { useLocation, useNavigate, useNavigationType } from 'react-router'
import { toast } from 'sonner'

import { locate, pageKey, useNavGroups } from '@/components/layout/navigation'
import { ContextMenu, ContextMenuContent, ContextMenuTrigger } from '@/components/ui/context-menu'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Input } from '@/components/ui/input'
import { useCurrentUser } from '@/features/auth/api'
import { STORE_PARAM, storeLabel, useCurrentStore, useSelectStore } from '@/features/stores/current-store'
import { cn } from '@/lib/utils'
import { recordWindowVisit, setActiveWindow } from '@/lib/window-history'

const MAX_WINDOWS = 10
/** Karta nieotwierana tak długo zamyka się sama (bieżąca nigdy). */
const EXPIRE_MS = 2 * 60 * 60 * 1000
const CHECK_MS = 60 * 1000
const STORAGE_KEY = 'intermanage.windows'
const FAVORITES_KEY = 'intermanage.favorites'
const MAX_FAVORITES = 20
/** Karty działają od md, tam gdzie widać ich pasek. */
const WIDE_SCREEN = '(min-width: 48rem)'

/**
 * Karta = jedna strona aplikacji (`page` z `pageKey`) z ostatnim adresem, na którym była (filtry, podstrona), i ze
 * swoim sklepem (`storeId`, `null` = jeszcze nieprzypisany, dostanie bieżący).
 */
type AppWindow = { id: string; page: string; url: string; seenAt: number; storeId: string | null }

/** Zakładka w pasku ulubionych: adres z filtrami i nazwa (na start nazwa strony, do zmiany). */
type Favorite = { id: string; url: string; label: string }

/** Menu prawego przycisku na linku w aplikacji: gdzie kliknięto i dokąd prowadzi link. */
type LinkMenu = { x: number; y: number; url: string }

function loadFavorites(key: string): Favorite[] {
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? '[]') as unknown
    if (!Array.isArray(saved)) return []
    return (saved as Favorite[])
      .filter(
        (item) =>
          typeof item?.id === 'string' &&
          typeof item.url === 'string' &&
          item.url.startsWith('/') &&
          typeof item.label === 'string',
      )
      .slice(0, MAX_FAVORITES)
  } catch {
    return []
  }
}

const pathOf = (url: string) => url.split(/[?#]/)[0]

/** Karty i ta, która jest teraz otwarta (po id, bo jedna strona może mieć kilka kart). */
type WindowsState = { windows: AppWindow[]; activeId: string | null }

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
  const { windows } = state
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
  return withNewWindow(state, newWindow(url, now), { activate: true })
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

function save(key: string, value: unknown) {
  try {
    localStorage.setItem(key, JSON.stringify(value))
  } catch {
    // Bez localStorage karty działają do odświeżenia strony.
  }
}

/** Przesuwa element `id` na miejsce elementu `overId` (przeciąganie karty albo ulubionej). */
function moved<T extends { id: string }>(list: T[], id: string, overId: string): T[] {
  const from = list.findIndex((item) => item.id === id)
  const to = list.findIndex((item) => item.id === overId)
  if (from < 0 || to < 0 || from === to) return list
  const next = [...list]
  const [item] = next.splice(from, 1)
  next.splice(to, 0, item)
  return next
}

/**
 * Adres linku w aplikacji pod kursorem (`a[href]` z tej samej strony, bez API, pobierania i `target=_blank`); inne
 * elementy zostają przy zwykłym działaniu przeglądarki. `data-native-context-menu` wyłącza przejęcie.
 */
function appLinkUrl(target: EventTarget | null): string | null {
  if (!(target instanceof Element)) return null
  const anchor = target.closest<HTMLAnchorElement>('a[href]')
  if (!anchor || anchor.target === '_blank' || anchor.hasAttribute('download')) return null
  if (anchor.closest('[data-native-context-menu]')) return null
  const url = new URL(anchor.href, window.location.href)
  if (url.origin !== window.location.origin || url.pathname.startsWith('/api')) return null
  return `${url.pathname}${url.search}`
}

const wideScreen = () => window.matchMedia(WIDE_SCREEN).matches

const MENU_ITEM =
  'flex w-full cursor-pointer items-center gap-1.5 rounded-md px-1.5 py-1 text-left text-sm outline-hidden select-none hover:bg-accent hover:text-accent-foreground focus-visible:bg-accent focus-visible:text-accent-foreground [&_svg]:size-4 [&_svg]:shrink-0'

/**
 * Karty aplikacji w nagłówku (tor jak przełącznik segmentowy), jak w przeglądarce: lewy klik (menu, link, kafelek) zostaje w bieżącej karcie,
 * środkowy przycisk na linku otwiera go w nowej karcie w tle (obok bieżącej, kolejne za nią), a prawy daje menu
 * „Otwórz w nowej karcie” / ulubione. Karta pamięta swój ostatni adres (filtry, otwarty dokument); karty i ulubione
 * przestawia się przeciąganiem. Najwyżej 10 kart: nowa zajmuje miejsce najdawniej oglądanej, a karta nieotwierana
 * od 2 godzin zamyka się sama. Przełączenie to zwykłe przejście na adres karty: strona nie zostaje zamontowana w tle
 * (to kosztowałoby pamięć i zapytania), ale dane z serwera czekają w pamięci zapytań, a przewinięcie przywraca
 * `ScrollRestoration`. Karty są zapamiętane w przeglądarce, osobno dla każdego konta. Każda karta ma swój sklep:
 * otwarcie karty przełącza na niego, a zmiana sklepu zapisuje się w bieżącej karcie.
 */
export function AppWindowsBar({ favoritesSlot }: { favoritesSlot: HTMLElement | null }) {
  const me = useCurrentUser()
  const groups = useNavGroups(me)
  const location = useLocation()
  const navigate = useNavigate()
  const navigationType = useNavigationType()
  const url = `${location.pathname}${location.search}`
  const storageKey = `${STORAGE_KEY}.${me.id}`
  const favoritesKey = `${FAVORITES_KEY}.${me.id}`
  const [state, setState] = useState(() =>
    visit({ windows: load(storageKey), activeId: null }, url, Date.now(), { pop: true }),
  )
  const { windows, activeId } = state
  const setWindows = (update: (current: AppWindow[]) => AppWindow[]) =>
    setState((current) => ({ ...current, windows: update(current.windows) }))
  // Karta klikniętej zakładki: przejście na jej adres ma trafić do niej, a nie do bieżącej.
  const targetRef = useRef<string | null>(null)
  // Karty otwierane w tle z jednej karty stają kolejno za nią (jak w przeglądarce), nie każda tuż obok.
  const openedFrom = useRef<{ activeId: string | null; lastId: string } | null>(null)
  const [favorites, setFavorites] = useState(() => loadFavorites(favoritesKey))
  const [renamingId, setRenamingId] = useState<string | null>(null)
  const [linkMenu, setLinkMenu] = useState<LinkMenu | null>(null)
  const [dragWindowId, setDragWindowId] = useState<string | null>(null)
  const [dragFavoriteId, setDragFavoriteId] = useState<string | null>(null)

  const currentStoreId = useCurrentStore()?.id ?? null
  const selectStore = useSelectStore()
  const storeById = (storeId: string | null) => me.stores.find((store) => store.id === storeId)
  /** Sklep nowej karty z linku: wskazany w adresie, a bez niego bieżący. */
  const linkStore = (target: string) => {
    const pointed = storeInUrl(target)
    return pointed && storeById(pointed) ? pointed : currentStoreId
  }

  // Karta, która była otwarta przy wpisie historii (klucz z react-router): „Wstecz” / „Dalej” wracają do tej karty
  // i jej sklepu, nawet gdy ten sam adres jest otwarty w kilku kartach różnych sklepów. Tylko w pamięci strony.
  const historyWindows = useRef(new Map<string, string>())

  /**
   * Przejście na kartę: jej adres, a efekt niżej wie, która to karta. Sklep karty przełącza się dopiero, gdy adres
   * się zmieni (efekt „sklep karty”), więc strona, która zatrzyma wyjście (niezapisane zmiany), zostaje w swoim sklepie.
   */
  const openWindow = (target: AppWindow) => {
    targetRef.current = target.id
    if (target.url === currentUrl())
      setState((current) => visit(current, target.url, Date.now(), { targetId: target.id }))
    else navigate(target.url)
  }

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
      return withNewWindow(current, created, { afterId, activate: false })
    })
  }

  /** Nowa karta od razu otwarta („+”, „Duplikuj kartę”) w podanym sklepie (`null` = bieżący). */
  const openInNew = (target: string, afterId: string | null, storeId: string | null) => {
    const created = newWindow(target, Date.now(), storeId ?? currentStoreId)
    setState((current) => withNewWindow(current, created, { afterId, activate: true }))
    targetRef.current = created.id
    if (target !== currentUrl()) navigate(target)
  }

  // Każde przejście w aplikacji: patrz `visit`. „Wstecz” / „Dalej” najpierw szukają karty zapamiętanej przy tym wpisie.
  useEffect(() => {
    const pop = navigationType === 'POP'
    const clicked = targetRef.current
    targetRef.current = null
    setState((current) => {
      // Kliknięta karta liczy się tylko, gdy to przejście prowadzi na jej adres. Strona z niezapisanymi zmianami mogła
      // zatrzymać przejście na kartę, a wtedy następny zwykły link nie może trafić do tamtej karty i jej sklepu.
      const target = clicked ? current.windows.find((item) => item.id === clicked && item.url === url) : undefined
      const targetId = target?.id ?? (pop ? (historyWindows.current.get(location.key) ?? null) : null)
      return visit(current, url, Date.now(), { targetId, pop })
    })
  }, [url, navigationType, location.key])

  const activeWindow = windows.find((item) => item.id === activeId) ?? windows[windows.length - 1]

  // Wpis historii należy do karty, która go pokazuje (tylko gdy adres karty to już bieżący adres, nie w trakcie
  // przechodzenia na inną kartę).
  useEffect(() => {
    if (activeWindow && activeWindow.url === url) historyWindows.current.set(location.key, activeWindow.id)
  }, [activeWindow, url, location.key])

  // Historia każdej karty osobno (`lib/window-history`): strzałki w aplikacji cofają w bieżącej karcie, a nie we
  // wspólnej historii przeglądarki. Przejście na inną kartę niczego w historii nie zmienia.
  const lastSeen = useRef<{ windowId: string; url: string } | null>(null)
  useEffect(() => {
    if (!activeWindow || activeWindow.url !== url) return
    const last = lastSeen.current
    if (last?.windowId === activeWindow.id && last.url === url) return
    if (last && last.windowId !== activeWindow.id) setActiveWindow(activeWindow.id)
    else recordWindowVisit(activeWindow.id, last?.url ?? null, url, navigationType)
    lastSeen.current = { windowId: activeWindow.id, url }
  }, [activeWindow, url, navigationType])

  // Sklep karty. Otwarcie innej karty przełącza aplikację na jej sklep; zmiana sklepu (przełącznik, odnośnik z
  // `?w_sklepie=`) w otwartej karcie zapisuje się w tej karcie. Działa dopiero, gdy adres karty jest już bieżącym
  // adresem, więc zatrzymane wyjście ze strony (niezapisane zmiany) niczego nie przełącza. Bez paska kart (telefon)
  // sklep jest jeden dla wszystkich kart: karta przejmuje bieżący sklep.
  const storeSync = useRef<{ windowId: string | null }>({ windowId: null })
  useEffect(() => {
    if (!activeWindow || !currentStoreId || activeWindow.url !== url) return
    const activated = storeSync.current.windowId !== activeWindow.id
    storeSync.current = { windowId: activeWindow.id }
    if (activeWindow.storeId === currentStoreId) return
    const own = activeWindow.storeId
    if (activated && own && wideScreen() && me.stores.some((store) => store.id === own)) {
      selectStore(own)
      return
    }
    setState((current) => ({
      ...current,
      windows: current.windows.map((item) =>
        item.id === activeWindow.id ? { ...item, storeId: currentStoreId } : item,
      ),
    }))
  }, [activeWindow, currentStoreId, url, me.stores, selectStore])

  useEffect(() => {
    const timer = window.setInterval(() => setState((current) => withoutExpired(current, Date.now())), CHECK_MS)
    return () => window.clearInterval(timer)
  }, [])

  useEffect(() => save(storageKey, windows), [storageKey, windows])
  useEffect(() => save(favoritesKey, favorites), [favoritesKey, favorites])

  // Linki w całej aplikacji: środkowy przycisk = nowa karta w tle, prawy = menu kart. Lewy zostaje bez zmian.
  const openInBackgroundRef = useRef(openInBackground)
  useEffect(() => {
    openInBackgroundRef.current = openInBackground
  })
  useEffect(() => {
    // Wciśnięcie środkowego przycisku na linku: bez przewijania kółkiem przeglądarki.
    const onMouseDown = (event: MouseEvent) => {
      if (event.button === 1 && wideScreen() && appLinkUrl(event.target)) event.preventDefault()
    }
    const onAuxClick = (event: MouseEvent) => {
      if (event.button !== 1 || !wideScreen()) return
      const target = appLinkUrl(event.target)
      if (!target) return
      event.preventDefault()
      event.stopPropagation()
      openInBackgroundRef.current(target)
    }
    const onContextMenu = (event: MouseEvent) => {
      if (!wideScreen()) return
      const target = appLinkUrl(event.target)
      if (!target) return
      event.preventDefault()
      setLinkMenu({ x: event.clientX, y: event.clientY, url: target })
    }
    document.addEventListener('mousedown', onMouseDown, true)
    document.addEventListener('auxclick', onAuxClick, true)
    document.addEventListener('contextmenu', onContextMenu, true)
    return () => {
      document.removeEventListener('mousedown', onMouseDown, true)
      document.removeEventListener('auxclick', onAuxClick, true)
      document.removeEventListener('contextmenu', onContextMenu, true)
    }
  }, [])

  const describe = (windowUrl: string) => {
    const pathname = pathOf(windowUrl)
    if (pathname === '/') return { label: 'Pulpit', icon: LayoutDashboardIcon }
    const located = locate(groups, pathname)
    if (located?.item) return { label: located.item.label, icon: located.item.icon }
    if (located) return { label: located.group.label, icon: located.group.icon }
    return { label: 'Strona aplikacji', icon: AppWindowIcon }
  }

  /** Zamyka podane karty (jedna zawsze zostaje), z jednym „Przywróć” dla wszystkich. */
  const closeMany = (targets: AppWindow[]) => {
    const ids = new Set(targets.map((item) => item.id))
    const rest = windows.filter((item) => !ids.has(item.id))
    if (targets.length === 0 || rest.length === 0) return
    const before = windows
    setWindows(() => rest)
    // Jak w przeglądarce: po zamknięciu bieżącej karty otwiera się sąsiednia po prawej, a bez niej po lewej.
    const activeIndex = windows.findIndex((item) => item.id === activeId)
    if (targets.some((item) => item.id === activeId)) {
      const next = windows.slice(activeIndex + 1).find((item) => !ids.has(item.id)) ?? rest[rest.length - 1]
      openWindow(next)
    }
    toast(
      targets.length === 1
        ? `Zamknięto kartę: ${describe(targets[0].url).label}`
        : `Zamknięto karty: ${targets.length}`,
      {
        action: {
          label: 'Przywróć',
          onClick: () =>
            setWindows((current) => {
              // Zamknięte wracają na swoje miejsca, o ile w międzyczasie nie otwarto tych adresów od nowa.
              const back = before.filter((item) => ids.has(item.id) && !current.some((other) => other.url === item.url))
              const merged = before.filter((item) => back.includes(item) || current.some((c) => c.id === item.id))
              const added = current.filter((item) => !before.some((b) => b.id === item.id))
              return [...merged.map((item) => current.find((c) => c.id === item.id) ?? item), ...added].slice(
                0,
                MAX_WINDOWS,
              )
            }),
        },
      },
    )
  }
  const close = (target: AppWindow) => closeMany([target])

  /** Pozycje zamykania liczone od wskazanej karty (menu prawego przycisku i strzałka na końcu paska). */
  const closeItems = (target: AppWindow) => {
    const index = windows.findIndex((item) => item.id === target.id)
    const others = windows.filter((item) => item.id !== target.id)
    const toRight = windows.slice(index + 1)
    const toLeft = windows.slice(0, Math.max(index, 0))
    return (
      <>
        <DropdownMenuItem disabled={others.length === 0} onClick={() => closeMany(others)}>
          Zamknij pozostałe karty ({others.length})
        </DropdownMenuItem>
        <DropdownMenuItem disabled={toRight.length === 0} onClick={() => closeMany(toRight)}>
          Zamknij karty po prawej ({toRight.length})
        </DropdownMenuItem>
        <DropdownMenuItem disabled={toLeft.length === 0} onClick={() => closeMany(toLeft)}>
          Zamknij karty po lewej ({toLeft.length})
        </DropdownMenuItem>
      </>
    )
  }

  const favoriteOf = (windowUrl: string) => favorites.find((item) => item.url === windowUrl)

  const addFavorite = (windowUrl: string) => {
    if (favoriteOf(windowUrl)) return
    if (favorites.length >= MAX_FAVORITES) {
      toast.error(`Najwyżej ${MAX_FAVORITES} ulubionych: usuń któreś, żeby dodać nowe`)
      return
    }
    const label = describe(windowUrl).label
    setFavorites((current) => [...current, { id: crypto.randomUUID(), url: windowUrl, label }])
    toast.success(`Dodano do ulubionych: ${label}`)
  }

  const removeFavorite = (target: Favorite) => {
    const index = favorites.findIndex((item) => item.id === target.id)
    setFavorites((current) => current.filter((item) => item.id !== target.id))
    toast(`Usunięto z ulubionych: ${target.label}`, {
      action: {
        label: 'Przywróć',
        onClick: () =>
          setFavorites((current) => {
            if (current.some((item) => item.id === target.id || item.url === target.url)) return current
            const next = [...current]
            next.splice(Math.min(index, next.length), 0, target)
            return next.slice(0, MAX_FAVORITES)
          }),
      },
    })
  }

  const renameFavorite = (target: Favorite, text: string) => {
    setRenamingId(null)
    const label = text.trim().slice(0, 40)
    if (label === '' || label === target.label) return
    setFavorites((current) => current.map((item) => (item.id === target.id ? { ...item, label } : item)))
  }

  // Aktywna karta zawsze w widoku, gdyby pasek mimo zwężania kart się nie zmieścił.
  const tabsRef = useRef<HTMLElement>(null)
  useEffect(() => {
    tabsRef.current?.querySelector('[aria-current="page"]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }, [activeWindow?.id, windows.length])

  return (
    <>
      {/* Ulubione to osobny rząd pod nagłówkiem (miejsce daje AppLayout), karty siedzą w samym nagłówku. */}
      {favorites.length > 0 &&
        favoritesSlot &&
        createPortal(
          <nav
            data-favorites-bar=""
            aria-label="Ulubione"
            className="hidden h-8 items-center gap-1 overflow-x-auto px-4 [scrollbar-width:none] md:flex md:px-5 [&::-webkit-scrollbar]:hidden"
          >
            <StarIcon aria-hidden className="mr-1 size-3.5 shrink-0 fill-amber-400 text-amber-500" />
            {favorites.map((item) => {
              const { icon: Icon } = describe(item.url)
              const current = item.url === url
              if (renamingId === item.id) {
                return (
                  <Input
                    key={item.id}
                    autoFocus
                    defaultValue={item.label}
                    maxLength={40}
                    aria-label="Nazwa ulubionej"
                    onFocus={(event) => event.target.select()}
                    onBlur={(event) => renameFavorite(item, event.target.value)}
                    onKeyDown={(event) => {
                      if (event.key === 'Enter') renameFavorite(item, event.currentTarget.value)
                      if (event.key === 'Escape') setRenamingId(null)
                    }}
                    className="h-6 w-44 shrink-0 px-2 text-xs"
                  />
                )
              }
              return (
                <ContextMenu key={item.id}>
                  <ContextMenuTrigger
                    render={
                      <button
                        type="button"
                        title={`${item.label} (środkowy przycisk: nowa karta, prawy: więcej, przeciągnij, żeby przestawić)`}
                        aria-current={current ? 'page' : undefined}
                        draggable
                        onDragStart={(event) => {
                          event.dataTransfer.effectAllowed = 'move'
                          event.dataTransfer.setData('text/plain', item.url)
                          setDragFavoriteId(item.id)
                        }}
                        onDragOver={(event) => {
                          if (!dragFavoriteId) return
                          event.preventDefault()
                          if (dragFavoriteId !== item.id) setFavorites((list) => moved(list, dragFavoriteId, item.id))
                        }}
                        onDrop={(event) => event.preventDefault()}
                        onDragEnd={() => setDragFavoriteId(null)}
                        onClick={() => {
                          if (!current) navigate(item.url)
                        }}
                        // Środkowy przycisk otwiera ulubioną w nowej karcie, jak zakładka w przeglądarce.
                        onMouseDown={(event) => {
                          if (event.button === 1) event.preventDefault()
                        }}
                        onAuxClick={(event) => {
                          if (event.button === 1) {
                            event.preventDefault()
                            openInBackground(item.url)
                          }
                        }}
                        className={cn(
                          'flex h-6 max-w-48 min-w-0 shrink-0 items-center gap-1.5 rounded-md px-2 text-xs text-foreground/80 transition-colors duration-150 hover:bg-muted hover:text-foreground',
                          current && 'bg-muted font-medium text-foreground',
                          dragFavoriteId === item.id && 'opacity-50',
                        )}
                      />
                    }
                  >
                    <Icon className="size-3.5 shrink-0 text-muted-foreground" />
                    <span className="truncate">{item.label}</span>
                  </ContextMenuTrigger>
                  <ContextMenuContent className="w-56">
                    <DropdownMenuItem onClick={() => openInBackground(item.url)}>
                      <ExternalLinkIcon />
                      Otwórz w nowej karcie
                    </DropdownMenuItem>
                    <DropdownMenuSeparator />
                    <DropdownMenuItem onClick={() => setRenamingId(item.id)}>
                      <PencilIcon />
                      Zmień nazwę
                    </DropdownMenuItem>
                    <DropdownMenuItem onClick={() => removeFavorite(item)}>
                      <StarOffIcon />
                      Usuń z ulubionych
                    </DropdownMenuItem>
                  </ContextMenuContent>
                </ContextMenu>
              )
            })}
          </nav>,
          favoritesSlot,
        )}
      {/* Tor kart jak przełącznik segmentowy: szare tło, aktywna karta uniesiona na białym polu. */}
      <nav
        ref={tabsRef}
        aria-label="Karty"
        className="hidden h-10 w-fit max-w-full min-w-0 items-center gap-0.5 overflow-x-auto rounded-full bg-muted p-1 ring-1 ring-border/70 [scrollbar-width:none] md:flex [&::-webkit-scrollbar]:hidden"
      >
        {windows.map((item) => {
          const active = item.id === activeWindow?.id
          const { label, icon: Icon } = describe(item.url)
          const favorite = favoriteOf(item.url)
          // Numer sklepu karty tylko przy kilku sklepach: inaczej dwie karty tej samej strony w różnych sklepach wyglądałyby tak samo.
          const windowStore = me.stores.length > 1 ? storeById(item.storeId ?? currentStoreId) : undefined
          return (
            <ContextMenu key={item.id}>
              <ContextMenuTrigger
                render={
                  <div
                    draggable
                    onDragStart={(event) => {
                      event.dataTransfer.effectAllowed = 'move'
                      event.dataTransfer.setData('text/plain', item.url)
                      setDragWindowId(item.id)
                    }}
                    onDragOver={(event) => {
                      if (!dragWindowId) return
                      event.preventDefault()
                      if (dragWindowId !== item.id) setWindows((list) => moved(list, dragWindowId, item.id))
                    }}
                    onDrop={(event) => event.preventDefault()}
                    onDragEnd={() => setDragWindowId(null)}
                    className={cn(
                      // Wszystkie karty tej samej szerokości; przy wielu kartach zwężają się jak w Chrome: długa
                      // nazwa się skraca, a wąska karta (kontener `window`) pokazuje samą ikonę.
                      '@container/window group/window relative flex h-8 w-44 shrink items-center rounded-full text-sm transition-[background-color,color,box-shadow] duration-150',
                      active ? 'min-w-16' : 'min-w-10',
                      active
                        ? 'bg-card font-medium text-foreground shadow-[0_1px_2px_rgb(0_0_0/0.08),0_2px_8px_-2px_rgb(0_0_0/0.10)] dark:bg-[color-mix(in_oklch,var(--muted),white_10%)]'
                        : 'text-muted-foreground hover:bg-card/60 hover:text-foreground dark:hover:bg-card/50',
                      dragWindowId === item.id && 'opacity-60',
                    )}
                  />
                }
              >
                <button
                  type="button"
                  aria-current={active ? 'page' : undefined}
                  title={`${label}${windowStore ? ` · ${storeLabel(windowStore)}` : ''} (prawy przycisk: więcej, przeciągnij, żeby przestawić)`}
                  onClick={() => {
                    if (!active) openWindow(item)
                  }}
                  // Środkowy przycisk myszy zamyka kartę, jak w przeglądarce.
                  onMouseDown={(event) => {
                    if (event.button === 1) event.preventDefault()
                  }}
                  onAuxClick={(event) => {
                    if (event.button === 1) {
                      event.preventDefault()
                      close(item)
                    }
                  }}
                  className="flex h-full min-w-0 flex-1 items-center gap-1.5 py-1 pr-1 pl-3 @max-[5.5rem]/window:justify-center @max-[5.5rem]/window:px-0"
                >
                  <Icon className={cn('size-4 shrink-0', active && 'text-brand')} />
                  <span className="truncate @max-[5.5rem]/window:hidden">{label}</span>
                  {windowStore && (
                    <span
                      aria-label={`sklep ${windowStore.number}`}
                      className="shrink-0 rounded-full bg-muted-foreground/12 px-1.5 text-[0.6875rem] leading-4 font-medium text-muted-foreground tabular-nums @max-[8rem]/window:hidden"
                    >
                      {windowStore.number}
                    </span>
                  )}
                  {favorite && (
                    <StarIcon
                      aria-label="w ulubionych"
                      className="size-3 shrink-0 fill-amber-400 text-amber-500 @max-[5.5rem]/window:hidden"
                    />
                  )}
                </button>
                {windows.length > 1 && (
                  <button
                    type="button"
                    aria-label={`Zamknij kartę: ${label}`}
                    title="Zamknij kartę"
                    onClick={() => close(item)}
                    className={cn(
                      'mr-1.5 grid size-5 shrink-0 place-items-center rounded-full text-muted-foreground hover:bg-muted-foreground/15 hover:text-foreground',
                      !active &&
                        'opacity-0 group-hover/window:opacity-100 focus-visible:opacity-100 @max-[5.5rem]/window:hidden',
                    )}
                  >
                    <XIcon className="size-3.5" />
                  </button>
                )}
              </ContextMenuTrigger>
              <ContextMenuContent className="w-64">
                <DropdownMenuItem onClick={() => openInNew('/', item.id, item.storeId)}>
                  <PlusIcon />
                  Nowa karta po prawej
                </DropdownMenuItem>
                <DropdownMenuItem onClick={() => openInNew(item.url, item.id, item.storeId)}>
                  <CopyIcon />
                  Duplikuj kartę
                </DropdownMenuItem>
                <DropdownMenuSeparator />
                {favorite ? (
                  <DropdownMenuItem onClick={() => removeFavorite(favorite)}>
                    <StarOffIcon />
                    Usuń z ulubionych
                  </DropdownMenuItem>
                ) : (
                  <DropdownMenuItem onClick={() => addFavorite(item.url)}>
                    <StarIcon />
                    Dodaj do ulubionych
                  </DropdownMenuItem>
                )}
                <DropdownMenuSeparator />
                <DropdownMenuItem disabled={windows.length < 2} onClick={() => close(item)}>
                  <XIcon />
                  Zamknij kartę
                </DropdownMenuItem>
                {closeItems(item)}
              </ContextMenuContent>
            </ContextMenu>
          )
        })}
        <button
          type="button"
          aria-label="Nowa karta"
          title="Nowa karta (Pulpit)"
          onClick={() => openInNew('/', windows[windows.length - 1]?.id ?? null, null)}
          className="grid size-8 shrink-0 place-items-center rounded-full text-muted-foreground transition-colors duration-150 hover:bg-card/60 hover:text-foreground"
        >
          <PlusIcon className="size-4" />
        </button>
        {windows.length > 1 && activeWindow && (
          <DropdownMenu>
            <DropdownMenuTrigger
              render={
                <button
                  type="button"
                  aria-label="Zamknij kilka kart"
                  title="Zamknij kilka kart"
                  className="grid size-8 shrink-0 place-items-center rounded-full text-muted-foreground transition-colors duration-150 hover:bg-card/60 hover:text-foreground"
                />
              }
            >
              <ChevronDownIcon className="size-4" />
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-64">
              {closeItems(activeWindow)}
            </DropdownMenuContent>
          </DropdownMenu>
        )}
      </nav>
      {linkMenu && (
        <LinkContextMenu
          menu={linkMenu}
          favorite={!!favoriteOf(linkMenu.url)}
          onClose={() => setLinkMenu(null)}
          onOpenNew={() => openInBackground(linkMenu.url)}
          onOpenHere={() => navigate(linkMenu.url)}
          onFavorite={() => {
            const existing = favoriteOf(linkMenu.url)
            if (existing) removeFavorite(existing)
            else addFavorite(linkMenu.url)
          }}
        />
      )}
    </>
  )
}

/**
 * Menu prawego przycisku na linku w aplikacji (menu boczne, zakładki kategorii, kafelki, linki w tabelach). Stoi przy
 * kursorze, nie wychodzi za okno; zamyka je klik obok, Esc, przewinięcie i zmiana rozmiaru okna.
 */
function LinkContextMenu({
  menu,
  favorite,
  onClose,
  onOpenNew,
  onOpenHere,
  onFavorite,
}: {
  menu: LinkMenu
  favorite: boolean
  onClose: () => void
  onOpenNew: () => void
  onOpenHere: () => void
  onFavorite: () => void
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [position, setPosition] = useState({ left: menu.x, top: menu.y })

  useEffect(() => {
    const element = ref.current
    if (!element) return
    const { width, height } = element.getBoundingClientRect()
    setPosition({
      left: Math.max(8, Math.min(menu.x, window.innerWidth - width - 8)),
      top: Math.max(8, Math.min(menu.y, window.innerHeight - height - 8)),
    })
    element.querySelector<HTMLButtonElement>('button')?.focus()
  }, [menu.x, menu.y])

  useEffect(() => {
    const onPointerDown = (event: PointerEvent) => {
      if (!ref.current?.contains(event.target as Node)) onClose()
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault()
        const items = [...(ref.current?.querySelectorAll<HTMLButtonElement>('button') ?? [])]
        const index = items.indexOf(document.activeElement as HTMLButtonElement)
        const next = (index + (event.key === 'ArrowDown' ? 1 : items.length - 1)) % items.length
        items[next]?.focus()
      }
    }
    window.addEventListener('pointerdown', onPointerDown, true)
    window.addEventListener('keydown', onKeyDown, true)
    window.addEventListener('scroll', onClose, true)
    window.addEventListener('resize', onClose)
    window.addEventListener('blur', onClose)
    return () => {
      window.removeEventListener('pointerdown', onPointerDown, true)
      window.removeEventListener('keydown', onKeyDown, true)
      window.removeEventListener('scroll', onClose, true)
      window.removeEventListener('resize', onClose)
      window.removeEventListener('blur', onClose)
    }
  }, [onClose])

  const run = (action: () => void) => () => {
    onClose()
    action()
  }

  return (
    <div
      ref={ref}
      role="menu"
      aria-label="Link"
      style={position}
      onContextMenu={(event) => event.preventDefault()}
      className="fixed z-50 w-56 rounded-xl glass-float p-1 text-popover-foreground animate-in duration-100 fade-in-0 zoom-in-95"
    >
      <button type="button" role="menuitem" className={MENU_ITEM} onClick={run(onOpenNew)}>
        <ExternalLinkIcon />
        Otwórz w nowej karcie
      </button>
      <button type="button" role="menuitem" className={MENU_ITEM} onClick={run(onOpenHere)}>
        <AppWindowIcon />
        Otwórz w tej karcie
      </button>
      <div role="separator" className="-mx-1 my-1 h-px bg-border" />
      <button type="button" role="menuitem" className={MENU_ITEM} onClick={run(onFavorite)}>
        {favorite ? <StarOffIcon /> : <StarIcon />}
        {favorite ? 'Usuń z ulubionych' : 'Dodaj do ulubionych'}
      </button>
    </div>
  )
}

/** Bieżący adres dla odliczania w tle (poza renderem, więc z `window.location`). */
const currentUrl = () => `${window.location.pathname}${window.location.search}`
