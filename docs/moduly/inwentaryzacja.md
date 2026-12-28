# Inwentaryzacja

Strona `/inwentaryzacja` (menu Magazyn i dane, od 2026-12-27, V329): trwająca inwentura sklepu, listy wgrane od początku liczenia i wczytywanie ich do Mercalys makrem. To nie to samo co Kolektory → Inwentaryzacje (historia wszystkich plików, patrz `kolektory.md`) ani Weryfikacja inwentury (`magazyn.md`).

## Ustalenia

- **Jedna inwentura naraz w sklepie.** Numer z Mercalys, nazwa i chwila początku liczenia są wpisywane na stronie; kolektor bierze numer z serwera. „Zakończ” da się cofnąć, zakończone są w historii.
- **Listy są niezależne.** Każda idzie do Mercalys od razu, osobnym plikiem i wydrukiem. W pliku każdy EAN jest raz, z sumą z tej listy; ilości z różnych list sumuje Mercalys.
- **Jedno wczytanie.** Mercalys dodaje ilości z każdego opracowania, więc wczytanej listy nie da się wgrać drugi raz. Złą ilość poprawia się ręcznie w Mercalys.
- **Ilość 0 wolno wpisać.** Mercalys i tak zeruje wszystko, czego nie ujęto.
- **Bez otwartej inwentury plik czeka**, a kolektor pokazuje dlaczego. Po wpisaniu numeru nic nie rusza samo: „Wgraj do Mercalys” klika człowiek.

## Serwer

- Moduł `inventory`: `store_inventories` (V329, `StoreInventory`), `StoreInventoryService`, API `/api/stores/{storeId}/inventories`. Odczyt `INVENTORY:VIEW`, wpisanie numeru, zmiana i zakończenie `INVENTORY:EDIT`.
- Wczytanie: `POST /api/stores/{storeId}/collector-files/{id}/load` z liczbą kopii (`DATA_ENTRY:VIEW`), `InventoryLoadService`; stan makra przy pliku liczy `InventoryLoads` (`CollectorFile.load`).
- **Ponowienie po błędzie:** makro ma dwa kroki (`#STEP`), drugi zaczyna się tuż przed „Tak” w „Przetworzyć plik ponownie?”. Błąd przed nim = „Spróbuj ponownie” od razu; błąd po nim = „sprawdź w Mercalys” i osobne potwierdzenie, bo ilości mogły już wejść.
- Testy: `InventoryMacroTests`, `InventoryIntegrationTests`.

## Makro

`AgentMacroKind.INVENTORY_LOAD`, `agent/component/InventoryMacro`, bez nowej wersji RetiloDo. St.Mag. → Inwentura → Pobranie danych z kolektora (st-e019) → numer → Zatwierdź → Przenośny → Historia → wiersz ze znacznikiem pliku → opracowanie → Tak → wydruk PDF w wybranej liczbie kopii (0 = PDF tylko zamknięty) → „Wszystkie zintegrowane artykuły” Zamknij.

- **Znacznik pliku** (`InventoryFile.station`): losowe `IM……` w nazwie, po nim makro znajduje wiersz w historii przenośnego.
- Numer, którego Mercalys nie zna, nie wypełnia daty: makro kończy z opisem i niczego nie wczytuje.
- Otwarte okno Przenośnego z tą samą inwenturą jest używane dalej, z inną makro je zamyka.
- Po wczytaniu makro celowo zostaje w historii przenośnego: następna lista rusza od razu. Z otwartej historii wychodzi następne makro na tym komputerze, na swoim początku (`PortableHistory`, patrz `agent-sklepu.md`).
- W sklepie działa jedno makro inwentaryzacji naraz, także gdy są dwa komputery.
- Wczytanie z wydrukiem działa na Mercalys (10024, 2026-12-28).

## Kolektor (1.20.0)

Ten sam tryb ma kolektor na Androidzie, tylko bez pytania na podstawce (tam zawsze „Wgraj”): `kolektor-android.md`.

- **Tryb inwentaryzacji:** Menu albo Ustawienia, osobno na każdym kolektorze, zostaje po restarcie. Zielony nagłówek „INWENTARYZACJA 48”, tylko listy do liczenia; bez skanowania cen, promocji, cenówek, dat i protokołów. Zwykłe listy są schowane i wracają po wyłączeniu (z pytaniem).
- Na podstawce jedno pytanie „Wgrać inwentaryzację?”, potem wydruk: 1 kopia, 2 kopie, bez wydruku, tylko plik. Kolektor odzywa się potem tylko przy błędzie.
- Wysłana lista jest zablokowana: następny skan zakłada nową. Znika sama po 2 h.
- W zwykłym trybie „Wyślij i zrób… → Inwentaryzacja” pyta o wydruk tak samo.
- Protokół: `/status` zwraca `inventory=48 nazwa`, lista idzie z `output=inventory` i `print=0|1|2` (bez `print` = tylko plik), odpowiedź `macro=ok|opis`.

## Strona

- Front `features/store-inventory` (`features/inventory` to starsza Lista towarów). Zakładka Listy: skąd, kto, kiedy, ile artykułów, stan makra. Zakładka Artykuły: suma z list i na których listach jest artykuł.
- Okno wydruku `LoadInventoryDialog` jest wspólne z Kolektory → Inwentaryzacje i z „Zrób teraz” we Wprowadzaniu danych i Danych z kolektorów (`InventoryDialog`). „Na przyszłość” odkłada plik, „Tylko plik” zapisuje go bez makra.
