import { useEffect, useRef, useState } from 'react'

import { RetiloLogo } from '@/components/RetiloLogo'
import { takeLoginIntro } from '@/lib/login-intro'

const APPEAR = 320
const HOLD = 260
const FLY = 680
/** Odsłanianie rusza chwilę przed lądowaniem logo, żeby ruch się nie zatrzymywał. */
const REVEAL_OVERLAP = 120
const REVEAL = 760
const EASE_OUT = 'cubic-bezier(0.32, 0.72, 0, 1)'
const EASE_IN_OUT = 'cubic-bezier(0.65, 0, 0.35, 1)'

/** Widoczny kwadratowy znak logo w menu (pasek z ikonami); na telefonie menu jest schowane. */
function findTarget() {
  for (const mark of document.querySelectorAll<HTMLElement>('[data-brand-mark] > img')) {
    const rect = mark.getBoundingClientRect()
    if (rect.width > 0 && rect.right > 0 && rect.left < innerWidth) return rect
  }
  return null
}

/**
 * Animacja po zalogowaniu (w `AppLayout`): na środku ciemnego ekranu znak logo z napisem retilo; znak leci w lewy
 * górny róg na swoje miejsce w menu (napis gaśnie), a potem warstwa znika ćwiartką koła rosnącą z tego rogu (maska z `--login-reveal`, `index.css`), więc logo z animacji
 * przechodzi w prawdziwe. Aplikacja ładuje się pod spodem; klik albo klawisz pomija, przy ograniczonym ruchu nie ma jej.
 */
export function LoginIntro() {
  const [show, setShow] = useState(takeLoginIntro)
  const layer = useRef<HTMLDivElement>(null)
  const logo = useRef<HTMLDivElement>(null)
  const markRef = useRef<HTMLImageElement>(null)
  const wordRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const overlay = layer.current
    const group = logo.current
    const mark = markRef.current
    const word = wordRef.current
    if (!show || !overlay || !group || !mark || !word) return
    const animations: Animation[] = []
    let cancelled = false

    const run = async () => {
      const appear = group.animate(
        [
          { opacity: 0, transform: 'scale(0.92)' },
          { opacity: 1, transform: 'none' },
        ],
        { duration: APPEAR, easing: EASE_OUT, fill: 'both' },
      )
      animations.push(appear)
      await appear.finished
      await new Promise((resolve) => setTimeout(resolve, HOLD))
      if (cancelled) return

      // Lot liczony z miejsca logo w menu dopiero teraz: menu zdążyło się ułożyć.
      const from = mark.getBoundingClientRect()
      const target = findTarget()
      const to = target ?? new DOMRect(16, 14, 32, 32)
      const scale = to.height / from.height
      const fly = mark.animate(
        [
          { transform: 'none', opacity: 1 },
          {
            transform: `translate(${to.left - from.left}px, ${to.top - from.top}px) scale(${scale})`,
            opacity: target ? 1 : 0,
          },
        ],
        { duration: FLY, easing: EASE_IN_OUT, fill: 'both' },
      )
      const fade = word.animate(
        [
          { opacity: 1, transform: 'none' },
          { opacity: 0, transform: 'translateY(0.5rem) scale(0.96)' },
        ],
        { duration: FLY * 0.45, easing: EASE_OUT, fill: 'both' },
      )
      animations.push(fly, fade)
      await new Promise((resolve) => setTimeout(resolve, FLY - REVEAL_OVERLAP))
      if (cancelled) return

      const reveal = overlay.animate(
        [
          // Poświata na krawędzi łuku zapala się, gdy łuk rusza (wcześniej świeciłaby w samym rogu).
          { '--login-reveal': '0px', '--login-glow': 0 },
          { '--login-glow': 1, offset: 0.12 },
          { '--login-reveal': `${Math.hypot(innerWidth, innerHeight) + 4}px`, '--login-glow': 1 },
        ],
        { duration: REVEAL, easing: EASE_IN_OUT, fill: 'both' },
      )
      animations.push(reveal)
      await reveal.finished
      if (!cancelled) setShow(false)
    }
    run().catch(() => {
      // Przerwana animacja (pominięcie) kończy się w `skip`.
    })

    const skip = () => setShow(false)
    window.addEventListener('keydown', skip)
    return () => {
      cancelled = true
      window.removeEventListener('keydown', skip)
      animations.forEach((animation) => animation.cancel())
    }
  }, [show])

  if (!show) return null

  return (
    <div
      ref={layer}
      aria-hidden
      onPointerDown={() => setShow(false)}
      // Zawsze ciemna warstwa (klasa dark: białe logo), żeby łuk odsłaniający jasną aplikację był wyraźny.
      className="login-intro dark fixed inset-0 z-[999] grid place-items-center"
    >
      <div ref={logo} className="grid justify-items-center gap-6 opacity-0">
        <img
          ref={markRef}
          src="/favicon.svg"
          alt=""
          className="size-20 origin-top-left rounded-[1.25rem] shadow-2xl ring-1 ring-white/15 sm:size-24 sm:rounded-[1.5rem]"
        />
        <div ref={wordRef}>
          <RetiloLogo variant="text" className="h-16 w-auto sm:h-20" />
        </div>
      </div>
    </div>
  )
}
