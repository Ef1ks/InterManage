# Intermanage

Aplikacja do zarządzania sklepem Intermarché. Dane pochodzą głównie z plików Excel `.xlsm` i formularzy ręcznych.

Ten plik ma tylko zasady potrzebne w większości zadań. Szczegóły są w plikach niżej: **przeczytaj właściwy, zanim zaczniesz pracę w danym obszarze**, i tam dopisuj nowe szczegóły, nie tutaj.

| Praca nad | Najpierw przeczytaj |
|---|---|
| konkretnym modułem | `docs/moduly/<moduł>.md` (lista niżej) |
| kodem backendu, importem raportu | `docs/zasady-backend.md` |
| interfejsem w `frontend/` | `docs/zasady-frontend.md` |
| endpointem, uprawnieniami, logowaniem, nowym modułem | `docs/zasady-uprawnien.md` |
| wdrożeniem, serwerem, Dockerem, betą | `docs/wdrozenie.md` |

## Współpraca

- Odpowiadamy po polsku.
- Rozwijamy projekt małymi krokami, moduły biznesowe (raporty, importy Excel) dopiero na prośbę.
- Funkcje projektujemy pod codzienną pracę supermarketu: sprzedaż, stany magazynowe, zamówienia, pracownicy, straty.
- Przy pracy nad UI korzystamy ze skilli impeccable, emil-design-eng i apple-design. **Przy każdej pracy nad aplikacją mobilną (`mobile/`) najpierw ładujemy skill `vercel-react-native-skills`** i trzymamy się jego reguł; do animacji dochodzi `animate-expo`.
- **Ustalenia zawsze przez grill me:** gdy ustalamy nową funkcję, zmianę zachowania albo plan, przed kodem ładujemy skill `grilling` (użytkownik wywołuje go też przez `/grill-me`) i dopytujemy rundami, z rekomendowaną odpowiedzią przy każdym pytaniu, aż użytkownik potwierdzi wspólne ustalenia. Fakty sprawdzamy sami w kodzie i dokumentacji, pytamy tylko o decyzje. Nie dotyczy prostych poleceń i poprawek, w których nie ma czego ustalać.
- **Po każdej zmianie w `frontend/` sprawdzamy wynik w przeglądarce** skillem `agent-browser`, zanim powiemy, że gotowe (kroki: „Sprawdzanie w przeglądarce” w `docs/zasady-frontend.md`).
- Nowych skilli szukamy skillem `find-skills`; instalujemy dopiero po zgodzie użytkownika.
- **Commit na `main` to wdrożenie na produkcję.** Zmiany idą najpierw na gałąź `beta`.

## Uruchomienie

```bash
docker compose up -d                       # PostgreSQL 17 na localhost:5433 (lokalny Postgres zajmuje 5432)
cd backend && ./mvnw spring-boot:run       # API na :8080, Flyway migruje schemat przy starcie
cd frontend && npm run certs              # raz: certyfikat mkcert dla lvh.me i *.lvh.me (frontend/certs, poza gitem)
cd frontend && npm run dev                 # https://intermanage.lvh.me:5173, proxy /api -> :8080 (bez certyfikatu: http)
cd backend && ./mvnw test                  # testy integracyjne (Testcontainers, wymaga Dockera)
cd backend && ./mvnw -Dbuild.dir=target-cli test   # to samo przy otwartym VS Code: IDE nie nadpisze klas w target/
cd frontend && npm run build && npm run lint
cd frontend && npm run format -- src/sciezka/Plik.tsx   # Prettier: tylko zmienione pliki, nigdy całe src
```

**Dane do sprawdzania:** pytania o dane (czego brakuje, co jest w bazie) sprawdzamy w bazie z `backend/.env` ze zmiennych z końcówką `_PROD` (`DB_URL_PROD`, `DB_USERNAME_PROD`, `DB_PASSWORD_PROD`), nie w lokalnym Dockerze ani w bazie z samego `DB_URL` (`intermanage_beta` to beta, na niej robimy testy). To baza produkcyjna (`intermanage_prod` na 10.77.33.101), więc tylko zapytania do odczytu (`select`, najlepiej w `begin read only`), bez zmian danych i bez uruchamiania na niej migracji. Przykład: `docker exec -e PGPASSWORD=… intermanage-postgres psql -h 10.77.33.101 -U intermanage_prod -d intermanage_prod -c "…"`.

## Architektura w skrócie

- **backend/**: Spring Boot 4.1, Java 25, Spring Security 7, JPA + Flyway, Jackson 3 (`tools.jackson`), MapStruct. Pakiety `com.intermanage.backend.<moduł>.<warstwa>` (`controller`, `service`, `repository`, `entity`, `dto`, `mapper`, `component`); kod wspólny dla kilku modułów idzie do `common`.
  - Schemat zmieniamy tylko migracjami (`src/main/resources/db/migration`, `ddl-auto=validate`).
  - Encja → DTO tylko przez mappery MapStruct, baza tylko przez repozytoria JPA, bez `JdbcTemplate`. `BigDecimal` w encji zawsze z `precision`/`scale` jak w migracji.
- **frontend/**: Vite + React 19 + TS, Tailwind 4, react-router 7, react-hook-form, shadcn/ui na **Base UI, nie Radix** (zamiast `asChild` jest `render={<Button />}`).
  - Dane z API trzyma TanStack Query, Redux tylko stan UI i niewysłane szkice. Żądania idą przez `lib/api.ts`.
  - Formularze składamy z `components/form`, nie z `Input` + `Label`. Rozmiary w klasach Tailwinda (rem), nie w px.
  - Kolory z tokenów (`bg-card`, `text-muted-foreground`…), kolor z palety zawsze z wariantem `dark:`. Czerwień marki nigdy dla przycisków.

## Uprawnienia w skrócie

- Uprawnienia działają per moduł (`PermissionCategory`: każda pozycja menu i każdy raport) z poziomem `VIEW` (Użytkowanie) lub `EDIT` (Zarządzanie) i liczą się dla sklepu z adresu. Dane sklepu są pod `/api/stores/{storeId}/...`.
- Każdy endpoint ma `@PreAuthorize("hasAuthority('REPORT_TOP_SALES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")`. **Odczyt nigdy nie wymaga EDIT** (wyjątki w `docs/zasady-uprawnien.md`), EDIT jest do zmian wspólnych danych i ustawień.
- Narzędzie wymaga tylko swojego modułu; słowniki przez `Access.STORE`, karta artykułu przez `Access.ARTICLE_STATS`. `/api/settings/**` jest tylko dla właściciela.
- Każdy nowy endpoint dostaje opis w `backend/src/main/resources/admin/request-descriptions.txt` (pilnuje test).

## Dokumentacja modułów

**Przed pracą nad modułem przeczytaj jego plik** w `docs/moduly/` (i pliki modułów, z których korzysta), a po zmianie zachowania modułu **aktualizuj jego plik, nie ten**. Nowy moduł = nowy plik, nazwa na liście poniżej i wiersz w `docs/moduly/README.md` (spis z opisami). Odwołania „patrz X” w plikach wskazują sekcję o tej nazwie w którymś z nich.

Pliki: `agent-sklepu`, `aplikacja-mobilna`, `asystent-ai`, `czas-pracy`, `czat`, `do-pobrania`, `dokumenty`, `dostawa-z-bazy` (i kody MEA), `dziennik-sklepu`, `frontend` (menu, powiadomienia, okna, zapis do folderu), `grafik`, `importy` (wszystkie importy raportów), `inwentaryzacja` (trwająca inwentura, wczytywanie list do Mercalys), `kadry`, `karta-plu`, `kiosk`, `kolektor-android` (Zebra), `kolektory`, `kontrola-cen-swiezych` (warzywa, mięso z lady), `kopia-zapasowa`, `ksef`, `lista-zmian`, `magazyn` (i inwentura), `maile`, `mapa-sklepu` (i daty ważności), `market` (program kasowy: sprzedaż godzinowa, zmiany cen na kasie), `mea` (i cadencier), `mm-miedzy-sklepami` (wydanie, liczenie, różnice), `oferty-hurtowni`, `panel-administratora`, `pliki-proto` (pliki dla programu sklepu), `portal` (raporty z portalu GM), `pracownicy`, `produkcja` (garmaż, rzeźnia, kalkulator cen), `promocje` (i gazetka), `przyjecie-dostaw`, `pulpit`, `raport-kasowy`, `raporty-sprzedazy`, `sklepy`, `uwierzytelnianie` (hierarchia sklepu, konta), `weryfikacja-piekarni`, `wprowadzanie-danych`, `wyglad-i-nazwy` (menu, kafelki i nazwy ustawiane przez właściciela), `zakup-miesa`, `zamowienie-garmazu`, `zamowienie-warzyw`, `zgloszenia`, `zuzycie-ai`, `zwroty-do-dostawcy`.

## Konwencje

- **Lista zmian przy każdej zmianie:** zmiana widoczna dla pracowników (aplikacja, mobilna, panel administratora, RetiloDo, ARetilo, kolektor) dostaje wpis w `frontend/src/features/changelog/entries.ts` w tym samym commicie; cofnięta lub poprawiona przed wdrożeniem = wpis usunięty lub poprawiony. Zasady: `docs/moduly/lista-zmian.md`.
- **Nic w aplikacji nie jest usuwane bezpowrotnie.** Usuwanie to znacznik (kiedy, kto), który da się cofnąć: toast z „Przywróć” od razu, a później z logów. `repository.delete(...)` tylko dla danych technicznych (np. zużyte tokeny aktywacji).
- **Marżę liczymy od sprzedaży brutto, jak w Mercalys:** (sprzedaż netto − zakup netto) / sprzedaż brutto. Zawsze przez `common/component/Margin` (backend) i `lib/margin.ts` (front), nigdy od netto.
- **Numer sklepu z raportu porównujemy bez zer wiodących** (`Store.hasNumber`, `Store.sameNumber`), nigdy przez `equals`.
- **Wiersz z artykułem** (nazwa, ITM8) dostaje `features/sales/ArticleStatsButton` (szczegóły w `docs/zasady-frontend.md`).
- **Końce linii LF**, także na Windowsie (wyjątek: `.cmd` i `.bat` z CRLF).
- Komunikaty dla użytkownika (walidacja, błędy, UI) piszemy po polsku, kod i identyfikatory po angielsku.
- Ścieżki we froncie po polsku (`/ustawienia/role`, `/raporty`), API po angielsku (`/api/settings/roles`).

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

Rules:
- When graphify-out/graph.json exists, run `graphify query "<question>"` before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. Read raw files only for lines the graph or an earlier read already located. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.
