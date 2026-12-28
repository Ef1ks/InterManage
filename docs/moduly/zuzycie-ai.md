# Zużycie AI

- Moduł `ai` (V161: `ai_usage`, wiersz na każde udane zapytanie do modelu, historia): `component/AiUsageMeter`. Serwis otwiera zakres żądania (`AiUsageMeter.scope(storeId, userId)`) i woła model przez `AiUsageMeter.call(scope, …)` (`ScopedValue`, więc paczki w innych wątkach też muszą iść przez `call`); klient Gemini po każdej odpowiedzi woła `record(AiFeature, model, response)`: model z `modelVersion`, tokeny z `usageMetadata` (wejście, odpowiedź, myślenie, z pamięci podręcznej, razem). Błąd zapisu nie psuje odpowiedzi. Nowe użycie AI = stała w `AiFeature` (nazwa trafia do bazy), etykieta w `features/ai-usage/format.ts`, wywołanie w zakresie i wybór grupy w `AiModels` (mały albo mocny).
- Odpowiedzi z AI niosą `usage` (`AiUsageSummary`: model, zapytania, tokeny): „Uzupełnij” we wprowadzaniu danych (`SuggestionResponse.usage`) i odczyt WZ mięsa (`MeatScanResult.usage`), front pokazuje je w komunikacie (`usageLabel`).
- **Ustawienia sklepu → Zużycie AI** (`/ustawienia-sklepu/zuzycie-ai`, `features/ai-usage/AiUsagePanel.tsx`, `DATA_ENTRY:EDIT` albo `MEAT_PURCHASES:EDIT`): `GET /api/stores/{storeId}/ai-usage?from=&to=` (dni czasu sklepu, do 366) daje sumy według modelu i funkcji, okres ten miesiąc / poprzedni / 30 dni / 12 miesięcy. `DataEntryIntegrationTests.recordsTokenUsageOfModelForStore`.
- **Koszt w dolarach** (`costUsd` w wierszach i sumie): `component/AiPrices`, cennik Google z datami obowiązywania (myślenie = cena odpowiedzi, tokeny z pamięci podręcznej osobno). Raport dzieli okres w dniach zmiany ceny. Model spoza cennika ma „–” i nie wchodzi do sumy: nowy model = nowy wiersz w `AiPrices`. To szacunek, nie rachunek.
- **Modele** (`component/AiModels`): mały (`GEMINI_LIGHT_MODEL`, `gemini-3.5-flash-lite`) dla `LIGHT` = podrodziny nowych artykułów i towarów z ofert hurtowni, skracanie nazw, zdjęcie dokumentu dostawy; mocny (`GEMINI_STRONG_MODEL`) dla reszty: puste = `gemini-3.8-flash` do końca 2026, od 2027-01-01 samo `gemini-4-hydrogen` (wtedy ta sama cena). Nazwy i marki nowych artykułów (`DATA_ENTRY_BRANDS`) mają Hydrogen od razu i bez zapasu, bo mały model podaje je przy podrodzinie. Wyjątki w `.env` serwera: `GEMINI_FEATURE_MODELS=ASSISTANT=gemini-3.8-flash,…` (nazwy z `AiFeature`, literówka zatrzymuje start).
- **Działy na tle sklepu** (`DEPARTMENT_GROWTH`, mocny model): jedno zapytanie na dział, dopiero gdy osoba go rozwinie, odpowiedź zapisana po skrócie faktów (patrz Działy na tle sklepu w `raporty-sprzedazy`).
- **Okazje cenowe** (`PRICE_OPPORTUNITIES`, mocny model): jedno zapytanie na najwyżej 20 pokazanych wierszy, odpowiedź zapisana po skrócie faktów, więc to samo nie idzie do modelu drugi raz (patrz Okazje cenowe w `raporty-sprzedazy`).
- **Oferty hurtowni** (`OFFER_NOMENCLATURE`, mały model): podrodziny towarów, których nie ma w żadnej kartotece; pytamy raz o towar, potem tylko o nowe z codziennej oferty. Pierwszy przebieg (ok. 2100 towarów) szacowany na 0,6 $.
- **Wspólny klient** (`component/GeminiJsonClient`) dla wszystkich funkcji: odpowiedź JSON według schematu, ponawianie 429/5xx w `retry-budget`, zapis zużycia. Gdy wybrany model jest przeciążony albo nie odpowie w `read-timeout` (60 s, bo Cloudflare zrywa po 100 s), to samo zapytanie dostaje mały model; czekanie dzielą po połowie. Odrzucone zapytanie (np. 400) nie idzie do zapasu.
- **Test modeli dla „Uzupełnij z AI” (2026-12-15, nie powtarzać: ok. 13 mln tokenów, 8 $).** 361 pozycji z faktur z produkcji, poziom low. Zbiór A (241 artykułów z kartoteki założonych bez AI, bez samego artykułu we wskazówkach), średnio z przebiegów:

  | | 3.5 Flash-Lite (2×) | 3.8 Flash (1×) | 4 Hydrogen (2×) |
  |---|---|---|---|
  | podrodzina trafna | 74% | 70% | 74% |
  | prawdziwa w 5 propozycjach | 92% | 93% | 93% |
  | wpisane same / z tego trafne | 73% / 80% | 66% / 86% | 70% / 86% |
  | marka jak w kartotece | 67% | 67% | 77% |
  | nazwa ponad 30 znaków | 16% | 0% | 0% |
  | czas paczki | 2,7 s | 8,6 s | 10,6 s |

  W zbiorze B (120 trudnych pozycji rozstrzygniętych przez człowieka) lite ma przewagę w podrodzinie (68% do 65%), ale człowiek wybierał z jego propozycji, a Hydrogen częściej trafia rodzinę (93% do 80%). Lite na poziomie medium nie myśli więcej i daje to samo. Próg pewności 0,95 zamiast 0,9 przy lite: wpisane same 41% pozycji zamiast 73%, trafne ok. 92% zamiast 80%.
- **Pamięć podręczna drzewa nomenklatury** (ok. 37 tys. z 40 tys. tokenów zapytania), policzone na odstępach 302 zapytań z produkcji: przy lite ręczny zapis nic nie daje (3,58-6,82 $ zamiast 3,77 $ na 28 dni, bo przechowywanie kosztuje 1 $/mln tokenów za godzinę). Hydrogen ma tylko automatyczną i trafia dobrze (46% i 95% tokenów w teście), ale w sklepie tylko 93 z 302 zapytań idą w ciągu 5 minut od poprzedniego: ok. 17 $ zamiast 19 $, bez myślenia.
