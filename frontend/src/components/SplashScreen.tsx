import { useEffect, useLayoutEffect, useState, type CSSProperties, type SVGProps } from 'react'

import { RetiloLogo } from '@/components/RetiloLogo'
import type { LogoPiece } from '@/components/retilo-logo-data'
import { useMe } from '@/features/auth/api'
import { consumeFirstEntry, isFirstEntry } from '@/lib/login-intro'

const STAGGER = 55
const BAR_DELAY = 480
const RISE_DELAY = 600
const ACCENT_DELAY = 820
/** Od startu do zniknięcia: wjazd ok. 1,2 s, chwila na przeczytanie, potem wyjście. */
const HOLD_UNTIL = 1650
const EXIT = 420

function shouldShow() {
  try {
    return !matchMedia('(prefers-reduced-motion: reduce)').matches && isFirstEntry()
  } catch {
    return false
  }
}

function delayOf({ motion, order }: LogoPiece) {
  if (motion === 'bar') return BAR_DELAY
  if (motion === 'rise') return RISE_DELAY + order * STAGGER
  if (motion === 'accent') return ACCENT_DELAY + order * 90
  return order * STAGGER
}

/**
 * Animacja logo na pełny ekran przy pierwszym wejściu w nowym oknie (pełne logo retilo.app). „ret” wjeżdża z lewej,
 * „ilo” z prawej (litery bliżej środka pierwsze), potem pas pod napisem, „app” podnosi się, a na końcu spadają kropki.
 * Aplikacja ładuje się pod spodem; klik albo klawisz pomija. Tylko dla niezalogowanego: do odpowiedzi `/auth/me` ekran
 * jest zasłonięty, a zalogowany dostaje zamiast tego animację po zalogowaniu (`LoginIntro` w `AppLayout`).
 */
export function SplashScreen() {
  const [phase, setPhase] = useState<'wait' | 'play' | 'exit' | 'done'>(() => (shouldShow() ? 'wait' : 'done'))
  const me = useMe()
  const signedIn = me.data !== undefined ? !!me.data : me.isError ? false : null

  // Jeszcze w tym renderze: zalogowany od razu przechodzi w LoginIntro, które montuje się razem z AppLayout.
  if (phase === 'wait' && signedIn !== null) {
    if (!signedIn) consumeFirstEntry()
    setPhase(signedIn ? 'done' : 'play')
  }

  useEffect(() => {
    if (phase === 'play') {
      const timer = setTimeout(() => setPhase('exit'), HOLD_UNTIL)
      return () => clearTimeout(timer)
    }
    if (phase === 'exit') {
      const timer = setTimeout(() => setPhase('done'), EXIT)
      return () => clearTimeout(timer)
    }
  }, [phase])

  // Pole z autoFocus (logowanie) dostałoby fokus pod animacją, a Chrome od razu pokazuje nad nią listę zapisanych
  // haseł, której nie da się przykryć. Do końca animacji fokus czeka: pole go traci i dostaje z powrotem po zniknięciu.
  const active = phase !== 'done'
  useLayoutEffect(() => {
    if (!active) return
    const focused = document.activeElement
    let pending = focused instanceof HTMLElement && focused !== document.body ? focused : null
    pending?.blur()
    const hold = (event: FocusEvent) => {
      if (!(event.target instanceof HTMLElement)) return
      pending = event.target
      event.target.blur()
    }
    document.addEventListener('focusin', hold)
    return () => {
      document.removeEventListener('focusin', hold)
      if (pending?.isConnected) pending.focus()
    }
  }, [active])

  useEffect(() => {
    if (phase !== 'play') return
    const skip = () => setPhase('exit')
    window.addEventListener('keydown', skip)
    return () => window.removeEventListener('keydown', skip)
  }, [phase])

  if (phase === 'done') return null

  return (
    <div
      aria-hidden
      onPointerDown={() => phase === 'play' && setPhase('exit')}
      data-phase={phase}
      className="splash fixed inset-0 z-[1000] grid place-items-center overflow-hidden bg-background"
    >
      {phase !== 'wait' && (
        <RetiloLogo
          variant="full"
          className="splash-logo h-auto w-[min(78vw,40rem)]"
          pieceProps={(piece) =>
            ({
              'data-motion': piece.motion,
              style: { '--splash-delay': `${delayOf(piece)}ms` } as CSSProperties,
            }) as SVGProps<SVGPathElement>
          }
        />
      )}
    </div>
  )
}
