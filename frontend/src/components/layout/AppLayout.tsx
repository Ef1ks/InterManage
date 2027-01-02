import { Fragment, useEffect, useRef, useState, type CSSProperties } from 'react'
import {
  ArrowLeftIcon,
  KeyRoundIcon,
  LayoutDashboardIcon,
  LockKeyholeIcon,
  LogOutIcon,
  MenuIcon,
  MonitorIcon,
  MoonIcon,
  SearchIcon,
  SunIcon,
  UsersRoundIcon,
} from 'lucide-react'
import { Link, ScrollRestoration, useLocation, useNavigate } from 'react-router'
import { toast } from 'sonner'

import { BrandMark } from '@/components/BrandMark'
import { LoginIntro } from '@/components/LoginIntro'
import { AppBackground } from '@/components/layout/AppBackground'
import { groupTarget, locate, useNavGroups, usePageNames } from '@/components/layout/navigation'
import { PageNamesContext } from '@/components/page-names'
import { Screensaver } from '@/components/layout/Screensaver'
import { Button } from '@/components/ui/button'
import { UserAvatar } from '@/components/UserAvatar'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuSeparator,
  DropdownMenuShortcut,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { SwitchAccountDialog } from '@/features/auth/AccountSwitcher'
import { useCan, useCurrentUser, useLogout } from '@/features/auth/api'
import { useIdleLock } from '@/features/auth/use-idle-lock'
import { LOCK_KEY, useLockScreen, useLockShortcut } from '@/features/auth/use-lock-screen'
import { useWorkdayLock } from '@/features/auth/use-workday-lock'
import { usePriceControlWatcher } from '@/features/data-entry/price-control-watch'
import { FileQueueBanner } from '@/features/file-queue/FileQueueBanner'
import { AgentActivity } from '@/features/agent-macros/AgentActivity'
import { AgentStatusDot } from '@/features/store-agent/AgentStatusDot'
import { useLiveEvents } from '@/features/store-agent/use-live-events'
import { usePresenceHeartbeat } from '@/features/chat/use-presence'
import { useChatUnread } from '@/features/chat/api'
import { ChatHeaderButton } from '@/features/chat/ChatHeaderButton'
import { ChatDock } from '@/features/chat/ChatDock'
import { dockReserved, useChatDockLayout } from '@/features/chat/dock'
import { useChatNotifications, useFaviconBadge } from '@/features/chat/notifications'
import { usePriceFileWatcher } from '@/features/data-entry/price-files'
import { useRememberModule } from '@/features/dashboard/recent-modules'
import { DownloadUpdatesBanner } from '@/features/downloads/DownloadUpdatesBanner'
import { useCurrentStore, useStoreFromAddress } from '@/features/stores/current-store'
import { AppWindowsBar } from '@/features/windows/AppWindows'
import { useAppWindows } from '@/features/windows/use-app-windows'
import { useWindowScroll } from '@/features/windows/use-window-scroll'
import { WindowPages } from '@/features/windows/WindowPages'
import { QuickTaskButton } from '@/features/tasks/QuickTaskButton'
import { FeedbackButton } from '@/features/feedback/FeedbackButton'
import { ToastHistoryButton } from './ToastHistoryButton'
import { StoreSwitcher } from '@/features/stores/StoreSwitcher'
import { TOOL_ROUTES } from '@/features/tools/categories'
import { useCheckboxDragSelect } from '@/lib/use-checkbox-drag-select'
import { useBlockScannerShortcuts } from '@/lib/use-block-scanner-shortcuts'
import { takePreviousInWindow, usePreviousInWindow } from '@/lib/window-history'
import { useActivityTracking } from '@/lib/last-activity'
import { THEME_LABELS, useThemeChoice, type ThemeChoice } from '@/lib/theme'
import { cn } from '@/lib/utils'
import { closeMobileNav, toggleMobileNav } from '@/store/uiSlice'
import { useAppDispatch, useAppSelector } from '@/store'

// Czas animacji menu, ten sam co duration-200 w klasach <aside>.
const SIDEBAR_TRANSITION_MS = 200

/** Klucz = konto: po zmianie konta nie zostaje żadna otwarta strona poprzedniego (karty też są jego). */
export function AppLayout() {
  return <AccountLayout key={useCurrentUser().id} />
}

function AccountLayout() {
  // Ceny z kasy (pliki TRACEART) sprawdzane w tle na każdej stronie aplikacji.
  usePriceFileWatcher()
  usePriceControlWatcher()
  // Wiadomości na żywo sklepu i stan agenta sklepu (zapis plików i pilnowanie folderów przez agenta).
  useLiveEvents()
  // Obecność do czatu („online”, „ostatnio …”).
  // Przed obecnością i blokadą, bo obie czytają zapisany ruch.
  useActivityTracking()
  usePresenceHeartbeat()
  useChatNotifications()
  useWorkdayLock()
  useIdleLock()
  // F9: blokada ekranu od razu, powrót PIN-em.
  useLockShortcut()
  const mobileNavOpen = useAppSelector((state) => state.ui.mobileNavOpen)
  const dispatch = useAppDispatch()
  const location = useLocation()
  // Pasek z ikonami (szerokie strony) rozwija się po najechaniu myszą, nad treścią i bez przyciemnienia.
  // Zapamiętana jest ścieżka, na której menu się rozwinęło: przejście na inną stronę je zwija.
  const [hoveredPath, setHoveredPath] = useState<string | null>(null)
  const hovered = hoveredPath === location.pathname
  const hoverTimer = useRef<number | undefined>(undefined)
  const expanded = mobileNavOpen || hovered
  // Zwijanie paska: panel zwęża się z animacją, a jego treść (data-collapsing, wariant rail) od razu ma układ ikon.
  const [collapsing, setCollapsing] = useState(false)
  const [prevExpanded, setPrevExpanded] = useState(expanded)
  if (prevExpanded !== expanded) {
    setPrevExpanded(expanded)
    setCollapsing(!expanded)
  }

  useEffect(() => {
    if (!collapsing) return
    const timer = window.setTimeout(() => setCollapsing(false), SIDEBAR_TRANSITION_MS)
    return () => window.clearTimeout(timer)
  }, [collapsing])

  useEffect(() => {
    dispatch(closeMobileNav())
  }, [location.pathname, dispatch])

  useEffect(() => () => window.clearTimeout(hoverTimer.current), [])

  // Tytuł karty: numer bieżącego sklepu, żeby przy kilku kartach było widać, która jest którym sklepem.
  const currentStore = useCurrentStore()
  // Nieprzeczytane wiadomości czatu: liczba w tytule i kropka na ikonie, widoczne też z innej karty i programu.
  const chatUnread = useChatUnread().data?.total ?? 0
  useEffect(() => {
    const base = currentStore ? `${currentStore.number} - retilo` : 'retilo'
    document.title = chatUnread > 0 ? `(${chatUnread > 99 ? '99+' : chatUnread}) ${base}` : base
  }, [currentStore, chatUnread])
  useFaviconBadge(chatUnread)

  // Krótkie opóźnienie: przejechanie kursorem przy krawędzi okna nie rozwija menu.
  const onPointerEnter = (event: React.PointerEvent) => {
    if (event.pointerType !== 'mouse') return
    window.clearTimeout(hoverTimer.current)
    hoverTimer.current = window.setTimeout(() => setHoveredPath(location.pathname), 150)
  }
  const onPointerLeave = (event: React.PointerEvent<HTMLElement>) => {
    window.clearTimeout(hoverTimer.current)
    // Otwarta lista (np. wybór sklepu) wyświetla się poza menu: wejście w nią nie zwija menu.
    if (event.currentTarget.querySelector('[data-popup-open]')) return
    setHoveredPath(null)
  }

  // Esc zamyka wysunięte menu.
  useEffect(() => {
    if (!mobileNavOpen) return
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') dispatch(closeMobileNav())
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [mobileNavOpen, dispatch])

  // Przeciągnięcie myszą po polach wyboru zaznacza albo odznacza wiele wierszy naraz (cała aplikacja, też okna).
  useCheckboxDragSelect()
  // Skaner kończący kod znakiem LF (Ctrl+J) nie otwiera okna pobranych przeglądarki.
  useBlockScannerShortcuts()
  const appWindows = useAppWindows()
  const pageNames = usePageNames(useCurrentUser())
  useWindowScroll(appWindows.activeId)
  // Odnośnik z `?w_sklepie=` (np. miejsce zlecenia zadania) przełącza na swój sklep.
  useStoreFromAddress()
  // Okienko czatu w prawym dolnym rogu pływa nad stroną; przyciski przyklejone do tego rogu stoją obok (--chat-dock).
  const chatDock = dockReserved(useChatDockLayout())
  // Miejsce na rząd ulubionych pod nagłówkiem (wypełnia go AppWindowsBar przez portal).
  const [favoritesSlot, setFavoritesSlot] = useState<HTMLElement | null>(null)
  return (
    // Od md menu to pływający panel z ikonami (wariant rail) w pierwszej kolumnie; po najechaniu rozwija się nad treść.
    <div
      style={chatDock ? ({ '--chat-dock': chatDock } as CSSProperties) : undefined}
      className="group/layout app-layout isolate min-h-svh bg-background md:grid md:grid-cols-[4.75rem_1fr]"
    >
      <AppBackground />
      <Screensaver />
      <LoginIntro />
      <aside
        data-rail={expanded || collapsing ? undefined : ''}
        data-collapsing={collapsing ? '' : undefined}
        onPointerEnter={onPointerEnter}
        onPointerLeave={onPointerLeave}
        className={cn(
          'fixed inset-y-0 left-0 z-40 w-64 p-3 md:translate-x-0',
          // Wysuwanie: na telefonie przesunięcie, na pasku z ikonami rozszerzenie i zwężenie.
          'transition-[translate,width] duration-200 ease-[cubic-bezier(0.32,0.72,0,1)]',
          collapsing && 'md:w-[4.75rem]',
          'rail:w-[4.75rem] rail:transition-none',
          expanded ? 'translate-x-0' : '-translate-x-full',
        )}
      >
        <div
          // Pływający panel ze szkła (jak okna i listy): przy zdjęciu w tle widać je przez menu, przy ograniczonej
          // przezroczystości glass-float robi się pełne.
          className="h-full overflow-hidden rounded-2xl glass-float"
        >
          <Sidebar />
        </div>
      </aside>
      {mobileNavOpen && (
        <div
          className="fixed inset-0 z-30 bg-black/30 animate-in duration-200 fade-in-0"
          onClick={() => dispatch(closeMobileNav())}
        />
      )}

      {/* col-start-2: wysunięte menu wypada z siatki, a treść ma zostać w swojej kolumnie. */}
      {/* --chrome-top: wysokość przyklejonej góry (nagłówek z kartami, od md też ulubione); pod nią kleją się
          paski stron (`top-(--chrome-top)`). */}
      <div className="flex min-w-0 flex-col [--chrome-top:3.5rem] md:col-start-2 md:[--chrome-top:calc(3.5rem+var(--favorites-bar,0rem))] [&:has([data-favorites-bar])]:[--favorites-bar:2rem]">
        {/* Nagłówek, okna i ulubione zostają na górze przy każdym przewinięciu strony. */}
        <div className="chrome-edge sticky top-0 z-20">
          <header className="flex h-14 items-center gap-2 px-4 md:px-5">
            <Button
              variant="ghost"
              size="icon"
              // Od md menu rozwija się po najechaniu myszą; na ekranie dotykowym zostaje przycisk.
              className="md:hidden md:pointer-coarse:inline-flex"
              aria-label="Menu"
              onClick={() => dispatch(toggleMobileNav())}
            >
              <MenuIcon />
            </Button>
            <BackButton />
            <div className="min-w-0 flex-1">
              <AppWindowsBar controller={appWindows} favoritesSlot={favoritesSlot} />
            </div>
            <div className="header-actions ml-auto flex shrink-0 items-center gap-2">
              <HeaderSearch />
              <AgentActivity />
              <AgentStatusDot />
              <ChatHeaderButton />
              <ToastHistoryButton />
              <FeedbackButton />
            </div>
          </header>
          {/* Rząd ulubionych (portal z AppWindowsBar), gdy są jakieś. */}
          <div ref={setFavoritesSlot} />
        </div>
        <DownloadUpdatesBanner />
        <FileQueueBanner />
        {/* Szerokie strony (data-wide-page) zajmują całą szerokość, a menu jest zwinięte do ikon. */}
        {/* Strony z data-fit-page (od lg) mają wysokość okna pod nagłówkiem z kartami (3,5rem) i ulubionymi
            i przewijają się w środku, nie całe.
            flex-none, bo flex-1 w kolumnie bez wysokości bierze wysokość treści i wygrywa z h-[…]. */}
        <PageNamesContext value={pageNames}>
          <WindowPages
            controller={appWindows}
            className="mx-auto w-full max-w-6xl flex-1 p-4 md:p-6 has-[[data-wide-page]]:max-w-none lg:has-[[data-fit-page]]:flex lg:has-[[data-fit-page]]:h-[calc(100svh-3.5rem-var(--favorites-bar,0rem))] lg:has-[[data-fit-page]]:flex-none lg:has-[[data-fit-page]]:flex-col lg:has-[[data-fit-page]]:overflow-y-auto"
          />
        </PageNamesContext>
        {/* Przewinięcie zapamiętane per ścieżka: powrót na listę wraca w to samo miejsce, a zmiana filtrów
            w adresie (ta sama ścieżka) nie przerzuca strony na górę. */}
        <ScrollRestoration getKey={(location) => location.pathname} />
      </div>
      <QuickTaskButton />
      <ChatDock />
    </div>
  )
}

/** Menu boczne: tylko główne kategorie; ich narzędzia są na stronie kategorii. */
function Sidebar() {
  const me = useCurrentUser()
  const { pathname } = useLocation()
  const groups = useNavGroups(me)
  const here = locate(groups, pathname)
  const current = here?.group
  useRememberModule(me.id, here?.item?.key)

  return (
    // Minimalna szerokość: przy rozszerzaniu paska treść od razu ma docelowy układ i odsłania się, zamiast się ściskać.
    // Pasek to to samo menu, tylko węższe: wiersze mają stałe wysokości, więc nic nie zmienia miejsca przy rozwijaniu.
    <nav className="flex h-full min-w-56 flex-col gap-5 p-1.5 rail:min-w-0">
      <div className="grid gap-4 pt-1.5">
        {/* Ikona logo w tej samej kolumnie co ikony menu (pl-1 przy ikonie size-8 = środek jak ikony kategorii). */}
        <BrandMark className="h-9 pl-1" />
        <div className="grid">
          <StoreSwitcher />
        </div>
      </div>

      {/* Kategorie przewijają się w środku, a konto zostaje przypięte na dole panelu. */}
      <div className="-mx-1.5 grid min-h-0 flex-1 content-start gap-1 overflow-y-auto px-1.5 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <SidebarLink to="/" icon={LayoutDashboardIcon} label="Pulpit" active={pathname === '/'} />
        {groups.map((group) => {
          const target = groupTarget(group)
          return (
            <SidebarLink
              key={group.key}
              to={target.path}
              icon={target.icon}
              label={target.label}
              active={group === current}
              badge={group.items.map((item) => item.badge && <Fragment key={item.key}>{item.badge}</Fragment>)}
            />
          )
        })}
      </div>
      <div className="shrink-0 pb-0.5">
        <UserMenu />
      </div>
    </nav>
  )
}

/**
 * Powrót do poprzedniego ekranu w aplikacji. Bez historii (strona otwarta z linku albo po odświeżeniu na pierwszym
 * ekranie) przenosi na Pulpit; na samym Pulpicie jest wtedy wyłączony.
 */
/**
 * Wyszukiwarka artykułów w nagłówku: pisze się od razu tutaj, Enter albo lupa przenosi do Magazynu z tym zapytaniem
 * (jeden wynik, np. zeskanowany EAN, otwiera się sam). Puste pole przenosi do Magazynu z kursorem w jego wyszukiwarce.
 */
function HeaderSearch() {
  const canSearchArticles = useCan('INVENTORY')
  const navigate = useNavigate()
  const [text, setText] = useState('')
  if (!canSearchArticles) return null

  const submit = (event: React.FormEvent) => {
    event.preventDefault()
    const query = text.trim()
    setText('')
    navigate(query ? `${TOOL_ROUTES.INVENTORY.path}?szukaj=${encodeURIComponent(query)}` : TOOL_ROUTES.INVENTORY.path, {
      state: { focusSearch: true },
    })
  }

  return (
    <form
      role="search"
      onSubmit={submit}
      className="group/search flex h-9 items-center rounded-full border bg-card p-0.5 shadow-xs transition-colors duration-150 focus-within:border-ring/60 hover:border-ring/50 dark:bg-input/30"
    >
      <input
        value={text}
        onChange={(event) => setText(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Escape') {
            setText('')
            event.currentTarget.blur()
          }
        }}
        aria-label="Szukaj artykułu"
        placeholder="Szukaj artykułu…"
        autoComplete="off"
        spellCheck={false}
        className="hidden h-full w-52 min-w-0 bg-transparent pr-2 pl-3.5 text-sm outline-none placeholder:text-faint-foreground lg:block xl:w-60"
      />
      <button
        type="submit"
        aria-label="Szukaj artykułu w Magazynie"
        title="Szukaj w Magazynie"
        className="grid size-8 shrink-0 place-items-center rounded-full bg-primary text-primary-foreground transition-colors duration-150 hover:bg-primary-hover"
      >
        <SearchIcon className="size-4" />
      </button>
    </form>
  )
}

function BackButton() {
  const navigate = useNavigate()
  const location = useLocation()
  // Poprzedni ekran tej karty aplikacji (nie wspólnej historii przeglądarki, która przeskakuje między kartami).
  const previous = usePreviousInWindow()
  const disabled = !previous && location.pathname === '/'

  return (
    <Button
      variant="ghost"
      size="icon"
      aria-label="Wróć do poprzedniego ekranu"
      title="Wróć"
      // Wyłączona strzałka na ciemnym tle znikała przy połowie krycia.
      className="disabled:opacity-70"
      disabled={disabled}
      onClick={() => navigate(takePreviousInWindow() ?? '/')}
    >
      <ArrowLeftIcon />
    </Button>
  )
}

function SidebarLink({
  to,
  icon: Icon,
  label,
  active,
  badge,
}: {
  to: string
  icon: React.ComponentType<{ className?: string }>
  label: string
  /** Kategoria jest aktywna na stronie kategorii i na stronach każdego jej narzędzia. */
  active: boolean
  /** Np. licznik nowych zamówień, wyrównany do prawej. */
  badge?: React.ReactNode
}) {
  return (
    <Link
      to={to}
      title={label}
      aria-current={active ? 'page' : undefined}
      className={cn(
        'group/link relative flex h-10 items-center gap-3 rounded-xl px-3 text-sm text-muted-foreground transition-colors duration-150 hover:bg-muted hover:text-foreground',
        // Aktywna kategoria: pełne czarne pole (w ciemnym jasne), jak główny przycisk.
        active && 'bg-primary font-medium text-primary-foreground hover:bg-primary-hover hover:text-primary-foreground',
      )}
    >
      <Icon className="size-4 transition-colors duration-150" />
      <span className="min-w-0 flex-1 truncate rail:hidden">{label}</span>
      {/* W pasku z ikonami licznik siedzi w rogu ikony. */}
      {badge && <span className="flex gap-1 rail:absolute rail:-top-1 rail:-right-1">{badge}</span>}
    </Link>
  )
}

function UserMenu() {
  const me = useCurrentUser()
  const logout = useLogout()
  const lockScreen = useLockScreen()
  const navigate = useNavigate()
  const [switchOpen, setSwitchOpen] = useState(false)

  const onLogout = () =>
    logout.mutate(undefined, {
      onSuccess: () => navigate('/logowanie', { replace: true }),
      onError: () => toast.error('Nie udało się wylogować'),
    })

  return (
    <>
      <SwitchAccountDialog
        open={switchOpen}
        onOpenChange={setSwitchOpen}
        // Pełne przeładowanie: ekran nie może zostać z danymi i stanem poprzedniego konta.
        // Inne konto może nie mieć dostępu do bieżącej strony, więc zaczyna od pulpitu.
        onSwitched={(next) => window.location.replace(next.passwordChangeRequired ? '/ustaw-haslo' : '/')}
      />
      <DropdownMenu>
        <DropdownMenuTrigger
          render={<Button variant="ghost" className="h-12 w-full justify-start gap-2.5 rounded-xl px-1 text-left" />}
          title={me.displayName}
        >
          <UserAvatar name={me.displayName} url={me.avatar?.url} className="size-8 text-xs" />
          <span className="grid min-w-0 flex-1 rail:hidden">
            <span className="truncate">{me.displayName}</span>
            <span className="truncate text-xs font-normal text-muted-foreground">{me.roleName}</span>
          </span>
        </DropdownMenuTrigger>
        <DropdownMenuContent side="right" align="end" sideOffset={12} className="w-56">
          <DropdownMenuGroup>
            <DropdownMenuLabel>
              <div className="truncate font-medium text-foreground">{me.displayName}</div>
              <div className="truncate text-xs font-normal">{me.roleName}</div>
            </DropdownMenuLabel>
          </DropdownMenuGroup>
          <DropdownMenuSeparator />
          <DropdownMenuItem onClick={() => navigate('/konto')}>
            <KeyRoundIcon />
            Moje konto
          </DropdownMenuItem>
          <DropdownMenuItem onClick={() => setSwitchOpen(true)}>
            <UsersRoundIcon />
            Zmień konto
          </DropdownMenuItem>
          <DropdownMenuItem onClick={() => void lockScreen()}>
            <LockKeyholeIcon />
            Zablokuj ekran
            <DropdownMenuShortcut>{LOCK_KEY}</DropdownMenuShortcut>
          </DropdownMenuItem>
          <DropdownMenuSeparator />
          <ThemeOptions />
          <DropdownMenuSeparator />
          <DropdownMenuItem onClick={onLogout} disabled={logout.isPending}>
            <LogOutIcon />
            Wyloguj
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
    </>
  )
}

const THEME_ICONS: Record<ThemeChoice, React.ComponentType> = { light: SunIcon, dark: MoonIcon, system: MonitorIcon }

/** Motyw interfejsu, zapamiętany w przeglądarce. Menu zostaje otwarte (domyślne w Base UI), więc widać efekt od razu. */
function ThemeOptions() {
  const { theme, choose } = useThemeChoice()

  return (
    <DropdownMenuGroup>
      <DropdownMenuLabel>Motyw</DropdownMenuLabel>
      <DropdownMenuRadioGroup value={theme} onValueChange={(value) => choose(value as ThemeChoice)}>
        {(Object.keys(THEME_LABELS) as ThemeChoice[]).map((choice) => {
          const Icon = THEME_ICONS[choice]
          return (
            <DropdownMenuRadioItem key={choice} value={choice}>
              <Icon />
              {THEME_LABELS[choice]}
            </DropdownMenuRadioItem>
          )
        })}
      </DropdownMenuRadioGroup>
    </DropdownMenuGroup>
  )
}
