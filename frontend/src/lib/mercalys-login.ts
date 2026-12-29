/**
 * Hasło do Mercalys na tym komputerze (localStorage). Wspólne hasło stanowisk, nie tajne: idzie w linii WINOPEN makra,
 * a odtwarzacz od 0.54 uruchamia nim wyłączony Mercalys i loguje się sam (login wpisuje Mercalys).
 */
const KEY = 'intermanage.mercalysPassword'

export const MERCALYS_LOGIN_PLAYER_VERSION = '0.54'

export function getMercalysPassword() {
  try {
    return localStorage.getItem(KEY) ?? ''
  } catch {
    return ''
  }
}

export function setMercalysPassword(password: string) {
  try {
    if (password) localStorage.setItem(KEY, password)
    else localStorage.removeItem(KEY)
  } catch {
    // tryb prywatny: bez zapisu makro poczeka na ręczne logowanie
  }
}

/** Błąd hasła albo null. `|` rozdziela pola linii makra, a Mercalys przyjmuje najwyżej 20 znaków. */
export function mercalysPasswordError(password: string) {
  if (password.includes('|')) return 'Hasło nie może zawierać znaku |'
  if (password.length > 20) return 'Mercalys przyjmuje najwyżej 20 znaków'
  return null
}

/**
 * Wyjście z historii przenośnego, którą inwentaryzacja zostawia otwartą: pierwszy klik w menu tylko zamyka jej panel,
 * więc dwa razy zakładka Artykuł i dwa razy karta. Te same linie co `PortableHistory` na serwerze.
 */
const LEAVE_HISTORY = [
  ...['mnTp_ARTICLE', 'mnTp_ARTICLE', 'mnTv_ARTICLE_ar-e001_FicheArticle', 'mnTv_ARTICLE_ar-e001_FicheArticle'].flatMap(
    (element) => [
      `WEBIFSEEN|Mercalys|${element}|historia-zamknieta|5000`,
      `WEBCLICK|Mercalys|${element}`,
      'SLEEP|1500',
    ],
  ),
  'LABEL|historia-zamknieta',
].join('\r\n')

/** Początek każdego makra ze schowka: otwarcie Mercalys i wyjście z historii przenośnego. */
export function mercalysOpenLine(window: string) {
  return `${mercalysReturnLine(window)}\r\n${LEAVE_HISTORY}`
}

/**
 * Samo otwarcie Mercalys (wyłączony uruchamia i loguje zapisanym hasłem), bez zmiany ekranu: tylko dla makra, które
 * idzie dalej od otwartego ekranu.
 */
export function mercalysReturnLine(window: string) {
  const password = getMercalysPassword()
  return password && !mercalysPasswordError(password) ? `WINOPEN|${window}|${password}` : `WINOPEN|${window}`
}
