/*
 * Miganie karty przy nowej wiadomości, gdy okno nie jest na wierzchu: tytuł na zmianę z „Nowa wiadomość…” i ikonka
 * karty z dymkiem, aż ktoś wróci do okna. Strona nie może mrugać przyciskiem na pasku zadań systemu (to umie tylko
 * program), więc to najbliższe, co daje przeglądarka; do tego jest powiadomienie systemowe.
 */

const FLASH_KEY = 'intermanage.chatFlash'
const INTERVAL_MS = 1000
/** Po takim czasie bez powrotu przestaje migać (zostaje licznik w tytule i kropka na ikonie). */
const MAX_MS = 10 * 60_000

/** Miganie w tej przeglądarce: domyślnie włączone. */
export function chatFlashEnabled(): boolean {
  try {
    return localStorage.getItem(FLASH_KEY) !== '0'
  } catch {
    return true
  }
}

export function setChatFlashEnabled(enabled: boolean) {
  try {
    localStorage.setItem(FLASH_KEY, enabled ? '1' : '0')
  } catch {
    // Bez localStorage zostaje domyślne.
  }
}

let timer: number | null = null
let alertTitle = ''
let startedAt = 0
let flashIcon: string | null = null

function iconLink(): HTMLLinkElement | null {
  return document.querySelector<HTMLLinkElement>('link[rel="icon"]')
}

/** Ikonka „nowa wiadomość”: niebieski dymek z trzema kropkami. */
function messageIcon(): string | null {
  if (flashIcon) return flashIcon
  const size = 64
  const canvas = document.createElement('canvas')
  canvas.width = size
  canvas.height = size
  const context = canvas.getContext('2d')
  if (!context) return null
  context.fillStyle = '#2563eb'
  context.beginPath()
  context.roundRect(4, 6, 56, 42, 14)
  context.fill()
  context.beginPath()
  context.moveTo(16, 44)
  context.lineTo(12, 60)
  context.lineTo(30, 46)
  context.fill()
  context.fillStyle = '#ffffff'
  for (const x of [19, 32, 45]) {
    context.beginPath()
    context.arc(x, 27, 5, 0, Math.PI * 2)
    context.fill()
  }
  flashIcon = canvas.toDataURL('image/png')
  return flashIcon
}

/*
 * Tytuł i ikonę ustawia też reszta aplikacji (licznik nieprzeczytanych), więc w każdym takcie to, co nie jest
 * naszym migającym stanem, jest aktualnym „zwykłym” i do niego wracamy.
 */
let baseTitle = ''
let baseIcon = ''

function tick(showAlert: boolean) {
  if (document.title !== alertTitle) baseTitle = document.title
  const link = iconLink()
  if (link && link.href !== flashIcon) baseIcon = link.href
  document.title = showAlert ? alertTitle : baseTitle
  const icon = showAlert ? messageIcon() : baseIcon
  if (link && icon) link.href = icon
}

function focused(): boolean {
  return document.visibilityState === 'visible' && document.hasFocus()
}

export function stopFlash() {
  if (timer === null) return
  window.clearInterval(timer)
  timer = null
  tick(false)
  window.removeEventListener('focus', stopWhenBack)
  document.removeEventListener('visibilitychange', stopWhenBack)
}

function stopWhenBack() {
  if (focused()) stopFlash()
}

/** Miga kartą, dopóki okno nie wróci na wierzch; kolejna wiadomość tylko podmienia tekst. */
export function flashTab(text: string) {
  if (!chatFlashEnabled() || focused()) return
  alertTitle = text
  startedAt = Date.now()
  if (timer !== null) return
  let on = false
  const step = () => {
    if (focused() || Date.now() - startedAt > MAX_MS) {
      stopFlash()
      return
    }
    on = !on
    tick(on)
  }
  step()
  timer = window.setInterval(step, INTERVAL_MS)
  window.addEventListener('focus', stopWhenBack)
  document.addEventListener('visibilitychange', stopWhenBack)
}
