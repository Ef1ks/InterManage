# Intermanage

Aplikacja do zarządzania sklepem Intermarché. Dane będą pochodzić głównie z plików Excel `.xlsm` i formularzy ręcznych.

## Współpraca

- Odpowiadamy po polsku.
- Rozwijamy projekt małymi krokami: najpierw fundamenty (logowanie, role, użytkownicy), moduły biznesowe (raporty, importy Excel) dopiero na prośbę.
- Funkcje projektujemy pod codzienną pracę supermarketu: sprzedaż, stany magazynowe, zamówienia, pracownicy, straty.
- Skille projektu są w `.claude/skills/` (graphify, impeccable, emil-design-eng i inne Emila Kowalskiego, w tym apple-design, taste-skill). Przy pracy nad UI korzystamy z impeccable, emil-design-eng i apple-design. **Przy każdej pracy nad aplikacją mobilną (`mobile/`) najpierw ładujemy skill `vercel-react-native-skills`** (zasady React Native i Expo, zainstalowany przez `npx skills add vercel-labs/agent-skills@vercel-react-native-skills`) i trzymamy się jego reguł; do animacji dochodzi `animate-expo`.

## Uruchomienie

```bash
docker compose up -d                       # PostgreSQL 17 na localhost:5433 (lokalny Postgres zajmuje 5432)
cd backend && ./mvnw spring-boot:run       # API na :8080, Flyway migruje schemat przy starcie
cd frontend && npm run certs              # raz: certyfikat mkcert dla lvh.me i *.lvh.me (frontend/certs, poza gitem)
cd frontend && npm run dev                 # https://intermanage.lvh.me:5173, proxy /api -> :8080 (bez certyfikatu: http)
cd backend && ./mvnw test                  # testy integracyjne (Testcontainers, wymaga Dockera)
cd backend && ./mvnw -Dbuild.dir=target-cli test   # to samo przy otwartym VS Code: IDE nie nadpisze klas w target/
cd frontend && npm run build && npm run lint
cd frontend && npm run format -- src/sciezka/Plik.tsx   # Prettier (frontend/.prettierrc.json), tylko zmienione pliki
```

Prettier formatuje tylko pliki, które zmieniamy, nigdy całego `src` naraz (stary kod ma długie linie klas, pełne formatowanie dałoby ogromny diff).

**Dane do sprawdzania:** pytania o dane (czego brakuje, co jest w bazie) sprawdzamy w bazie z `backend/.env` ze zmiennych z końcówką `_PROD` (`DB_URL_PROD`, `DB_USERNAME_PROD`, `DB_PASSWORD_PROD`), nie w lokalnym Dockerze ani w bazie z samego `DB_URL` (`intermanage` to stara kopia, np. z 27.11.2026). To baza produkcyjna (`intermanage_prod` na 192.168.33.110), więc tylko zapytania do odczytu (`select`, najlepiej w `begin read only`), bez zmian danych i bez uruchamiania na niej migracji. Przykład: `docker exec -e PGPASSWORD=… intermanage-postgres psql -h 192.168.33.110 -U intermanage_prod -d intermanage_prod -c "…"`.

Pierwsze konto właściciela tworzy `OwnerBootstrap`, gdy w bazie nie ma żadnego. Login to `OWNER_USERNAME`, hasło `OWNER_PASSWORD` (domyślnie `admin` / `admin`). Pusty `OWNER_PASSWORD` oznacza losowe hasło wypisane raz w logach backendu.

## Wdrożenie

- Produkcja: **https://retilo.app** (panel `admin.retilo.app`; dawne `intermanage.pl` zostaje w tunelu: `/api` dla starszych kolektorów, agentów i aplikacji, `http://intermanage.pl/k` instalator kolektora, reszta przekierowana regułą Cloudflare), kontener LXC w Proxmoxie (192.168.33.113). Każdy push na `main` uruchamia `.github/workflows/deploy.yml`: testy backendu, build i lint frontu, obrazy `ghcr.io/ef1ks/intermanage-backend` i `-frontend` (tag = sha commita i `latest`), potem Tailscale (subnet router na hoście Proxmox `pve`, `--accept-routes`) + SSH na 192.168.33.113 i `docker compose pull && up -d` w `/opt/intermanage`. **Commit na main to wdrożenie.**
- **Beta: https://beta.intermanage.pl**, gałąź `beta` (zmiany najpierw tam, potem merge do `main`). Ten sam workflow wdraża ją do `/opt/intermanage-beta` na tym samym LXC (`deploy/docker-compose.beta.yml`, tag obrazu `beta`, osobny tunel Cloudflare, osobna baza `intermanage_beta`, kopia produkcji skryptem `deploy/beta-refresh-db.sh`). Beta nie ma zadań w tle (KSeF, MEA, kopie, raporty kasowe, push, makra serwera) ani maili, bo KSeF i portal MEA liczą limity na NIP i adres IP produkcji. Konfiguracja: `deploy/README.md`, sekcja 8.
- Stos: `deploy/docker-compose.yml` (backend, `web` = nginx z buildem frontu i proxy `/api`, cloudflared). PostgreSQL stoi w osobnym LXC (192.168.33.110), produkcja ma własną bazę `intermanage_prod` (lokalna praca nie może jej migrować), połączenie (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`) jest w `.env`. Ruch z internetu idzie przez Cloudflare Tunnel, więc HTTPS kończy się w Cloudflare, a nginx podaje backendowi `X-Forwarded-Proto: https`. Sekrety w `/opt/intermanage/.env` (wzór `deploy/.env.example`). Przygotowanie serwera i sekrety GitHuba: `deploy/README.md`.
- Dockerfile: `backend/Dockerfile` (Maven → JRE 25) i `frontend/Dockerfile` (Vite → nginx, `frontend/nginx.conf`). `backend/.dockerignore` wpuszcza tylko `pom.xml` i `src/main`, żeby klucze KSeF i raporty z dysku nie trafiły do obrazu.

## Architektura

- **backend/**: Spring Boot 4.1, Java 25, Spring Security 7, JPA + Flyway (`src/main/resources/db/migration`), Jackson 3 (`tools.jackson`), MapStruct. Schemat zmieniamy tylko migracjami (`ddl-auto=validate`).
  - Pakiety według modułów, w każdym te same warstwy: `com.intermanage.backend.<moduł>.<warstwa>`. Moduły: `auth` (logowanie, użytkownicy, role, uprawnienia, aktywacja; tu też `security` i `config/SecurityConfig`), `store` (sklepy i sklepy zaprzyjaźnione), `product` (kartoteka, jej import i multikody, połączenia artykułów różnych sklepów), `document` (dokumenty, korekty, gratisy, raport przyjęć, powiązania z fakturami KSeF), `supplier`, `nomenclature`, `sales`, `deliorder` (zamówienie garmażu), `deliprice` (kalkulator cen garmażu), `deliproduction` (karty produkcji garmażu), `pricecheck` (raport zakupu bazowego poza bazą), `promotion` (lista promocji, skuteczność, ustawianie promocji), `dataentry` (wprowadzanie nowych artykułów z faktur, propozycje AI), `ksef`, `mail` (kolejka i wysyłka maili dla wszystkich modułów), `meat` (zakup mięsa z dokumentów WZ), `bakery` (weryfikacja piekarni: WZ kontra faktura z korektami i bon), `stocktake` (weryfikacja inwentury przed zamknięciem), `backup` (kopia zapasowa bazy na Dysk Google), `basedelivery` (dostawa z bazy i kody MEA, „Wprowadź całą dostawę”), `produce` (Kontrola cen zakupów świeżych), `leaflet` (opracowanie gazetki), `importguide` (instrukcje do raportów w Imporcie danych), `staff` (pracownicy firmy, wspólne działy i stanowiska, godziny pracy, kadry), `admin` (panel administratora: logowanie z kodem TOTP, `AdminSession` w `auth/security`), `gus` (dane firmy po NIP-ie z rejestru REGON), `download` (strona „Do pobrania”: programy dla pracowników, np. AutoJob), `collector` (kolektory: parowanie i plik kartoteki), `cadtop` (plan cadencier i pliki TOP z portalu), `plucard` (Karta PLU ze zdjęcia etykiety), `portal` (raporty ze stron WWW portalu Grupy Muszkieterów przez agenta sklepu), `loyalty` (wierność liczona na bieżąco i raport wierności z portalu), `offer` (oferty hurtowni z maili na skrzynkę ofert), `assistant` (Asystent AI: czat, w którym model odpowiada przez narzędzia aplikacji), `newarticle` (założenie kartoteki z propozycji asystenta, z kaucją albo PLU), `common` (wspólne: `exception`, `config/SchedulingConfig`, `component`: `XlsxReader`, `XlsxWriter`, `XlsReader` (stary .xls, BIFF8 w kontenerze OLE, bez POI), `XlsWriter`, `PdfFonts`, `PdfCells` (napisy z PDF-ów z pozycjami), `PdfBarcodes` (EAN / Code 128 na wydrukach), `SecretCipher`, `ReportText` do nagłówków raportów, `Nip`). Warstwy: `controller` (REST), `service` (logika, transakcje), `repository` (`JpaRepository`), `entity` (encje JPA i enumy zapisywane w bazie), `dto` (rekordy request/response), `mapper` (MapStruct), `component` (pozostałe beany: parsery raportów, PDF, klient KSeF, mailer, bootstrap). Ścieżki typu `component/X` niżej są względne do modułu. Kod używany przez kilka modułów idzie do `common`, nie do modułu, który akurat go ma; moduł może korzystać z publicznych klas innego (np. `document` z `ksef`), ale nie z ich metod pakietowych. Testy są w pakiecie głównym.
  - Encja → DTO tylko przez mappery MapStruct (`@Mapper`, domyślnie bean Springa). Niezmapowane pole DTO to błąd kompilacji (`unmappedTargetPolicy=ERROR`). DTO nie mają statycznych `from()`.
  - Dostęp do bazy przez repozytoria JPA, bez `JdbcTemplate`. Encje zapisywane masowo (produkty) biorą id z sekwencji z `allocationSize = 50`, bo przy `IDENTITY` Hibernate nie grupuje INSERT-ów. `BigDecimal` w encji zawsze z `precision`/`scale` jak w migracji, inaczej Hibernate zaokrągli do 2 miejsc.
- **frontend/**: Vite + React 19 + TS, shadcn/ui (wariant base-nova, czyli **Base UI, nie Radix**: zamiast `asChild` jest `render={<Button />}`, `Select` dostaje `items` do wyświetlania etykiet), Tailwind 4, react-router 7, react-hook-form.
  - **TanStack Query** trzyma wszystkie dane z API (w tym zalogowanego użytkownika: `useMe`). Po każdej udanej mutacji `MutationCache` w `lib/query-client.ts` unieważnia wszystkie zapytania (te na ekranie pobierają się od razu), bo zmiana jednego modułu często zmienia inne i inne sklepy. Wyłącza to `meta: { invalidates: false }`: pobieranie plików, podgląd bez zapisu i mutacje, które same podmieniają swoje dane (szybkie zmiany formularza garmażu; wtedy hook sam unieważnia to, co trzeba). **Redux** służy tylko do stanu UI (`store/uiSlice.ts`) i niewysłanych szkiców (`store/deliOrderDraftSlice.ts`: zamówienie garmażu per sklep + dostawca, zostaje po wyjściu z zakładki i odświeżeniu strony dzięki kopii w localStorage, znika po wysłaniu albo wyczyszczeniu). Danych z serwera nie kopiujemy do Reduxa.
  - `DialogContent` ma szerokość `calc(100% - 2rem)` (klasa `sm:max-w-*` to tylko górny limit) i przewija się, gdy jest wyższe od ekranu. `MultiComboboxField` zostaje otwarty po zaznaczeniu i ma stopkę „Gotowe”.
- Formularze składamy z `components/form` (`Form`, `TextField`, `SelectField`, `MultiComboboxField` (wielokrotny wybór z wyszukiwarką, np. sklepy), `NomenclatureTreeField` (filtr nomenklatury drzewem: rejon obejmuje swoje rodziny, odznaczenie dziecka zostawia rodzeństwo), `SwitchField`, `SegmentedField`, `TimeField` (godzina z własnego okienka, bez systemowego `type="time"`), `FormActions`, `FormNote`). Pola mają pływającą etykietę. `Button` ma `loading` i rozmiar `xl` dla głównej akcji. Nie składamy pól ręcznie z `Input` + `Label`.
  - Od 1280 px i 1600 px rośnie bazowy rem (`index.css`), więc cały interfejs powiększa się proporcjonalnie. Rozmiary podajemy w klasach Tailwinda (rem), nie w px.
  - **Wczytywanie danych:** blok czekający na dane to `components/LoadingPanel` (`<LoadingPanel className="h-72 rounded-xl" />`, wysokość jak treść, żeby strona nie skakała): przesuwający się refleks (`loading-shimmer` w `index.css`, sam transform) i po 350 ms kółko z napisem „Wczytuję dane…”; przy ograniczonym ruchu (np. wyłączone animacje w Windows) refleks stoi, a kółko kręci się wolniej (zatrzymane wyglądało na zawieszone). Mniejsze zaślepki tekstu i wierszy (`TableSkeletonRows`) mają samą klasę `loading-shimmer` zamiast `animate-pulse bg-muted`; pulsującego szarego prostokąta nie używamy.
  - **Ciemny motyw** (`next-themes`, klasa `.dark` na `<html>`, domyślnie jak w systemie, wybór w menu użytkownika: Jasny / Ciemny / Jak w systemie, `lib/theme.ts`, klucz `intermanage.theme` w localStorage; skrypt w `index.html` ustawia klasę przed pierwszym malowaniem). Zmiana przenika przez View Transitions (220 ms, bez przy ograniczonym ruchu). Kolory bierzemy z tokenów (`bg-card`, `bg-muted`, `text-muted-foreground`…), a kolor z palety Tailwinda (np. `bg-amber-100 text-amber-950`) zawsze z wariantem `dark:` (np. `dark:bg-amber-950/60 dark:text-amber-100`). W ciemnym głębię daje jaśniejsza warstwa: `background` (menu, nagłówek) < `card` < `popover` (okna, listy). Pola pisane ręcznie z `border-input bg-background` dostają `dark:bg-input/30` jak `Input`. Logo retilo (`components/RetiloLogo`) samo zmienia kolory z motywem.
  - **Paleta retilo** (tokeny w `index.css`, jasny / ciemny): tło widoku `background` (#F8F9FA / #111315), powierzchnia `card` (karty, tabele, menu), `muted` do hoverów i tła pól, `muted-foreground` tekst pomocniczy, `faint-foreground` wyciszony (placeholdery, metadane), `primary` główne przyciski (czarny / jasny, `hover:bg-primary-hover`), stany `success`, `warning`, `info`, `destructive`. Czerwień marki (`bg-brand`, `text-brand`, `brand-hover`) tylko dla znaku firmowego, aktywnych wskaźników i liczników powiadomień, nigdy dla przycisków (czerwony = błąd lub usuwanie).
  - Wszystkie żądania idą przez `lib/api.ts`, który obsługuje CSRF i zamienia ProblemDetail na `ApiError`. Błędy pól mapujemy przez `applyServerErrors`.

## Uwierzytelnianie i uprawnienia

- Bezstanowo: JWT (HS256, `JwtService`) w ciasteczku `AUTH_TOKEN` (HttpOnly, SameSite=Lax), bez sesji HTTP. Do tego CSRF w trybie SPA (`XSRF-TOKEN` → nagłówek `X-XSRF-TOKEN`), bo ciasteczko z tokenem przeglądarka wysyła sama. Bez CORS, bo front i API stoją na jednym originie.
- Klucz podpisu: `JWT_SECRET` (min. 32 znaki). Bez niego klucz losowany jest przy starcie, więc restart backendu wylogowuje wszystkich. Ważność tokenu: `AUTH_TOKEN_TTL` (domyślnie 8h, ciasteczko sesyjne, znika po zamknięciu przeglądarki), a z „Nie wylogowuj mnie” przy logowaniu (`rememberMe`, claim `rm`) `AUTH_REMEMBER_ME_TTL` (domyślnie 30 dni, trwałe ciasteczko). Token starszy niż `AUTH_TOKEN_REFRESH_AFTER` (1 min, często, bo z czasu odnowienia backend wie o bezczynności) `JwtAuthenticationFilter` wymienia przy żądaniu na nowy z tym samym `rm` (poza wylogowaniem), więc wygasa dopiero po takiej przerwie w korzystaniu; zmiana hasła zachowuje `rm`. Na HTTPS ustaw `AUTH_COOKIE_SECURE=true`.
- Logowanie: `POST /api/auth/login` (JSON `{username, password}`, ustawia ciasteczko), wylogowanie: `POST /api/auth/logout` (czyści ciasteczko), bieżący użytkownik: `GET /api/auth/me`.
- **Właściciel aplikacji** (rola globalna `roles.owner = true`, przełącznik „Właściciel aplikacji” w Użytkownikach): wszystkie uprawnienia we wszystkich sklepach i ustawienia firmy, stoi ponad hierarchią każdego sklepu; musi zostać co najmniej jeden aktywny właściciel. Każde inne konto ma rolę globalną „Konto sklepu” (`roles.system_key = 'ACCOUNT'`, bez uprawnień), a uprawnienia daje mu **ranga w każdym sklepie** (niżej, Hierarchia sklepu).
- Uprawnienia działają per kategoria narzędzi (`PermissionCategory`) z poziomem `VIEW` lub `EDIT` (EDIT obejmuje VIEW). Authorities Spring Security: `ROLE_OWNER`, `STORE:ADMIN` (Aderon sklepu z adresu), `TASKS:ASSIGN` oraz `KATEGORIA:POZIOM`, np. `SALES:VIEW`. **Uprawnienia liczą się dla sklepu z adresu żądania:** `JwtAuthenticationFilter` bierze sklep z `/api/stores/{id}/…` i daje konto z uprawnieniami jego rangi w tym sklepie (`AppUserPrincipal.forStore`), więc `@PreAuthorize("hasAuthority('SALES:VIEW')")` i sprawdzenia w serwisach działają bez zmian; żądanie bez sklepu w adresie ma sumę uprawnień ze wszystkich sklepów konta. Rzeczy, które w sklepie robił tylko właściciel (ścieżki folderów, symulator odbić, usuwanie pracowników, wszystkie zadania sklepu), robi też Aderon (`Access.STORE_ADMIN`, `AppUserPrincipal.administers()`); `/api/settings/**` zostaje tylko dla właściciela. Front: `useMe` podaje konto w bieżącym sklepie (`inStore`: `permissions` = `storePermissions[sklep]`, `roleName` = ranga, `canAssignTasks`), więc `hasPermission`, `useCan` i menu działają według sklepu z przełącznika; aplikacja mobilna tak samo (`lib/auth.tsx`).

### Zasady uprawnień

- **Zasady uprawnień** (wspólne wyrażenia w `auth/security/Access`, sprawdza je `PermissionRulesIntegrationTests`), żeby pracownik na stanowisku mógł wykonać całą swoją pracę bez dokładania kolejnych kategorii:
  - **VIEW = praca narzędziem**: przeglądanie, wyszukiwanie, podpowiedzi (np. kandydaci do przypięcia), wydruki i pliki dla programu sklepu. **Odczyt nigdy nie wymaga EDIT**; wyjątki to dane kont (`/staff/accounts`, `/staff/roles`, `/staff/login-suggestion`) i konfiguracja połączeń i urządzeń (`/ksef/settings`, `/staff/time/settings`).
  - **EDIT** zmienia wspólne dane i ustawienia narzędzia (przypięcia, statusy, słowniki, ustawienia).
  - **Narzędzie wymaga tylko swojej kategorii.** Dane innych modułów potrzebne w tej pracy dostaje przez własne uprawnienie: faktury KSeF (lista, PDF, XML, bon) czyta `KSEF_INVOICES`, `DATA_ENTRY`, `DOCUMENTS` albo `SALES` (`KsefController.READ`), wczytanie faktury do tabeli, przypinanie i porównanie faktur przy dokumencie oraz weryfikacja piekarni nie wymagają `KSEF_INVOICES` ani `DOCUMENTS`. `KSEF_INVOICES` zostaje dla samej listy faktur, pobierania z KSeF, oznaczeń i połączenia.
  - **Słowniki** (`Access.STORE`: każdy z dostępem do sklepu, bez względu na rolę): wyszukiwarka kartoteki (`GET /products`, też `/deli-order/products`), lista i karta dostawców, nomenklatura (`/reports/nomenclatures`), sklepy zaprzyjaźnione (`GET /partners`), zaokrąglanie cen; GUS po NIP-ie dla każdego zalogowanego. Zmiana słownika dalej wymaga EDIT swojego narzędzia.
  - **Karta artykułu** (`Access.ARTICLE_STATS`: `SALES`, `INVENTORY` albo `DATA_ENTRY`, VIEW): `/reports`, `/reports/articles/{itm8}/**`, wykres artykułu (`/reports/sales-history` z `itm8`; bez niego tylko `SALES`), historia cen. Front: `useCanSeeArticleStats`.
- `JwtAuthenticationFilter` (własny filtr, celowo nie `oauth2ResourceServer`, bo ten wyłącza CSRF dla żądań z tokenem) przy każdym żądaniu wczytuje użytkownika z tokenu z bazy, więc zmiany ról działają od razu. Token niesie `session_version` (claim `sv`): blokada konta albo zmiana hasła unieważnia wcześniej wydane tokeny.
- `/api/settings/**` jest dostępne tylko dla właściciela.
- Hierarchia sklepu (rangi w każdym sklepie, Aderon, kto pod kim) i szczegóły kont: `docs/moduly/uwierzytelnianie.md`.

### Nowy moduł / kategoria narzędzi

1. Dodaj stałą w `backend/.../entity/PermissionCategory.java`. Nazwa stałej ląduje w bazie, więc istniejących nie zmieniamy.
2. Dodaj ścieżkę i ikonę w `frontend/src/features/tools/categories.ts` (`TOOL_ROUTES`) oraz typ w `lib/types.ts`, a narzędzie przypisz do grupy menu w `components/layout/navigation.tsx` (`GROUPS`).
3. Zabezpiecz endpointy: `@PreAuthorize("hasAuthority('SALES:VIEW')")` dla każdego odczytu (także podpowiedzi i wyszukiwarek), `'SALES:EDIT'` dla zmian; słowniki przez `Access.STORE`. Nie dokładaj wymogu innej kategorii, gdy narzędzie potrzebuje jej danych w swojej pracy (patrz „Zasady uprawnień”). We froncie używaj `useCan(category, level)` / `<RequireAuth permission={...}>`. Każdy nowy endpoint dostaje opis w `backend/src/main/resources/admin/request-descriptions.txt` (logi panelu administratora; pilnuje test).
4. Dane sklepu idą pod `/api/stores/{storeId}/...` i do uprawnienia dokładamy `and @storeAccess.canAccess(authentication, #storeId)`. We froncie bierz sklep z `useCurrentStore()`, a jego id dodawaj do ścieżki i klucza zapytania.

## Dokumentacja modułów

Szczegóły modułów są w `docs/moduly/`, żeby nie ładować ich do każdej sesji. **Przed pracą nad modułem przeczytaj jego plik** (i pliki modułów, z których korzysta), a po zmianie zachowania modułu **aktualizuj jego plik, nie ten** (`CLAUDE.md` trzyma tylko zasady wspólne). Nowy moduł = nowy plik i wiersz poniżej. Odwołania „patrz X” w plikach wskazują sekcję o tej nazwie w którymś z nich.

- Pulpit: `docs/moduly/pulpit.md`
- Panel administratora (admin.retilo.app, logowanie z kodem z aplikacji, plan kroków): `docs/moduly/panel-administratora.md`
- Aplikacja mobilna: `docs/moduly/aplikacja-mobilna.md`
- Kiosk czasu pracy: `docs/moduly/kiosk.md`
- Kolektory: `docs/moduly/kolektory.md`
- Agent sklepu: `docs/moduly/agent-sklepu.md`
- Maile: `docs/moduly/maile.md`
- Kopia zapasowa: `docs/moduly/kopia-zapasowa.md`
- Do pobrania: `docs/moduly/do-pobrania.md`
- Sklepy: `docs/moduly/sklepy.md`
- Pracownicy: `docs/moduly/pracownicy.md`
- Kadry: `docs/moduly/kadry.md`
- Grafik: `docs/moduly/grafik.md`
- Czas pracy: `docs/moduly/czas-pracy.md`
- Raport kasowy: `docs/moduly/raport-kasowy.md`
- Importy raportów (Import raportu produktów, Strona Importu danych, Multikody i lista promocji, Ceny z kasy (pliki TRACEART), Nomenklatura i sprzedaż (V24)): `docs/moduly/importy.md`
- Zamówienie garmażu: `docs/moduly/zamowienie-garmazu.md`
- Dokumenty: `docs/moduly/dokumenty.md`
- Raporty sprzedaży: `docs/moduly/raporty-sprzedazy.md`
- Magazyn i inwentura (Magazyn i produkty, Weryfikacja inwentury): `docs/moduly/magazyn.md`
- Zakup mięsa: `docs/moduly/zakup-miesa.md`
- Produkcja (garmaż, rzeźnia, kalkulator cen) (Karty produkcji garmażu, Karty HACCP rzeźni, Receptury rzeźni, Kalkulator cen garmażu (Receptury kuchni)): `docs/moduly/produkcja.md`
- Faktury KSeF: `docs/moduly/ksef.md`
- Wprowadzanie danych: `docs/moduly/wprowadzanie-danych.md`
- Zwroty do dostawcy: `docs/moduly/zwroty-do-dostawcy.md`
- Oferty hurtowni (oferty z maili przez IMAP, zdjęcia po EAN-ie, porównanie z kartoteką): `docs/moduly/oferty-hurtowni.md`
- Przyjęcie dostaw (zgłoszenie z telefonu, Nowe dostawy, automatyczne wprowadzanie; plan): `docs/moduly/przyjecie-dostaw.md`
- Mapa sklepu i daty ważności: `docs/moduly/mapa-sklepu.md`
- Weryfikacja piekarni: `docs/moduly/weryfikacja-piekarni.md`
- Dostawa z bazy i kody MEA: `docs/moduly/dostawa-z-bazy.md`
- Kontrola cen zakupów świeżych (dawne Zakupy warzyw: ceny warzyw i mięsa z lady z dostaw z bazy i faktur, ceny w innych sklepach): `docs/moduly/kontrola-cen-swiezych.md`
- MEA i cadencier (Moduł MEA (portal Grupy Muszkieterów), Plan cadencier i pliki TOP): `docs/moduly/mea.md`
- Raporty z portalu Grupy Muszkieterów (strony WWW przez agenta: incydenty, wierność, utrzymywanie cen): `docs/moduly/portal.md`
- Gazetka i promocje (Opracowanie gazetki, Ustawianie promocji): `docs/moduly/promocje.md`
- Pliki PROTO i pliki dla programu sklepu: `docs/moduly/pliki-proto.md`
- Karta PLU ze zdjęcia etykiety (i PLU na kodach priorytetowych): `docs/moduly/karta-plu.md`
- Czat: `docs/moduly/czat.md`
- Zgłoszenia poprawek: `docs/moduly/zgloszenia.md`
- Zużycie AI: `docs/moduly/zuzycie-ai.md`
- Asystent AI (czat z pytaniami o sprzedaż, zakupy i marżę przez narzędzia aplikacji): `docs/moduly/asystent-ai.md`
- Dziennik sklepu: `docs/moduly/dziennik-sklepu.md`
- Lista zmian (Ustawienia → Lista zmian, uzupełniana przy każdej zmianie): `docs/moduly/lista-zmian.md`
- Szczegóły interfejsu (menu, historia powiadomień, HowTo, animacja startowa, Liquid Glass, zapis do folderu, kolejka plików sklepu, powrót i przewinięcie, okna): `docs/moduly/frontend.md`
- Hierarchia sklepu (rangi, Aderon, przesyłanie hierarchii) i konta (usuwanie, zaproszenia, zdjęcia, R2, przełączanie kont, PIN, blokady, limity zapytań, nagłówki): `docs/moduly/uwierzytelnianie.md`

## Konwencje

- **Lista zmian przy każdej zmianie:** zmiana widoczna dla pracowników (aplikacja, mobilna, panel administratora, RetiloDo, ARetilo, kolektor) dostaje wpis w `frontend/src/features/changelog/entries.ts` w tym samym commicie; cofnięta lub poprawiona przed wdrożeniem = wpis usunięty lub poprawiony. Zasady: `docs/moduly/lista-zmian.md`.

- **Marża w całym programie jest liczona od sprzedaży brutto, jak w Mercalys** (raporty sprzedaży i dokumentów z systemu sklepu tak ją podają): zysk netto (sprzedaż netto − zakup netto) / sprzedaż brutto, np. zakup 2,49 zł, VAT 5%, sprzedaż 3,49 zł = 23,89%. Wzory: backend `common/component/Margin` (`percent`, `targetPurchase`, `salePrice`), z sum `Percent.of(marża, sprzedaż brutto)`; front `lib/margin.ts` (`marginOf`, `marginShare`, `salePriceFor`). Nowy wzór marży korzysta z nich, nie liczy od netto.
- **Numer sklepu z raportu porównujemy bez zer wiodących** (`Store.hasNumber`, `Store.sameNumber`; raporty sklepu 09575 podają 9575), nigdy przez `equals` z `store.getNumber()`.
- **Numer sklepu z nagłówka raportu jest wymagany** przy imporcie listy promocji, raportu dokumentów i inwentury (bez niego 400, inny sklep 409; sprawdzone na prawdziwych plikach w `ReportStoreNumberRealFileTests` i `StocktakeRealFileTests`). Kartoteka, multikody, dostawcy, sprzedaż, nomenklatura i cadencier jeszcze przyjmują raport bez odczytanego numeru: wymóg dołożyć dopiero po sprawdzeniu parsera na prawdziwym pliku, żeby nie zablokować codziennych importów.
- **Aktualność danych z raportów:** każdy import zapisuje datę wygenerowania raportu (`report_generated_at`). Raport jest aktualny tylko w dniu wygenerowania; inaczej pokazujemy „Nieaktualne · wymaga wgrania” (`components/ReportFreshness`, `lib/report-freshness.ts`).
- **Nic w aplikacji nie jest usuwane bezpowrotnie.** Usuwanie to znacznik (kiedy, kto), który da się cofnąć: toast z „Przywróć” od razu, a później z logów. Nowe funkcje projektujemy od razu tak; `repository.delete(...)` tylko dla danych technicznych (np. zużyte tokeny aktywacji).

- **Statystyki przy każdym artykule:** wiersz z artykułem (nazwa, ITM8) dostaje `features/sales/ArticleStatsButton`: ikonka otwiera okno `SalesChartDialog` w bieżącym sklepie (kartoteka, wykres, dostawy, protokoły), z własnym stanem, bez podpinania okna na stronie, i zagnieżdża się w oknie, z którego ją otwarto. Widzi ją `SALES:VIEW`, `INVENTORY:VIEW` albo `DATA_ENTRY:VIEW` (`useCanSeeArticleStats`, w API `Access.ARTICLE_STATS`). `foreign`: artykuł z innego sklepu (MM, formularz dostawcy), wtedy lokalny ITM8 `99…` nie ma przycisku, bo u nas to inny towar. `skipTab`: wiersz z polem ilości, Tab ma chodzić po polach. Krótki ITM8 (plik bazy) jest dopełniany do 13 cyfr, ale gdy wiersz ma artykuł z kartoteki, podajemy jego ITM8.
- **Końce linii LF** w repo i na dysku (`.gitattributes`: `* text=auto eol=lf`, wyjątek `.cmd` i `.bat` z CRLF), także na Windowsie przy `core.autocrlf=true`. Nowe i zmieniane pliki zapisujemy z LF; plik z CRLF na dysku daje przy commicie ostrzeżenie „CRLF will be replaced by LF”.
- Komunikaty dla użytkownika (walidacja, błędy, UI) piszemy po polsku, kod i identyfikatory po angielsku.
- Ścieżki we froncie po polsku (`/ustawienia/role`, `/raporty`), API po angielsku (`/api/settings/roles`).
- **Zaznaczanie przeciągnięciem** (`lib/use-checkbox-drag-select.ts`, włączone raz w `AppLayout`): na każdym polu wyboru (natywnym albo `role="checkbox"`, też w oknach) wciśnięcie myszy i przeciągnięcie w górę lub w dół ustawia pola mijanych wierszy na stan przeciwny do pierwszego, przez `click()`, więc komponent nic nie musi robić. Zakres: `[data-drag-select-scope]`, tabela, lista albo okno, bez pól z `thead`; `data-drag-select="off"` wyłącza (lista z własnym przeciąganiem, np. okno wczytywania faktur).
- Pole wyszukiwania zapamiętane w adresie (`?szukaj=`) bierze `lib/use-search-param-text.ts` (`useSearchParamText`: własny stan pola, do adresu po 250 ms, zmiana adresu z zewnątrz wraca do pola). Pole sterowane prosto z adresu gubiło znaki przy skanowaniu kodu.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

Rules:
- When graphify-out/graph.json exists, run `graphify query "<question>"` before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. Read raw files only for lines the graph or an earlier read already located. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.
