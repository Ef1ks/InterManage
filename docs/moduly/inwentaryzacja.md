# Inwentaryzacja

Strona `/inwentaryzacja` (menu Magazyn i dane, od 2026-12-27, V329): trwająca inwentura sklepu, listy wgrane od początku liczenia i wczytywanie ich do Mercalys makrem. To nie to samo co Kolektory → Inwentaryzacje (historia wszystkich plików, patrz `kolektory.md`) ani Weryfikacja inwentury (`magazyn.md`).

## Ustalenia

- **Jedna inwentura naraz w sklepie.** Numer z Mercalys, nazwa i chwila początku liczenia są wpisywane na stronie; kolektor bierze numer z serwera. „Zakończ” da się cofnąć, zakończone są w historii.
- **Listy są niezależne.** Każda idzie do Mercalys od razu, osobnym plikiem i wydrukiem. W pliku każdy EAN jest raz, z sumą z tej listy; ilości z różnych list sumuje Mercalys.
- **Jedno wczytanie.** Mercalys dodaje ilości z każdego opracowania, więc wczytanej listy nie da się wgrać drugi raz. Złą ilość poprawia się ręcznie w Mercalys, a u nas ołówkiem (niżej).
- **Ilość 0 wolno wpisać.** Mercalys i tak zeruje wszystko, czego nie ujęto.
- **Bez otwartej inwentury plik czeka**, a kolektor pokazuje dlaczego. Po wpisaniu numeru nic nie rusza samo: „Wgraj do Mercalys” klika człowiek.

## Stany i różnice (V330, 2026-12-29)

- **Dzień zatrzymania stanów** (`stock_date`) wpisuje się na stronie. Policzone porównujemy ze stanem z **pierwszego raportu kartoteki wygenerowanego tego dnia**; liczenie wieczorem po zamknięciu = wybrać jutro. Do tego czasu liczy się stan z ostatniego raportu („Stany tymczasowe z …”), potem stany są zapisane w bazie i nowsze raporty ich nie zmieniają („Stany zatrzymane z …”).
- **Bez raportu z tego dnia** zatrzymuje pierwszy późniejszy, a strona ostrzega, z którego jest dnia. „Zatrzymaj na obecnych” zatrzymuje od razu. „Zakończ” też zatrzymuje, a ponowne otwarcie takie stany odpina.
- **Zmiana dnia** odpina zatrzymane stany, ale ich nie usuwa: powrót do tego dnia je przywraca.
- **Liczą się tylko listy wgrane do Mercalys**; o niewgranych strona ostrzega.
- **Niepoliczony = policzono 0.** Niepoliczony ze stanem 0 nie pokazuje się nigdzie. Wartość różnicy jest w cenach zakupu netto z chwili zatrzymania.
- **4-pak = 1, pojedyncza sztuka = 0,25** (multikody Mercalys): tak idzie do pliku i tak liczą się różnice.
- Kod: `InventorySnapshotService` (nasłuchuje `ProductImportService.CatalogImported`), `store_inventory_snapshots` i `store_inventory_stocks` (artykuły z nazwą, ceną i nomenklaturą z chwili zatrzymania), `component/InventoryComparison` (filtry, sumy, nomenklatury), `InventoryComparisonPdf`.
- API: `GET .../{id}/articles` (`scope`, `difference`, `minimum` + `measure`, `nomenclatures`, `search`, `sort`), `.../articles/pdf` z tymi samymi filtrami (A4 pionowo), `.../nomenclatures`, `POST .../{id}/freeze` (EDIT).

## Postęp i zmiana ilości (V337, 2026-12-29)

- **Koło „Artykuły” nad zakładkami:** ile artykułów ze stanem na plusie albo na minusie jest policzonych, z liczby artykułów (nie z wartości). Jedna wspólna liczba, bez podziału na stan na plusie i na minusie (ustalone 2026-12-30). Artykuł ze stanem 0 nie wchodzi, także policzony. Zawsze cały sklep, bez filtrów. Procent zaokrągla się w dół, więc 100% znaczy „wszystko”.
- **Koło „Suma ilości”** (2026-12-30): suma policzonych ilości z sumy stanów, w której stany na minusie są odjęte (20 000 − 5 000 = 15 000). Wchodzą ilości wszystkich policzonych artykułów, także ze stanem 0, więc może wyjść ponad 100%. Sztuki i kilogramy są dodane razem.
- **Rejony 24, 36 i 46** (`StocktakeAnalyzer.PRODUCTION_REGIONS`) nie wchodzą do kół całego sklepu ani do „do policzenia” (stany z nierozliczonej produkcji); ich pasek zostaje z dopiskiem (`ProgressGroup.production`).
- **Paski nomenklatur pod kołami**, po numerze od 1 do 99: klik w rejon pokazuje jego rodziny, w rodzinę podrodziny, a w podrodzinę niepoliczone artykuły w Różnicach. Poziom jest w adresie (`dzial`).
- **Ołówek w Różnicach** zmienia policzoną ilość, w dwóch krokach: wpisanie i „Na pewno zmienić ilość?”. Tylko w aplikacji, w Mercalys poprawia ją człowiek (plikiem się nie da). Wymaga `INVENTORY:EDIT` i trwającej inwentury.
- **Zapisana jest zmiana, nie ilość końcowa:** 10 poprawione na 12 to +2, więc lista z 3 sztukami wgrana później daje 15, jak w Mercalys. Gdy w trakcie wpisywania doszła lista, serwer odrzuca zmianę (409).
- Niepoliczony po wpisaniu ilości, także 0, jest policzony. Przy artykule widać kto, kiedy i z ilu na ile; „Cofnij” cofa ostatnią zmianę.
- **Filtry ostatniego dostawcy i marki** (kilka naraz, też na wydruku): dostawca z najnowszego przyjęcia PZ, marka z obecnej kartoteki; są też „Bez dostawcy” i „Bez marki” (w API „-”).
- Kod: `InventoryProgress`, `InventoryCorrection` (`store_inventory_corrections`), front `InventoryProgressPanel`, `CorrectQuantityDialog`. API: `GET .../{id}/progress`, `.../filter-options`, `POST .../{id}/corrections`, `DELETE .../corrections/{id}`.

## Serwer

- Moduł `inventory`: `store_inventories` (V329, `StoreInventory`), `StoreInventoryService`, API `/api/stores/{storeId}/inventories`. Odczyt `INVENTORY:VIEW`, wpisanie numeru, zmiana i zakończenie `INVENTORY:EDIT`.
- Wczytanie: `POST /api/stores/{storeId}/collector-files/{id}/load` z liczbą kopii (`DATA_ENTRY:VIEW`), `InventoryLoadService`; stan makra przy pliku liczy `InventoryLoads` (`CollectorFile.load`).
- **Ponowienie po błędzie:** makro ma dwa kroki (`#STEP`), drugi zaczyna się tuż przed „Tak” w „Przetworzyć plik ponownie?”. Błąd przed nim = „Spróbuj ponownie” od razu; błąd po nim = „sprawdź w Mercalys” i osobne potwierdzenie, bo ilości mogły już wejść. O makrze, które stanęło, Retilo pisze na czacie (2.01.2027, `MacroMatters`, patrz `czat.md`), z tą samą zasadą ponowienia.
- Testy: `InventoryMacroTests`, `InventoryIntegrationTests`.

## Makro

`AgentMacroKind.INVENTORY_LOAD`, `agent/component/InventoryMacro`, bez nowej wersji RetiloDo. St.Mag. → Inwentura → Pobranie danych z kolektora (st-e019) → numer → Zatwierdź → Przenośny → Historia → wiersz ze znacznikiem pliku → opracowanie → Tak → wydruk PDF w wybranej liczbie kopii (0 = PDF tylko zamknięty) → „Wszystkie zintegrowane artykuły” Zamknij.

- **Znacznik pliku** (`InventoryFile.station`): losowe `IM……` w nazwie, po nim makro znajduje wiersz w historii przenośnego.
- Numer, którego Mercalys nie zna, nie wypełnia daty: makro kończy z opisem i niczego nie wczytuje.
- Otwarte okno Przenośnego z tą samą inwenturą jest używane dalej, z inną makro je zamyka.
- Po wczytaniu makro celowo zostaje w historii przenośnego: następna lista rusza od razu. Z otwartej historii wychodzi każde inne makro na swoim początku, także ze schowka (`PortableHistory`, patrz `agent-sklepu.md`).
- W sklepie działa jedno makro inwentaryzacji naraz, także gdy są dwa komputery.
- Wczytanie z wydrukiem działa na Mercalys (10024, 2026-12-28).

## Kolektor (1.20.0)

Ten sam tryb ma kolektor na Androidzie, tylko bez pytania na podstawce (tam zawsze „Wgraj”): `kolektor-android.md`.

- **Tryb inwentaryzacji:** Menu albo Ustawienia, osobno na każdym kolektorze, zostaje po restarcie. Zielony nagłówek „INWENTARYZACJA 48”, tylko listy do liczenia; bez skanowania cen, promocji, cenówek, dat i protokołów. Zwykłe listy są schowane i wracają po wyłączeniu (z pytaniem).
- **Bez „1/skan”, kody 24 z potwierdzeniem** (1.21.0, Android 1.1.0): w trybie inwentaryzacji „1/skan” („Skan = 1 sztuka”) znika i nie działa, nawet gdy jest włączone na zwykłych listach. Przełączenie kodów 24 z ceny na wagę pyta o zgodę (domyślnie „Zostaw cenę”), powrót do ceny nie. Na starym kolektorze przełącznik dotyczy wszystkich następnych skanów i wraca do ceny przy zmianie trybu, na Androidzie tylko otwartego artykułu.
- **„JUŻ NA LIŚCIE: 5 szt.”** (1.21.0, Android 1.1.0): ponowny skan pokazuje to na żółto na każdej otwartej liście, a wpisana ilość się dodaje („5 + 3 = 8 szt.”).
- **„Co liczysz?”** przy artykule z wielopakiem: „Pojedyncze sztuki” albo „Całe 4-paki”, zaznaczona jest jednostka zeskanowanego kodu. Pod ilością „3 szt. = 0,75 w Mercalys”.
- Na podstawce jedno pytanie „Wgrać inwentaryzację?”, potem wydruk: 1 kopia, 2 kopie, bez wydruku, tylko plik. Po wysłaniu (od 1.21.0) „Inwentaryzacja wysłana” z pytaniem „Usuń z kolektora / Zostaw”, jak na zwykłych listach; przy błędzie najpierw opis, czego nie wczytano. Na Androidzie zamiast okna jest pasek na otwartej liście z „Usuń z kolektora”.
- Wysłana lista jest zablokowana: następny skan zakłada nową. Znika sama po 2 h.
- W zwykłym trybie „Wyślij i zrób… → Inwentaryzacja” pyta o wydruk tak samo.
- Protokół: `/status` zwraca `inventory=48 nazwa`, lista idzie z `output=inventory` i `print=0|1|2` (bez `print` = tylko plik), odpowiedź `macro=ok|opis`.

## Strona

- **Zakładka Anomalie** (`?widok=anomalie&dzial=67`): marki i artykuły ze wspólną przyczyną różnic, przycisk „Znajdź anomalie” przy dziale policzonym co najmniej w 80%, niepoliczone wchodzą jako 0 z dopiskiem. Opis: Anomalie inwentaryzacji w `magazyn`.
- Front `features/store-inventory` (`features/inventory` to starsza Lista towarów). Zakładka Listy: skąd, kto, kiedy, ile artykułów, stan makra. Zakładka Różnice: stan, policzono, różnica w ilości i w zł zakupu, na których listach jest artykuł; filtry Policzone / Niepoliczone / Wszystkie, Niezgodne / Brakuje / Nadwyżka / Zgodne, „Różnica co najmniej” w zł albo w ilości (w obie strony), nomenklatura, ostatni dostawca, marka. Filtry są w adresie, wydruk ma dokładnie to, co wybrane. Zakładka Nomenklatury: rejony i rodziny z liczbą policzonych i niepoliczonych, brakiem, nadwyżką i wynikiem z policzonych; klik pokazuje artykuły.
- Okno wydruku `LoadInventoryDialog` jest wspólne z Kolektory → Inwentaryzacje i z „Zrób teraz” we Wprowadzaniu danych i Danych z kolektorów (`InventoryDialog`). „Na przyszłość” odkłada plik, „Tylko plik” zapisuje go bez makra.
