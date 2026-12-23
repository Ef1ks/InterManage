import { useEffect, useState, useSyncExternalStore } from 'react'
import { createPortal } from 'react-dom'

import { useCurrentUser } from '@/features/auth/api'
import { lastActivity, useActivityTracking } from '@/lib/last-activity'
import { hideScreensaver, screensaverShownAt, subscribeScreensaver } from '@/lib/screensaver-now'
import type { UserBackground } from '@/lib/types'

/** Po tylu minutach bez ruchu myszy, klawiatury i dotyku (w żadnej karcie aplikacji) włącza się wygaszacz. */
const IDLE_MS = 5 * 60_000
const CHECK_EVERY_MS = 5_000
/** Po blokadzie ekranu ręka schodzi z klawiatury i myszy: przez chwilę nic nie budzi, a potem dopiero wyraźny ruch. */
const LOCK_GRACE_MS = 1_000
const LOCK_WAKE_DISTANCE_PX = 40
const WAKE_EVENTS = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart'] as const

/** Ostatnie tło zalogowanego konta, żeby wygaszacz działał też na ekranie logowania (po wylogowaniu i blokadzie). */
const WALLPAPER_KEY = 'intermanage.screensaver'

function rememberWallpaper(background: UserBackground | null) {
  try {
    if (background) window.localStorage.setItem(WALLPAPER_KEY, JSON.stringify(background))
    else window.localStorage.removeItem(WALLPAPER_KEY)
  } catch {
    // Bez localStorage wygaszacz działa tylko po zalogowaniu.
  }
}

function rememberedWallpaper(): UserBackground | null {
  try {
    const stored = window.localStorage.getItem(WALLPAPER_KEY)
    return stored ? (JSON.parse(stored) as UserBackground) : null
  } catch {
    return null
  }
}

/**
 * Wygaszacz ekranu: po 5 minutach bez ruchu tło konta (Moje konto → Tło aplikacji) przykrywa cały ekran, bez
 * przesłonięcia, z zegarem i datą. Bez ustawionego tła wygaszacza nie ma. Ruch myszy, klawisz albo dotyk go zdejmuje;
 * klawisz, który obudził ekran, nie trafia do pola na stronie. Ruch w innej karcie aplikacji też go zdejmuje (wspólny
 * zapis ruchu). Blokada po bezczynności działa niezależnie i przenosi na logowanie, gdzie wygaszacz zostaje
 * (`LoginScreensaver`). Blokada ekranu klawiszem (`use-lock-screen`) włącza go od razu.
 */
export function Screensaver() {
  const { background } = useCurrentUser()
  useEffect(() => rememberWallpaper(background), [background])
  return <IdleScreensaver background={background} />
}

/** Wygaszacz na ekranie logowania: tło ostatnio zalogowanego konta w tej przeglądarce (zostaje po wylogowaniu). */
export function LoginScreensaver() {
  useActivityTracking({ markNow: false })
  const [background] = useState(rememberedWallpaper)
  return <IdleScreensaver background={background} />
}

/** Dotyk albo klik, który tylko obudził ekran, nie trafia w stronę pod spodem i nie zamyka otwartego okna. */
function swallowPress() {
  const events = ['mousedown', 'pointerup', 'mouseup', 'click'] as const
  const swallow = (event: Event) => {
    event.preventDefault()
    event.stopPropagation()
    if (event.type === 'click') stop()
  }
  const stop = () => {
    window.clearTimeout(timer)
    for (const event of events) window.removeEventListener(event, swallow, { capture: true })
  }
  const timer = window.setTimeout(stop, 700)
  for (const event of events) window.addEventListener(event, swallow, { capture: true })
}

function IdleScreensaver({ background }: { background: UserBackground | null }) {
  const [idle, setIdle] = useState(false)
  // Włączony blokadą ekranu, nie bezczynnością.
  const lockedAt = useSyncExternalStore(subscribeScreensaver, screensaverShownAt)
  const active = idle || lockedAt !== null

  useEffect(() => {
    if (!background) return
    const check = () => setIdle(Date.now() - lastActivity() >= IDLE_MS)
    const timer = window.setInterval(check, CHECK_EVERY_MS)
    return () => window.clearInterval(timer)
  }, [background])

  useEffect(() => {
    if (!active) return
    let start: { x: number; y: number } | null = null
    const wake = (event: Event) => {
      const press = event.type === 'pointerdown' || event.type === 'touchstart'
      if (press) event.stopPropagation()
      if (event.type === 'keydown') {
        event.preventDefault()
        event.stopPropagation()
      }
      if (press) swallowPress()
      if (lockedAt !== null) {
        if (Date.now() - lockedAt < LOCK_GRACE_MS || (event as KeyboardEvent).repeat) return
        if (event.type === 'pointermove') {
          const { clientX: x, clientY: y } = event as PointerEvent
          start ??= { x, y }
          if (Math.hypot(x - start.x, y - start.y) < LOCK_WAKE_DISTANCE_PX) return
        }
      }
      setIdle(false)
      hideScreensaver()
    }
    for (const event of WAKE_EVENTS) window.addEventListener(event, wake, { capture: true })
    return () => {
      for (const event of WAKE_EVENTS) window.removeEventListener(event, wake, { capture: true })
    }
  }, [active, lockedAt])

  if (!active || !background) return null
  // Przez portal, bo układ aplikacji ma własną warstwę (`isolate`) i okna modalne byłyby nad wygaszaczem.
  return createPortal(
    <ScreensaverView key={background.id} background={background} instant={lockedAt !== null} />,
    document.body,
  )
}

/** `instant`: blokada zasłania ekran od razu, bez przenikania i bez czekania na zdjęcie. */
function ScreensaverView({ background, instant }: { background: UserBackground; instant: boolean }) {
  const [loaded, setLoaded] = useState(false)
  const now = useNow()
  const time = now.toLocaleTimeString('pl-PL', { hour: '2-digit', minute: '2-digit' })
  const date = now.toLocaleDateString('pl-PL', { weekday: 'long', day: 'numeric', month: 'long' })

  return (
    <div
      aria-hidden
      className="fixed inset-0 z-[1000000000] cursor-none overflow-hidden bg-black transition-opacity duration-700 ease-out motion-reduce:transition-none"
      style={{ opacity: loaded || instant ? 1 : 0, transition: instant ? 'none' : undefined }}
    >
      <img src={background.url} alt="" onLoad={() => setLoaded(true)} className="size-full object-cover" />
      <div className="absolute inset-0 bg-linear-to-t from-black/55 via-black/10 to-transparent" />
      <div className="absolute bottom-12 left-12 text-white [text-shadow:0_1px_12px_rgb(0_0_0/0.35)]">
        <div className="text-8xl font-semibold tracking-tight tabular-nums">{time}</div>
        <div className="mt-2 text-2xl font-medium first-letter:uppercase text-white/85">{date}</div>
      </div>
    </div>
  )
}

/** Bieżąca chwila odświeżana z początkiem każdej minuty. */
function useNow() {
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    let timer: number
    const schedule = () => {
      timer = window.setTimeout(
        () => {
          setNow(new Date())
          schedule()
        },
        60_000 - (Date.now() % 60_000) + 50,
      )
    }
    schedule()
    return () => window.clearTimeout(timer)
  }, [])
  return now
}
