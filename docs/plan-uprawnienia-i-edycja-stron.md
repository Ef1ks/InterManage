# Plan: uprawnienia per moduł, nazwy i układ stron, zapis we wszystkich sklepach

Ustalenia z 2.01.2027. Plan potwierdzony 2.01.2027. Etapy 1 (uprawnienia) i 2 (nazwy, menu i siatki modułów, opis w `docs/moduly/wyglad-i-nazwy.md`) zbudowane, czekają na wdrożenie; etapów 3-4 jeszcze nie ma.

## Ustalenia

### Uprawnienia

- Uprawnienie ma każdy moduł: pozycja menu i każdy raport osobno. Przełącznik przy kategorii ustawia wszystkie jej moduły.
- Poziomy: **Brak**, **Użytkowanie** (dzisiejszy podgląd, czyli praca narzędziem) i **Zarządzanie** (dzisiejsza edycja, czyli ustawienia i wspólne dane). Moduł bez ustawień i edycji ma tylko Brak i Użytkowanie.
- Uprawnienia dostaje ranga, nie osoba. Zmienia je właściciel, Aderon i osoby z Zarządzaniem w Pracownikach dla rang pod sobą, jak dziś.
- Przejście nikomu nie zmienia dostępu: każdy nowy moduł przejmuje poziom uprawnienia, które chroniło go do tej pory.
- **Nowy moduł** widzi od razu tylko właściciel i Aderon. Właściciel dostaje w Ustawieniach powiadomienie „Moduł czeka na uprawnienia” z dwoma wyjściami: „Ustaw uprawnienia” albo „Tylko Aderon”. Jedna decyzja zamyka powiadomienie dla wszystkich sklepów.
- Ustawienia sklepu: każda sekcja należy do Zarządzania swojego modułu (tabela niżej).

### Nazwy i układ (tylko właściciel)

- Jedna nazwa i jeden opis modułu działają w menu, na kafelku i w nagłówku strony. Nagłówek można dodatkowo ustawić inaczej.
- Układa się tylko strony z kafelkami modułów (`/raporty`, `/zakupy`, `/promocje`, `/produkcja`, `/dane`…): kolejność, sekcje i ich nazwy, przenoszenie modułu do innej sekcji lub kategorii, ukrywanie.
- **Zwykłe strony, także Pulpit, nie mają układania paneli.** Zmienia się na nich tylko nagłówek i opis.
- Wyskakujące okna: tylko tytuł i opis. Tytuły wstawiane z danych (np. nazwa artykułu) zostają.
- Menu boczne: kolejność, nazwy, opisy, ikony z gotowej listy, ukrywanie i własne kategorie.
- Ukrycie tylko chowa pozycję. Dostęp zależy wyłącznie od uprawnień.
- W telefonie działają uprawnienia i nazwy, bez układu. Nazwy wymagają nowego wydania aplikacji.

### Zapis w sklepach (tylko właściciel)

- „Zapisz w tym sklepie” albo „Nadpisz we wszystkich sklepach”, z listą sklepów do potwierdzenia.
- Dotyczy wyglądu i nazw, uprawnień rang i Ustawień sklepu. **Bez:** ścieżek folderów, agentów, połączeń KSeF i WhatsApp oraz budżetów.
- Rangi łączą się po stałym kluczu: wspólne dostają te same uprawnienia, brakujące są dopisywane, własne rangi sklepu i przypisania osób zostają.
- Nadpisanie jest jednorazowe. Sklep może potem zmienić uprawnienia i ustawienia u siebie.
- Nowy sklep zaczyna od ostatniego zapisu „we wszystkich sklepach”, a bez niego od ustawień domyślnych.
- Historia wersji (kto, kiedy, które sklepy) z „Przywróć”, a po zapisie od razu „Cofnij”.

## Kategorie i moduły

82 moduły. „Przejmuje z” = dzisiejsze uprawnienie, z którego moduł dostanie poziom.

| Kategoria | Moduł | Przejmuje z |
|---|---|---|
| Pulpit i wyniki | Pełny pulpit | Pełny pulpit |
| | Wyniki sklepów | Wyniki sklepów |
| Asystent AI | Asystent AI | Asystent AI |
| Czat | Zarządzanie czatem (pisze każdy) | Czat |
| Dokumenty | Dokumenty | Dokumenty |
| Zakupy | Zamówienie warzyw | Zamówienia i dostawy |
| | Przyjęcie dostaw | Przyjęcie dostaw |
| | MM między sklepami | MM między sklepami |
| | Wprowadzanie danych | Wprowadzanie danych |
| | Dostawa z bazy | Wprowadzanie danych |
| | Kontrola cen zakupów świeżych | Wprowadzanie danych |
| | Weryfikacja piekarni | Wprowadzanie danych |
| | ITM8 z cadencier | Wprowadzanie danych |
| | PLU na kodach priorytetowych | Wprowadzanie danych |
| | Zwroty do dostawcy | Wprowadzanie danych |
| | Faktury KSeF | Faktury KSeF |
| | Zakup mięsa | Zakup mięsa |
| | Dostawcy | Dostawcy |
| | Oferty hurtowni | Oferty hurtowni |
| Promocje | Opracowanie gazetki | Wprowadzanie danych |
| | Ustaw promocje | Wprowadzanie danych |
| | Etykieta z gazetki | Wprowadzanie danych albo Magazyn |
| | Kody MEA | Wprowadzanie danych |
| | Moduł MEA | Wprowadzanie danych |
| Raporty: sprzedaż i marża | Podsumowanie sprzedaży i strat, Sprzedaż za okres, Sprzedaż dzienna, Sprzedaż dzisiaj, Sprzedaż godzinowa, Porównanie sprzedaży, Działy na tle sklepu, Topy sprzedażowe, Okazje cenowe (9) | Raporty |
| Raporty: weryfikacja zakupów | Zmiany cen na kasie, Weryfikacja przyjęć, Zakup bazowy poza bazą, Przepłacone artykuły, Artykuły w sklepach, Artykuły z za niską marżą, Ceny na półce, Obroty z dostawcami, Wierność, Brakujący asortyment (10) | Raporty |
| Raporty: promocje i protokoły | Aktualne promocje, Skuteczność promocji, Przyjęte gratisy, Raport protokołów (4) | Raporty |
| Raporty: stany | Raport zerówek, Niesprzedające się artykuły, Braki towaru, Ujemne stany, Lista artykułów (5) | Raporty |
| Produkcja | Zamówienia działów | Zamówienie garmażu |
| | Receptury kuchni | Receptury kuchni |
| | Karty produkcji | Karty produkcji |
| | Receptury wędzarni | Rzeźnia |
| | Karty HACCP | Rzeźnia |
| | Raport lady | Raporty |
| | Koszty garmażu | Raporty |
| Magazyn i dane | Kartoteka towarów | Magazyn i produkty |
| | Inwentaryzacja | Magazyn i produkty |
| | Weryfikacja inwentury | Magazyn i produkty |
| | Protokoły | Wprowadzanie danych |
| | Import danych | Import danych |
| | **Zmiany artykułów w Mercalys** (nowy) | Wprowadzanie danych, edycja |
| Mapa i daty ważności | Mapa sklepu, Daty ważności, Obchody (3) | Mapa sklepu |
| Kolektory | Dane z kolektorów, Inwentaryzacje, Zamówienia, Promocje z kolektorów (4) | Wprowadzanie danych |
| | Urządzenia | Magazyn i produkty, edycja |
| Zespół | Pracownicy, Grafik, Czas pracy, Kadry (4) | te same uprawnienia |
| Kasy | Raport kasowy | Raport kasowy |
| Ustawienia | Hierarchia i rangi | Pracownicy |
| | Użytkownicy | Zakładanie kont |
| | Dziennik sklepu | Dziennik sklepu |
| | Agent sklepu | Agent sklepu |

**Zmiany artykułów w Mercalys** to zmiana ceny i PLU, naprawa karty, usunięcie artykułu, dopięcie i przeniesienie kodu oraz przeniesienie stanu: z asystenta i z karty artykułu. Dziś wymagają edycji Wprowadzania danych i nie są osobną pozycją menu. Moduł ma Brak i Użytkowanie, a Użytkowanie dostaną rangi, które mają dziś tę edycję.

**Bez uprawnień, jak dziś:** pisanie na czacie, Do pobrania, Lista zmian, zadania. „Aktualnie w pracy” zależy od miejsca w hierarchii. **Tylko właściciel:** Sklepy, kolumny Obrotów z dostawcami, Kopia zapasowa, Zgłoszenia i edycja wyglądu.

**Karta artykułu** otwiera się osobie z dowolnym raportem, Kartoteką albo Wprowadzaniem danych, żeby działała z każdej tabeli.

### Sekcje Ustawień sklepu

| Sekcja | Zarządzanie modułu | Nadpisywanie we wszystkich |
|---|---|---|
| Budżet rejonów | Podsumowanie sprzedaży i strat | nie |
| Marże wymagane, zaokrąglanie cen | Weryfikacja przyjęć | tak |
| Kontrola zakupu bazowego | Zakup bazowy poza bazą | tak |
| Ceny dostawców | Wprowadzanie danych | tak |
| Sklepy zaprzyjaźnione | Dokumenty | nie (wymagają zgody obu sklepów) |
| Mapa i daty ważności | Mapa sklepu | tak |
| Pliki protokołów | Wprowadzanie danych, Dokumenty albo Zamówienia działów | tak |
| Zużycie AI | Wprowadzanie danych albo Zakup mięsa | tylko podgląd |
| Foldery, agenci | jak dziś | nie |

## Etapy

Każdy etap to osobne wdrożenie: najpierw `beta`, potem `main`.

1. **Uprawnienia.** Dzisiejsze nazwy uprawnień zostają w bazie jako moduły główne, dochodzą nowe, a migracja kopiuje im poziomy. Zmiana wszystkich endpointów, menu, stron, asystenta i powiadomień czatu. Nowa tabela uprawnień w Hierarchii (kategoria → moduły) i powiadomienie o nowym module. Test porównuje dostęp każdej domyślnej rangi przed i po. Zainstalowana aplikacja mobilna dalej dostaje dawne nazwy, więc działa bez aktualizacji.
2. **Nazwy, menu i siatki modułów.** Tryb „Edytuj” widoczny tylko dla właściciela, zmiany zapisywane dopiero po „Zapisz”. Do tego historia wersji i zapis w tym lub we wszystkich sklepach dla wyglądu. Dzisiejsza kolejność menu każdego sklepu zostaje przeniesiona, a zmienia ją odtąd tylko właściciel.
3. **Nadpisywanie uprawnień i Ustawień sklepu** we wszystkich sklepach, z historią i startem nowego sklepu.
4. **Nagłówki stron i wyskakujących okien**, nazwy w aplikacji mobilnej.

## Ryzyka

- Etap 1 dotyka prawie każdego kontrolera. Pominięty endpoint oznacza błąd 403 albo za szeroki dostęp, dlatego test sprawdza, czy każdy endpoint jest przypisany do modułu.
- Dane wspólne dla wielu raportów (zakres sprzedaży, nomenklatura, podpowiedzi) muszą działać przy dowolnym jednym raporcie.
- Przesłane, a jeszcze nieprzyjęte propozycje hierarchii mają dawny zapis uprawnień i trzeba je przeliczyć przy przyjęciu.
