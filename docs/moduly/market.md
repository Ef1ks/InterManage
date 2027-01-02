# Program kasowy Market: sprzedaż godzinowa i zmiany cen na kasie

Moduł `market` (V326, 27.12.2026), wymaga RetiloDo 1.49 i ARetilo 1.22.0. Komputer sklepu z programem kasowym Market 3.0 (`C:\Market3\Forcom.Market.exe`) pobiera dwa raporty, zawsze **za jeden dzień** (zakres dat Market sumuje w jedną tabelę, a przy 517 się wywala):

| Raport | Plik | Kiedy |
|---|---|---|
| 521 sprzedaż godzinowa (`HOURLY_SALES`) | PDF spod F9 | dzisiejszy co godzinę 7:00-23:00, w minucie sklepu |
| 517 zmiany cen na kasie (`PRICE_CHANGES`) | CSV | rano, po wszystkich innych makrach |

## Kiedy się pobiera (`MarketReportService`)

- Funkcja sklepu `MARKET_REPORTS_MACRO` (domyślnie wyłączona) i zapisane logowanie. Na jednym komputerze jest Market, więc w „Komputer dla makr” trzeba go wybrać. Zmienna `MARKET_REPORTS_ENABLED=false` wyłącza automat na serwerze.
- **Minuta sklepu** (`agent/component/StoreMinutes`): 1-15 po pełnej godzinie, według kolejności założenia sklepów, ta sama co w oczekujących etykietach. Przy najwyżej 15 sklepach każdy ma inną.
- **Poprzednie dni** od 6:20 do 23:00: gdy aktualizacja danych nie jest już należna i nie trwa, nic nie czeka w kolejce, od 3 minut nie działało żadne makro i nie jest pora sprzedaży godzinowej. Automat pilnuje 28 dni wstecz (bez świąt), paczkami po 8 raportów, od najnowszego dnia. Dzień pobrany w trakcie (`complete = false`) pobiera się jeszcze raz po północy.
- **Starsze dni** zleca osoba w Imporcie danych (`MarketDaysCard`, `POST .../market/days`, IMPORTS:EDIT, najwyżej rok naraz).
- Dzień ma 3 próby (`MarketReportDay.MAX_ATTEMPTS`); makro, którego nikt nie podjął, nie liczy się jako próba. Po 3 makrach z rzędu bez żadnego raportu automat czeka do jutra i pisze na czacie (`MacroFailureNotifier`, czat.md); wstrzymanie zdejmuje zapis logowania albo udane „Pobierz teraz”.
- Dzień bez danych (sklep zamknięty) makro zgłasza kodem `521-RRRR-MM-DD=EMPTY` i zapisuje się jako pobrany, pusty.

## Logowanie

`market_accounts`, hasło zaszyfrowane `SecretCipher`, nie wraca do przeglądarki. W `agent_macro_jobs.macro` linia `MARKETOPEN` jest **bez loginu i hasła**, dokłada je `MarketAccountService.signIn` dopiero przy wysłaniu makra na komputer. RetiloDo od 1.50 wpisuje login i hasło klawiszami, znak po znaku, i wychodzi z pola Tabem (tekst podstawiany wprost do pola Market odrzucał, choć to samo hasło wpisane ręcznie przyjmował). Hasło idzie tylko raz, bez drugiej próby. Market po pewnym czasie wylogowuje: RetiloDo sprawdza formularz logowania przy każdym otwarciu, po kliknięciu menu i w środku raportu. Formularz potrafi wyskoczyć nad **zminimalizowanym** Marketem (makro samo go minimalizuje na koniec): główne okno zostaje wtedy na pasku zadań i nie pokazuje menu w dostępności Windows, a panel potrafi wrócić pusty. RetiloDo od 1.51 najpierw przywraca Market z paska, dopiero potem wpisuje hasło (wcześniej po 2 minutach błąd „Market nie pokazał menu”, 10023, 28.12.2026).

## Uruchamianie Marketu (RetiloDo 1.50)

Wyłączony Market makro uruchamia **skrótem z pulpitu** (użytkownika albo wspólnego), bo tylko wtedy startuje jego aktualizacja; `Forcom.Market.exe` z folderu otwiera się bez niej. Skrót musi mieć w nazwie „Market” albo „Forcom” i prowadzić do programu w `Market3` lub nazywać się po prostu „Market” / „Market 3.0”. Bez skrótu makro uruchamia program z folderu, jak wcześniej. Na start razem z aktualizacją czeka do 15 minut. Działającego Marketu makro nie zamyka, więc aktualizacja wchodzi dopiero przy następnym uruchomieniu.

**Baza Marketu jeszcze nie działa** (RetiloDo 1.59, 2.01.2027): przy starcie Market potrafi pokazać okno „Nie udało się uruchomić systemowej usługi bazy danych. Sprawdź, czy usługa OracleServiceXE nie jest wyłączona.” (`MessageBoxView`), najpewniej gdy komputer dopiero wstał. Makro zamyka okno, czeka minutę i uruchamia Market od nowa, najwyżej 5 razy, także gdy okno stało już przed makrem. Potem kończy się błędem z radą: uruchomić ponownie komputer albo zgłosić serwisowi. Samej usługi RetiloDo nie włącza, bo działa bez praw administratora. Sprawdzone na makiecie, w sklepie czeka na test.

## Import (`MarketImportService`)

- Agent wysyła plik pod kluczem `521-RRRR-MM-DD`; raport za inny dzień niż w kluczu jest odrzucany. Nowy odczyt dnia zastępuje poprzedni.
- `HourlySalesParser` sprawdza sumę klientów i sprzedaż brutto (netto + VAT z podsumowania). `PriceChangesParser`: Windows-1250, średniki (nazwa artykułu może mieć średnik).
- **Powtórzone wiersze w 517 to kolejne sztuki** z paragonu, nie duplikaty. Metoda `PRO` to promocje kasy, zapisane tylko jako suma na artykuł i dzień (`market_promo_sales`), reszta (`ZC` = zmiana ręczna) wiersz po wierszu.

## Sprzedaż trwającego dnia (V328)

- **Panel „Dzisiaj”** na pulpicie (`features/dashboard/TodayCard.tsx`, mobilnie `components/TodayCard.tsx`, `GET .../reports/today`, `DASHBOARD:VIEW` albo `SALES:VIEW`, bez marży): obrót brutto, klienci i koszyk z raportu 521 wobec tych samych pełnych godzin tydzień temu. 5 największych rejonów z Mercalys jest głębiej: w przeglądarce w raporcie „Sprzedaż dzisiaj”, mobilnie na ekranie `reports/today` (wiersz „Największe działy” na karcie). Sklep, który nie ma dzisiejszych danych ani włączonej funkcji `MARKET_REPORTS_MACRO` / `SALES_TODAY_MACRO`, nie widzi panelu (`expected`).
- **Raport „Sprzedaż dzisiaj”** (`/raporty/sprzedaz-dzisiaj`, `GET .../reports/today-sales`, artykuły podrodziny `.../articles?code=`, SALES:VIEW): rejon → rodzina → podrodzina → artykuły. Mercalys nie podaje godzin, więc z tym samym dniem tydzień temu porównuje się **udział w obrocie**, nie kwotę. Bez rejonów 90 i 91.
- **Dane** (`sales/service/TodaySalesService`): `sales_today` (jeden odczyt na sklep) i `sales_today_lines`. `SalesImportService` zapisuje tam wiersze niepełnego dnia z każdego raportu sprzedaży; do `sales` dalej nie trafiają. Nowszy odczyt zastępuje cały poprzedni, starszy plik niczego nie zmienia. Raport **samego** trwającego dnia nie zakłada wpisu w `sales_imports` (inaczej codzienna aktualizacja uznałaby sprzedaż za wgraną) i nie odświeża wszystkich danych w przeglądarkach (zdarzenie `today-sales`).
- **Makro** (`agent/service/TodaySalesMacroService`, rodzaj `SALES_TODAY`, funkcja `SALES_TODAY_MACRO`, domyślnie wyłączona, `SALES_TODAY_ENABLED`): co godzinę 7:00-23:00, 2 minuty po minucie sklepu, tylko gdy nic nie czeka i nie jest należna codzienna aktualizacja; zajęty komputer = próba co minutę, najwyżej jedno pobranie na godzinę. 3 błędy z rzędu = przerwa do jutra i push. „Pobierz teraz” w raporcie (STORE_AGENT:EDIT).
- Treść makra: `ReportSaveMacro.todaySales`, ścieżka raportu sprzedaży z dopiskiem „ dzis” (nazwa musi pasować do maski), okres wczoraj-dziś wpisywany jak w codziennej aktualizacji. Z dzisiejszą datą w obu polach makro stawało na datach (28.12.2026). Z pliku o takiej nazwie import (`ReportSaveMacro.isTodaySales`) bierze tylko trwający dzień: bez zapisu do `sales` i wpisu w `sales_imports`. Nie wymaga nowszego RetiloDo ani ARetilo.

## Raporty (SALES:VIEW)

- **Sprzedaż godzinowa** (`/raporty/sprzedaz-godzinowa`, `GET .../reports/hourly-sales?day=`): klienci, brutto i koszyk (brutto / klienci) obok tego samego dnia tydzień wcześniej. W trwającym dniu zmiana liczy się tylko z pełnych godzin.
- **Zmiany cen na kasie** (`/raporty/zmiany-cen-na-kasie`, `GET .../reports/till-price-changes?from=&to=`, najwyżej 3 miesiące): ręczne zmiany **bez papierosów** (rodzina `3901`, po EAN-ie z kartoteki i multikodów; liczba pominiętych jest podana). „Do poprawy w systemie” = ta sama zmiana na co najmniej 2 paragonach jednego dnia, z dzisiejszą ceną z kartoteki; gdy jest już taka, jaką wbijali kasjerzy, wiersz jest oznaczony jako poprawiony. Papieros, którego nie ma w kartotece, zostaje na liście.
- Nazwiska kasjerów tylko od rangi Kierownik (`StoreRankCheck.managerOrAbove`), serwer nie wysyła ich innym.

Testy: `MarketReportIntegrationTests`, `MarketReportRealFileTests` (pliki poza repozytorium). Sprzedaż trwającego dnia: `TodaySalesIntegrationTests`.
