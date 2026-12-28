import { useEffect } from 'react'
import { toast } from 'sonner'

/** Ile po powrocie do karty zostają toasty, które przyszły, gdy była w tle. */
const SHOWN_AFTER_RETURN_MS = 4000

/** Toast, który ma zniknąć sam: bez trwającej pracy, limitu „bez końca” i przycisku z decyzją. */
function passing(id: string | number) {
  const item = toast.getToasts().find((t) => t.id === id)
  if (!item || 'dismiss' in item) return null
  if (item.type === 'loading' || item.duration === Infinity || item.action || item.cancel) return null
  return item
}

/**
 * Sonner nie odlicza czasu, gdy mysz jest nad toastami albo trwa ich naciskanie. Puszczenie przycisku poza toastem
 * (zaznaczanie treści błędu) i przejście do innej karty nie kończą tego stanu, więc toasty wisiały bez końca.
 * Te dwa zdarzenia go kończą; mysz, która dalej jest nad toastem, wstrzyma odliczanie przy najbliższym ruchu.
 */
function releaseToasters() {
  document.querySelectorAll('[data-sonner-toaster]').forEach((list) => {
    list.dispatchEvent(new PointerEvent('pointerup', { bubbles: true }))
    list.dispatchEvent(new DragEvent('dragend', { bubbles: true }))
  })
}

/**
 * Sonner wstrzymuje odliczanie toastów, gdy karta jest w tle (`document.hidden`), więc powiadomienia z tła
 * (wiadomości na żywo, zapis przez agenta) zbierały się w kolejce, a po powrocie znikały po kolei przez
 * kilkanaście sekund. Tu toasty dodane w tle znikają razem chwilę po powrocie, a te sprzed wyjścia najpóźniej po
 * swoim pełnym czasie. Toasty bez limitu czasu i z przyciskiem (np. „Zapisz z tej przeglądarki”) zostają, bo czekają
 * na decyzję.
 */
export function StaleToastSweeper() {
  useEffect(() => {
    let before = new Set<string | number>()
    let timers: number[] = []

    const sweep = () => {
      timers.forEach((timer) => window.clearTimeout(timer))
      timers = []
      if (document.hidden) {
        before = new Set(toast.getToasts().map((t) => t.id))
        return
      }
      releaseToasters()
      for (const { id } of toast.getToasts()) {
        const item = passing(id)
        if (!item) continue
        const shown = before.has(id) ? Math.max(SHOWN_AFTER_RETURN_MS, item.duration ?? 0) : SHOWN_AFTER_RETURN_MS
        timers.push(window.setTimeout(() => passing(id) && toast.dismiss(id), shown))
      }
    }
    const releaseOutside = (event: PointerEvent) => {
      if (!(event.target instanceof Element && event.target.closest('[data-sonner-toaster]'))) releaseToasters()
    }

    if (document.hidden) sweep()
    document.addEventListener('visibilitychange', sweep)
    window.addEventListener('pointerup', releaseOutside)
    window.addEventListener('pointercancel', releaseOutside)
    return () => {
      document.removeEventListener('visibilitychange', sweep)
      window.removeEventListener('pointerup', releaseOutside)
      window.removeEventListener('pointercancel', releaseOutside)
      timers.forEach((timer) => window.clearTimeout(timer))
    }
  }, [])
  return null
}
