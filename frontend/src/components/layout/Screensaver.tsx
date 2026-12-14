import { useEffect, useState } from 'react'

import { useCurrentUser } from '@/features/auth/api'
import { lastActivity, useActivityTracking } from '@/lib/last-activity'
import type { UserBackground } from '@/lib/types'

/** Po tylu minutach bez ruchu myszy, klawiatury i dotyku (w żadnej karcie aplikacji) włącza się wygaszacz. */
const IDLE_MS = 5 * 60_000
const CHECK_EVERY_MS = 5_000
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
 * (`LoginScreensaver`).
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

function IdleScreensaver({ background }: { background: UserBackground | null }) {
  const [active, setActive] = useState(false)

  useEffect(() => {
    if (!background) return
    const check = () => setActive(Date.now() - lastActivity() >= IDLE_MS)
    const timer = window.setInterval(check, CHECK_EVERY_MS)
    return () => window.clearInterval(timer)
  }, [background])

  useEffect(() => {
    if (!active) return
    const wake = (event: Event) => {
      if (event.type === 'keydown') {
        event.preventDefault()
        event.stopPropagation()
      }
      setActive(false)
    }
    for (const event of WAKE_EVENTS) window.addEventListener(event, wake, { capture: true })
    return () => {
      for (const event of WAKE_EVENTS) window.removeEventListener(event, wake, { capture: true })
    }
  }, [active])

  if (!active || !background) return null
  return <ScreensaverView key={background.id} background={background} />
}

function ScreensaverView({ background }: { background: UserBackground }) {
  const [loaded, setLoaded] = useState(false)
  const now = useNow()
  const time = now.toLocaleTimeString('pl-PL', { hour: '2-digit', minute: '2-digit' })
  const date = now.toLocaleDateString('pl-PL', { weekday: 'long', day: 'numeric', month: 'long' })

  return (
    <div
      aria-hidden
      className="fixed inset-0 z-[200] cursor-none overflow-hidden bg-black transition-opacity duration-700 ease-out motion-reduce:transition-none"
      style={{ opacity: loaded ? 1 : 0 }}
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
