# Wygląd i nazwy

Właściciel (nie Aderon) zmienia menu boczne, strony z kafelkami modułów oraz nazwy, opisy i ikony: w jednym sklepie albo we wszystkich. Plan i dalsze etapy: `docs/plan-uprawnienia-i-edycja-stron.md`.

- **Strona** `/ustawienia/wyglad` (`features/page-layout/PageLayoutPage.tsx`, w menu Ustawienia → Firma). „Edytuj” na stronie kategorii i w Raportach otwiera ją od razu na tej kategorii (`?kategoria=klucz`). Po lewej menu boczne (kolejność przeciąganiem, „Dodaj kategorię”), po prawej sekcje i kafelki wybranej kategorii. Ołówek: nazwa, opis, ikona z gotowej listy (`icons.ts`), ukrycie, a przy module też kategoria i sekcja. Zwykłe strony, także Pulpit, nie mają edycji układu.
- **Szkic i zapis:** zmiany są w szkicu (`draft.ts`, czyste funkcje), a inni widzą je dopiero po „Zapisz w sklepie …” albo „Nadpisz we wszystkich sklepach” (z listą sklepów do potwierdzenia). Nadpisanie jest jednorazowe: potem każdy sklep zmienia się dalej osobno. Wyjście ze strony ze zmianami pyta o potwierdzenie.
- **Historia:** każdy zapis to nowa wersja (kto, kiedy, które sklepy). „Przywróć” wczytuje wersję do szkicu. „Cofnij” (też w powiadomieniu po zapisie) przywraca poprzedni wygląd w sklepach, w których ta wersja dalej obowiązuje, a sklepów zmienionych później nie rusza.
- **Ukrycie tylko ukrywa.** O dostępie decydują wyłącznie uprawnienia, więc strona ukrytego modułu otwiera się z linku. Ustawień i strony „Wygląd i nazwy” nie da się ukryć.
- **Jedna nazwa i jeden opis** modułu są w menu, na kafelku (też na Pulpicie), w karcie okna i w nagłówku strony. Nagłówek bierze je sam: `PageHeader` i `ReportHeader` pytają `usePageName` (kontekst `components/page-names.ts` z `AppLayout`). Podstrona z innym tytułem (np. numer dokumentu) zostaje przy swoim; `fixedName` wyłącza podmianę. Kategoria z jednym modułem (Czat, Dokumenty) ma w menu nazwę tego modułu, więc ołówek zmienia moduł; kategoria własna ma zawsze swoją nazwę.

## Jak to działa

- **Układ domyślny** to `GROUPS` w `components/layout/navigation.tsx`, a raporty są w nim zwykłymi modułami (`features/sales/report-tiles.ts`, klucz = moduł uprawnień). Moduł, który stoi w dwóch kategoriach, ma drugi wpis `{ ref }` i `home`, czyli kategorię podświetlaną w menu.
- **Zapisany układ** (`LayoutContent`: `groups` i `items`) ma tylko różnice względem domyślnego. Póki nikt nie przestawił modułów, kategorie nie mają `sections`; po pierwszym przestawieniu mają je wszystkie. `arrange` nakłada układ na domyślny: nieznane klucze pomija, a nowy moduł aplikacji dokłada do jego domyślnej kategorii i sekcji. **Kluczy grup, modułów i ikon nie zmieniamy**, bo są w zapisanych układach.
- Przeniesienie modułu między kategoriami robi jeden krok (`moveItem`): moduł zdjęty z jednej kategorii i jeszcze niewstawiony do drugiej wróciłby do domyślnej.
- Kategoria własna ma stronę `/menu/{klucz}`. Tak samo kategoria, której adres jest stroną modułu (Dokumenty), gdy dojdzie do niej drugi moduł.
- **Backend** (pakiet `layout`, V350): `page_layouts` (wersje, treść jako JSON), `page_layout_stores` (sklepy objęte zapisem i ich poprzednia wersja), `store_page_layouts` (wersja obowiązująca w sklepie). Sklep bez wiersza ma ostatnią wersję „wszystkie sklepy”, a bez niej układ domyślny, więc nowy sklep nie wymaga niczego przy zakładaniu. Endpointy tylko dla właściciela: `GET/POST /api/settings/page-layouts`, `POST …/{id}/undo`. Układ każdy dostaje w `/api/auth/me` (`pageLayouts`).
- V350 przeniosła kolejność menu sklepów (dawne `store_sidebar_settings`, tabela została nieużywana) jako ich pierwszą wersję. Dawny edytor „Menu boczne” w Ustawieniach sklepu i `PUT /sidebar-order` są usunięte.
- Aplikacja mobilna nie zna jeszcze tych nazw (etap 4).

Testy: `PageLayoutIntegrationTests`.
