// Motyw przed pierwszym malowaniem (klucz jak THEME_STORAGE_KEY w lib/theme.ts), żeby ciemny nie mignął jasnym.
// Osobny plik, nie skrypt w treści index.html: nagłówek CSP (frontend/nginx.conf) pozwala tylko na skrypty z serwera.
try {
  var t = localStorage.getItem('intermanage.theme')
  var d = t === 'dark' || ((!t || t === 'system') && matchMedia('(prefers-color-scheme: dark)').matches)
  document.documentElement.classList.add(d ? 'dark' : 'light')
  document.documentElement.style.colorScheme = d ? 'dark' : 'light'
} catch {
  // Bez localStorage (tryb prywatny, zablokowane ciasteczka) zostaje motyw z CSS.
}
// Pasek tytułu zainstalowanej aplikacji w kolorze tła motywu (--background z index.css), też po zmianie motywu.
;(function () {
  var html = document.documentElement
  var meta = document.querySelector('meta[name="theme-color"]')
  var sync = function () {
    meta.content = html.classList.contains('dark') ? '#0c0c0c' : '#ffffff'
  }
  sync()
  new MutationObserver(sync).observe(html, { attributes: true, attributeFilter: ['class'] })
})()
