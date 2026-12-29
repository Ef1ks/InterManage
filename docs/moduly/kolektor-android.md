# Kolektor na Androida

`collector-android/` (Kotlin, Compose; budowanie, podpis i podgląd ekranów w `collector-android/README.md`): ten sam kolektor co `kolektory.md`, na urządzenia Zebra z Androidem. Serwer, API i zasady list, promocji, drukarek i dat ważności są wspólne, tu są tylko różnice. Aplikacja pracowników (`mobile/`) to osobny program.

## Ustalenia (27.12.2026)

- **Nic nie pyta o wysłanie.** Wi-Fi jest w biurze, więc pytanie przy każdym złapaniu sieci przeszkadzałoby. Lista i promocje idą dopiero po „Wyślij”; bez sieci zatwierdzona wysyłka czeka i idzie sama, gdy kolektor złapie Wi-Fi (też w nocy, bo zlecił ją człowiek). Dane artykułów odświeżają się po cichu co około 30 minut, od 22:00 do 5:00 wcale.
- Skaner przez DataWedge (program sam zakłada swój profil), a gdzie go nie ma: aparat. Ekrany działają z klawiszami urządzenia (cyfry, Enter) i bez nich.
- Łączenie 8-cyfrowym kodem jak stary kolektor, bez logowania osoby. Ostatnia cena zakupu jest widoczna.
- Stare kolektory zostają bez zmian.

## Działanie

- **Osobne wersje programu na jednym serwerze** (`CollectorProgram.forCollector`): Android przedstawia się w `X-Collector-Version` jako `android/1.0.0`, stary samym numerem. Każdy dostaje w `/status` i `/program` tylko swoje pliki (`android.properties` albo `program.properties`).
- **Instalacja:** Kolektory → Urządzenia, kod QR (`GET /api/collector/android/qr`) prowadzi do pliku (`GET /api/collector/android`), oba bez logowania. Link jest też na `retilo.app/k`. Nową wersję kolektor pobiera sam, a instaluje po dotknięciu „Zainstaluj”; za pierwszym razem Android prosi o zgodę na instalowanie z tej aplikacji, a na urządzeniu z usługami Google Play Protect może zaproponować skan. Program zamyka się przy aktualizacji i trzeba go otworzyć ponownie; parowanie i listy zostają (sprawdzone na emulatorze, 1.0.0 → 1.0.1).
- **Tryb inwentaryzacji** (`inwentaryzacja.md`): na ekranie głównym, gdy sklep ma otwartą inwenturę, albo w Ustawieniach. Zielony nagłówek z numerem, własne listy, ilość 0 dozwolona, „Wgraj” z wyborem wydruku. Lista idzie raz i zamyka się, następny skan proponuje nową. Zwykłe listy wracają po wyłączeniu.
- **Ponowny skan i wielopaki** (1.1.0): „JUŻ NA LIŚCIE” i „Co liczysz?” jak na starym kolektorze (`inwentaryzacja.md`), na wszystkich listach.
- **MM:** wybór sklepu i zamknięta lista po wysłaniu, jak w `kolektory.md` (MM z kolektora).
- **Zapisy** (`core/Files.kt`): zawsze przez plik tymczasowy i podmianę, więc rozładowana bateria nie psuje listy. Zatwierdzona wysyłka to osobny plik z własnym numerem i powtórzona nic nie dubluje.
- **Klucz połączenia** kasuje tylko wyraźna odpowiedź serwera. Strona logowania Wi-Fi albo odmowa zapory nie rozłączają kolektora.
- **Odświeżanie ekranu:** listy i promocje to zwykłe klasy, których Compose nie obserwuje. Po każdej ich zmianie woła się `Hub.touch()` (`AppState.save` robi to samo), a `Refreshed` na szczycie odświeża cały ekran. Bez tego otwarta lista nie pokazywała, że już poszła (pilnuje `ScreensTest.wyslanie`).
- **Okna od dołu** (`Sheet`) omijają klawiaturę ekranową, więc pole tekstowe w oknie zostaje widoczne.
