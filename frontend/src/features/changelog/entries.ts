/**
 * Lista zmian całego retilo (Ustawienia → Lista zmian): aplikacja w przeglądarce, aplikacja mobilna, panel
 * administratora i programy w sklepie (RetiloDo, ARetilo, kolektor).
 *
 * Uzupełniamy ją przy każdej zmianie widocznej dla pracowników, w tym samym commicie co zmiana: nowe wydanie na
 * górze, a zmiana cofnięta albo poprawiona przed wdrożeniem znika albo zmienia treść. Piszemy po polsku, językiem
 * pracownika sklepu (co może zrobić, co działa inaczej), bez nazw plików, klas i endpointów.
 */

export type ChangeKind = 'added' | 'changed' | 'fixed' | 'removed'

/** Gdzie zmiana jest widoczna; filtr na stronie listy zmian. */
export type ChangeArea =
  'Aplikacja' | 'Aplikacja mobilna' | 'Panel administratora' | 'RetiloDo' | 'ARetilo' | 'Kolektor'

export type Change = {
  kind: ChangeKind
  area: ChangeArea
  /** Moduł albo miejsce w aplikacji, np. „Logowanie”, „Moje konto”. */
  topic?: string
  text: string
}

export type Release = {
  /** Dzień wdrożenia, RRRR-MM-DD. */
  date: string
  /** Krótko, co przynosi wydanie (opcjonalnie). */
  title?: string
  changes: Change[]
}

export const CHANGELOG: Release[] = [
  {
    date: '2026-12-17',
    changes: [
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'Warzywo, które dostało nowy kod artykułu przy tym samym kodzie kreskowym, jest w propozycji jednym wierszem. Wcześniej sprzedaż, straty i stan rozdzielały się na stary i nowy kod.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'W propozycji zamówienia warzyw po rozwinięciu wiersza widać, ile danego warzywa bierze zwykle kuchnia. Ta ilość nie jest wliczona, bo zamówienie kuchni dokładasz osobno. Przy odejmowaniu stanu propozycja uwzględnia, że kuchnia weźmie część towaru jeszcze przed dostawą.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'Po włączeniu „Odejmuj stan magazynowy” propozycja dolicza zapas na lepszą sprzedaż: mniejszy przy warzywach, które często wyrzucamy, większy przy tych, które się nie marnują.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'Prognoza warzyw spokojniej reaguje na to, jak sprzedaż zmieniała się rok temu. Przed Bożym Narodzeniem i Wielkanocą nadal uwzględnia cały świąteczny wzrost.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'Promocja z gazetki wgranej w jednym sklepie podnosi prognozę warzyw we wszystkich sklepach, także w tych, które jej jeszcze nie wgrały.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'Przy sobotniej dostawie warzyw aplikacja podpowiada następną w poniedziałek, a nie w niedzielę, więc zamówienie starcza na cały weekend.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'Artykuł usunięty z kartoteki nie zabiera już swojej sprzedaży z prognozy warzyw. Oczywiste pomyłki w protokołach (np. 9405 sztuk zamiast 9) nie zmieniają zamówień.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: 'Dostawa z bazy pobrana w nocy czeka teraz na włączenie komputera sklepu. Dopiero wtedy ruszają zmiany cen mięsa, nowe artykuły i reszta wprowadzania, a warzywa trafiają do Kontroli cen zakupów świeżych.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Kody MEA',
        text: 'Kody MEA z nocnej dostawy wpisują się same, gdy komputer sklepu się włączy albo skończy inne makro. Wcześniej w sklepie z jednym wolnym komputerem trzeba było je zlecić ręcznie.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Kody MEA',
        text: 'Wpisywanie kodów MEA nie kończy się już błędem, gdy Mercalys wolno pracuje. Komputer sklepu czeka do 5 minut na każdy ekran i do 15 minut na koniec integracji.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zmiany cen',
        text: 'Zmiany cen mięsa z automatycznej dostawy z bazy wchodzą do Mercalys same. Wcześniej czekały, aż ktoś wprowadzi je ręcznie.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Oczekujące etykiety',
        text: 'RetiloDo 1.35: druk oczekujących etykiet nie kończy się już błędem, gdy Mercalys długo ładuje stronę po wybraniu formatu albo po kliknięciu Drukuj. Program czeka do 5 minut i idzie dalej, gdy tylko pojawi się lista etykiet. Gdy wszystko jest już wydrukowane i lista formatów jest pusta, makro nie zgłasza błędu, tylko wysyła ceny na kasy.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Komputery sklepu',
        text: 'Przy nieudanym makrze „Oczekujące etykiety i ceny na kasy” na liście ostatnich makr jest „Spróbuj ponownie”. Makro drukuje to, co jeszcze czeka w Mercalys, i wysyła ceny na kasy.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Sprzedaż za okres',
        text: 'Możesz połączyć sprzedaż kilku sklepów. W polu „Połącz ze sklepami” wybierasz sklepy, a raport pokazuje ich łączną sprzedaż i marżę razem z bieżącym sklepem oraz udział każdego z nich. Filtry, podział na okresy, wydruk i Excel też liczą wszystkie wybrane sklepy.',
      },
    ],
  },
  {
    date: '2026-12-16',
    changes: [
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Zamówienie warzyw',
        text: 'W Zakupach jest propozycja zamówienia warzyw i owoców: wybierasz dzień zamówienia i dostawy, a aplikacja liczy ilości ze sprzedaży, sezonu, promocji i strat. Gdy dużo trafia do strat, proponuje mniej. Różne gramatury, np. borówka 125 g i 250 g, liczą się razem. Stany magazynowe można włączyć, gdy będą się zgadzać. Kalendarz sezonowości jest wspólny dla wszystkich sklepów i można go poprawiać.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Raport protokołów',
        text: 'Raport nie zacina się już po rozwinięciu dużej pozycji. Artykuły pokazują się po 100 i dochodzą przy przewijaniu, a zaznaczanie działa od razu także na długiej liście. Sumy, wydruk i Excel dalej obejmują wszystkie artykuły.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Artykuły w sklepach',
        text: 'Raport domyślnie pomija zakupy w bazie i porównuje ceny od lokalnych dostawców. Zakupy w bazie pokazuje wybór „Wszyscy” w filtrze Dostawcy.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Nowe artykuły w Mercalys',
        text: 'Automatyczne wczytanie pliku z nowymi artykułami nie zatrzymuje się już od razu, gdy Mercalys po wczytaniu pliku wolno otwiera listę artykułów. Komputer czeka na każdy ekran do kilku minut i w razie potrzeby otwiera go ponownie, a na koniec integracji czeka do 45 minut zamiast 10.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Asystent AI',
        text: 'Asystentowi można wysłać zdjęcie produktu (aparatem, z pliku albo wklejone) lub podać jego nazwę czy kod EAN, a znajdzie go w kartotece. Gdy towaru u nas nie ma, pokaże dane z innych sklepów, do których masz dostęp.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Asystent AI',
        text: 'Napisz „mam ten towar i się nie czyta” i dodaj zdjęcie: asystent sprawdzi kod z opakowania i zaproponuje artykuł, do którego należy, także MIX kilku smaków. „Dopnij kod” zapisuje go na liście „Kody do dopięcia”. Na razie kod trzeba jeszcze wpisać w Mercalys ręcznie.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Asystent AI',
        text: 'Gdy towaru nie ma wcale, asystent pokaże przycisk „Załóż kartotekę”. Formularz jest już wypełniony danymi z faktury, innego sklepu albo propozycją AI. Po zatwierdzeniu komputer sklepu zakłada artykuł w Mercalys i od razu ustawia kaucję, a towarowi na wagę nadaje kod i PLU. Stan widać pod odpowiedzią i w „Nowe kartoteki”.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Nowe dostawy i Wprowadzanie danych',
        text: 'Nazwa nowego artykułu sprzedawanego na luz (cukierki, wędliny, sery i inne towary na wagę) nie ma już gramatury, np. „FLAKSI COCOA LUZ” zamiast „FLAKSI COCOA LUZ 500G”. Małe opakowania na sztuki dalej ją mają.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'Nowy artykuł kupiony wyjątkowo tanio (wyprzedaż albo promocja dostawcy) dostaje cenę sugerowaną taką, jak podobne artykuły w sklepie, np. 35,99 zł zamiast 0,49 zł. Uwaga o niskiej cenie zakupu zostaje, żeby ktoś tę cenę sprawdził.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'Zapis w nazwie typu „M33 10/8” (karton 10 opakowań po 8 sztuk w środku) nie dzieli już ceny opakowania: do sklepu wchodzi całe opakowanie z ceną z faktury.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'W podglądzie zdjęć dostawy można obrócić zdjęcie w lewo albo w prawo (obrót zostaje zapisany dla wszystkich) oraz wydrukować jedno zdjęcie albo wszystkie, każde na osobnej kartce. Zdjęcie dokumentu zrobione bokiem albo do góry nogami obraca się samo.',
      },
      {
        kind: 'added',
        area: 'Aplikacja mobilna',
        topic: 'Przyjęcie dostaw',
        text: 'Do dostawy można dodać kilka zdjęć dokumentu (każdą stronę) i kilka zdjęć palety, także kilka naraz z galerii, razem do 20. Pod zdjęciem są przyciski obrotu i usunięcia, a w czasie odczytu dokumentu można robić następne zdjęcia.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'Dostawa, której NIP dostawcy odczytał się ze zdjęcia z błędem w jednej cyfrze, sama dostaje właściwego dostawcę z listy i fakturę z KSeF. Wcześniej czekała na fakturę bez końca. Dotyczy też dostaw już zgłoszonych.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'Jedna faktura za kilka WZ: gdy WZ dostawy jest na fakturze, którą ma już inna dostawa, karta pokazuje „Na fakturze innej dostawy” z numerem tej faktury i nie czeka na własną. Po wprowadzeniu tamtej dostawy ta sama przechodzi do „Wprowadzone”. Zostaje do sprawdzenia, gdy ma rozbieżność ilości albo numer z samych cyfr.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'Faktura przypina się sama także wtedy, gdy z dokumentu odczytał się numer bez „FS” lub „FV” (np. „90/12/2026”), oraz gdy dostawa ma samą nazwę dostawcy bez NIP-u. Numer, który pasuje i do faktury, i do WZ na innej fakturze, dalej czeka na wybór ze zdjęcia albo ręczny.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Import danych',
        text: 'Raport kartoteki produktów można wgrać także bez kolumny CN. Kody CN zapisane wcześniej przy artykułach wtedy zostają.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Ustaw promocje',
        text: 'W trybie Makro przycisk „Z faktury” dodaje do promocji artykuły z faktury z KSeF, bez skanowania i kopiowania kodów. Fakturę znajdziesz po dostawcy, kwocie, numerze albo produkcie, który na niej jest. Przy każdym artykule widać cenę z tej faktury i średnią cenę z dostaw, a do promocji trafiają tylko zaznaczone. Cena z faktury wchodzi w kolumnę „Ost. zakup” (z podpisem „z faktury”) i od niej liczy się marża. Tak samo działa cena zakupu artykułów przeniesionych z Wprowadzania danych (podpis „z tabeli”). Cena za karton sama dzieli się na sztuki po cenie z wcześniejszych dostaw, a gdy nie da się tego ustalić, przy cenie jest żółty znak zapytania.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zamknij faktury',
        text: 'Na liście „Wygenerowane” od razu zaznaczone są tylko faktury z ostatniego skryptu, a nie wszystkie. Starsze można zaznaczyć ręcznie albo przez „Zaznacz wszystkie”.',
      },
    ],
  },
  {
    date: '2026-12-15',
    changes: [
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: 'W oknie wczytywania faktur zielone oznaczenie „Zakończona” z kilkoma dokumentami nie zasłania już numeru, dostawcy i kwoty faktury: dokumenty układają się w kolejnych liniach. Przy długiej nazwie dostawcy zawsze widać też IDWew albo „bez IDWew”.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: 'Kolumna EAN w tabeli jest szersza i pokazuje cały 13-cyfrowy kod zamiast skróconego wielokropkiem.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Agent sklepu',
        text: 'Komputer z agentem można wyłączyć na jakiś czas przełącznikiem „Włączony” w Ustawieniach sklepu. Nie zapisuje wtedy plików, nie pilnuje folderów i nie dostaje makr, a czekające makra przejmują inne komputery. Po włączeniu wraca do pracy z tymi samymi ustawieniami.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Raporty',
        text: '„Ceny zakupu w sklepach” nazywają się teraz „Artykuły w sklepach”. Nad ceną zakupu każdego sklepu jest cena sprzedaży, a obok cena w promocji, jeśli dziś trwa (bez promocji z gazetki). Przy nazwie widać markę i można po niej szukać.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Łączenie artykułów sklepów',
        text: 'W oknie „Połącz artykuły sklepów” można wybrać markę. Przy mięsie i drobiu marka artykułu jest wybrana od razu i dopiero w niej szuka się nazwy, więc łopatka wołowa nie podpowiada się już przy wieprzowej.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Asystent AI',
        text: 'Karta artykułu pod odpowiedzią zaczyna się od nazwy i marki, a zamiast jednego dostawcy pokazuje trzech ostatnich z datą dostawy. Doszły: ostatnia gazetka, ostatnia promocja z kasy i straty jako % sprzedaży w okresie, o który pytasz. Czego nie ma, tego karta nie pokazuje, a przy owocach i warzywach nie ma kartonu.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: '„Uzupełnij z AI” i nowe artykuły w dostawach: nazwę i markę podaje teraz mocniejszy model AI, żeby było mniej poprawek. Uzupełnianie może trwać kilka sekund dłużej.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'AI',
        text: 'Odczyt skanów WZ i etykiet, sprawdzanie nazw w gazetce, asystent AI i automatyczne wprowadzanie dostaw korzystają z nowszego modelu AI. Gdy jest przeciążony, odpowiada model zapasowy zamiast komunikatu o błędzie.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Zużycie AI',
        text: 'W ustawieniach sklepu, obok liczby tokenów, widać szacowany koszt AI w dolarach: razem i dla każdej funkcji.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Brakujący asortyment',
        text: 'Kategoria „Krótki termin” wypełnia się sama: trafia do niej towar spoza bazy, który po dostawie nagle sprzedawał się dużo szybciej niż jego rodzina i niż on sam wcześniej (wzrost całej rodziny, np. przed świętami, się nie liczy). Wraca do sprawdzenia, gdy po kolejnej dostawie sprzedaje się wyraźnie wolniej, albo gdy przeniesiesz go ręcznie.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Opracowanie gazetki',
        text: 'AI porównuje nazwy z gazetki z kartoteką dopiero po kliknięciu „Sprawdź nazwy przez AI”, a nie przy każdym wejściu. Sprawdza tylko pozycje do opracowania (bez kodu MEA), a nie całą gazetkę. Gazetka otwiera się od razu, z wynikami poprzedniego sprawdzania.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Opracowanie gazetki',
        text: 'Wyniki sprawdzania nazw przez AI nie przepadają, gdy w trakcie wystąpi błąd albo limit: sprawdzone pozycje zostają zapamiętane, a kolejne kliknięcie sprawdza tylko resztę.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Raport zerówek',
        text: 'Do raportu zerówek można wgrać złożone zamówienia (z Mercalys: zestawienie Wejścia/Wyjścia z ruchem „Zamówienie”, zapisane w Excelu). Raport pokazuje wtedy zamówioną ilość i ma filtr: wszystkie, bez zamówienia, zamówione. Wydruk, Excel i „Stwórz zamówienie” biorą to, co wybrano w filtrze.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Raport zerówek',
        text: '„Wydruk działów”: zaznaczasz działy i drukujesz ich zerówki od razu, każdy dział na osobnej kartce. Wybór działów zostaje na następny raz.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Import sprzedaży',
        text: 'Raport zamówień wgrany przez pomyłkę jako raport sprzedaży jest odrzucany. Oba mają te same kolumny, więc wcześniej zamówienia mogły zapisać się jako sprzedaż.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: 'Automatyczne wczytanie nowych artykułów z dostawy z bazy nie kończy się już od razu „brakiem wolnego komputera”, gdy rano komputery są wyłączone albo zajęte aktualizacją danych: czeka w kolejce i rusza na pierwszym wolnym komputerze.',
      },
      {
        kind: 'changed',
        area: 'RetiloDo',
        topic: 'Makro ze Schowka',
        text: 'W menu ikony przy zegarze jest „Wykonaj makro ze Schowka”: to samo co Alt+E, ale myszą. Przydaje się przy łączeniu przez AnyDesk, gdy skrót uruchamia makro na własnym komputerze zamiast w sklepie.',
      },
      {
        kind: 'changed',
        area: 'RetiloDo',
        topic: 'Zamykanie PDF po wydruku',
        text: 'Gdy Acrobat po wydruku bonu długo nie odpowiada, program czeka na niego do 90 sekund, a potem go zamyka i przypomina, żeby sprawdzić wydruk. Wcześniej zostawiał otwarty PDF, a Mercalys na niego czekał.',
      },
      {
        kind: 'changed',
        area: 'RetiloDo',
        topic: 'Nowe okno Mercalys',
        text: 'Program czyta i klika też strony nowego okna Mercalys (na silniku Edge), tylko na tym komputerze i bez zmian w samym Mercalys. Rozpoznaje też pytania „Tak / Nie” i komunikaty z „Fermer”, które są teraz wewnątrz okna Mercalys. Przed zatwierdzeniem pola sprawdza, czy wpisany kod, data albo cena weszły bez pomyłki, i poprawia zły wpis. W nowym oknie działają już zapis i zamknięcie dostawy, druk oczekujących etykiet i wysyłanie cen na kasy. Po wydruku bonu program czeka, aż Acrobat skończy, i dopiero wtedy zamyka PDF, a gdy Acrobat mimo to przestanie odpowiadać, podsumowanie podaje, w którym momencie. Pozostałe makra są jeszcze sprawdzane.',
      },
      {
        kind: 'changed',
        area: 'RetiloDo',
        topic: 'Skan okna Mercalys',
        text: 'Alt+R nad oknem Mercalys, w którym program nie rozpoznaje strony, opisuje teraz budowę okna i widoczne przyciski. Całość trafia do Schowka, żeby można było dostosować makra do nowego wyglądu Mercalys. Kolejny skan rusza także wtedy, gdy okno z poprzednim wynikiem jest jeszcze otwarte, a w menu ikony przy zegarze jest „Skanuj okno pod myszą za 5 s”.',
      },
    ],
  },
  {
    date: '2026-12-14',
    changes: [
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Raporty',
        text: 'Ceny zakupu w sklepach: w „Dostawcy” nowa opcja „Bez różnic z bazy” ukrywa towary, które wszystkie sklepy kupiły najtaniej z bazy (538, 88110), tylko w dniach, gdy baza miała inną cenę.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Raporty',
        text: 'Filtry nad raportami (sklepy, marka, dostawca, porównanie ze sklepami) nie powtarzają już nazwy dwa razy, a pola stoją równo z sąsiednimi.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Moje konto',
        text: 'Wygaszacz ekranu: po 5 minutach bez ruchu myszy i klawiatury Twoje tło aplikacji wypełnia cały ekran z dużym zegarem i datą. Ruch myszy albo klawisz go zdejmuje. Zostaje też na ekranie logowania po wylogowaniu. Bez ustawionego tła wygaszacza nie ma.',
      },
      {
        kind: 'added',
        area: 'Aplikacja mobilna',
        topic: 'Kiosk czasu pracy',
        text: 'Wygaszacz na kiosku: w trybie kart „Moje tło jako wygaszacz” ustawia tło konta kierownika. Po 5 minutach bez dotyku i odbić zdjęcie przykrywa ekran z zegarem; dotyk albo przyłożona karta go zdejmuje (karta odbija się jak zwykle). „Wyłącz wygaszacz” go usuwa.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Raport protokołów',
        text: 'Nowe filtry nomenklatury i marki: raport, sumy i wydruk pokazują tylko linie protokołów z wybranych rejonów, rodzin, podrodzin i marek.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Sprzedaż za okres',
        text: 'Nowe pole „Porównaj ze sklepem”: obok naszej sprzedaży stoi sprzedaż wybranego sklepu (swojego albo zaprzyjaźnionego) z tymi samymi filtrami: ilość, sprzedaż brutto i marża % obu sklepów oraz różnice, w każdym rejonie, rodzinie i artykule. Excel ma też kolumny drugiego sklepu.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Ceny zakupu w sklepach',
        text: 'Nowy widok „Tylko w jednym sklepie”: towary, które w wybranym okresie kupił tylko wskazany sklep, a pozostałe nie.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Ceny zakupu w sklepach',
        text: 'Raport wczytuje się kilka razy szybciej przy pierwszym otwarciu i po zmianie okresu.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Ceny na półce',
        text: 'Filtry nomenklatury i marki. Artykuł można oznaczyć jako zrobiony albo „nie poprawiamy” (jak w Ujemnych stanach): znika z raportu, dopóki ktoś go nie przywróci z listy „Oznaczone”.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Ceny na półce',
        text: 'Artykuł, któremu do marży wymaganej brakuje tylko przez zaokrąglenie ceny z ustawień sklepu (np. 25,99 zamiast 26,99), nie trafia już do raportu. Nad listą widać, ile takich pominięto.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Podsumowanie sprzedaży i strat',
        text: 'Rejony są ułożone po kolei według numeru, od 01 do 99, zamiast w grupach ze starego zestawienia (świeże, suche, przemysłowe…). Tak samo na wydruku, w aplikacji mobilnej i w budżecie rejonów w ustawieniach sklepu.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Raport protokołów',
        text: 'Przy grupowaniu po nomenklaturze (np. likwidacje) rejony, rodziny i podrodziny są ułożone po kolei według numeru, a nie od największej straty, także na wydruku. Kliknięcie nagłówka kolumny dalej sortuje po niej.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Raporty sprzedaży',
        text: 'Filtr marki w raportach Lista artykułów, Sprzedaż za okres i Topy sprzedażowe przelicza raport pół sekundy po ostatnim zaznaczeniu (albo od razu po zamknięciu listy), więc zaznaczanie kilku marek przeciągnięciem nie przycina strony.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Listy wielokrotnego wyboru',
        text: 'Listy wyboru marek, dostawców, sklepów i podobne wyglądają jak filtr nomenklatury: każda pozycja ma pole wyboru (widać, że można zaznaczyć kilka, także przeciągnięciem myszą), pole ma strzałkę do rozwinięcia, a na dole jest „Wyczyść”.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Oczekujące etykiety',
        text: 'RetiloDo 1.15: gdy po wydrukowaniu etykiet i potwierdzeniu wydruku Mercalys pokaże komunikat, że etykiety przetwarza inny użytkownik, makro zamyka komunikat, wchodzi w Oczekuje od nowa (w razie potrzeby czeka minutę, jak na początku) i kończy dany format. Potem wysyła ceny na kasy. Wcześniej taki komunikat kończył makro błędem.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Zamknij faktury',
        text: 'RetiloDo 1.15: powtórzone zamykanie faktur nie zgłasza już błędu „Sprawdź pominięte dostawy” przez faktury zamknięte w poprzednim przebiegu. Takich dostaw nie ma już na liście w Mercalys, więc podsumowanie pokazuje je jako „Już zamknięte wcześniej”, a makro kończy się poprawnie.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Faktura przypina się sama także wtedy, gdy jej numer ma przedrostek w nawiasie, np. „(S)FS-993/26/12/ZGKR”, a z dokumentu odczytano „FS-993/26/12/ZGKR”. Gdy limit AI do zdjęć się wyczerpie, wybór faktury ze zdjęcia robi mniejszy model, a jeśli i on nie odpowie, karta dostawy mówi, że automat spróbuje ponownie (wcześniej nic się nie działo bez słowa).',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Wędlina i ser z lady z nowym kodem dostawcy trafiają na artykuł z kartoteki, gdy dostawca ma artykuł o nazwie zawartej w nazwie z faktury i podobnej cenie zakupu (np. „PP.KS.SALCESON WŁOSKI POLSKIE PRZYSMAKI STANDARD” to „SALCESON WLOSKI”), zamiast propozycji nowego artykułu z wolnym kodem 24. Po ręcznym wyborze artykułu znika też nieaktualna uwaga o wolnym kodzie 24.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'W ustawieniach Przyjęcia dostaw dostawca może dostać przełącznik „Z faktur” (np. piekarnia, która przywozi towar na WZ, a fakturę za całość wystawia do KSeF). Jego faktura z KSeF sama pojawia się w „Do potwierdzenia”, bez zgłaszania dostawy telefonem. Po potwierdzeniu wprowadzasz ją jak każdą inną, ale ceny artykułów z kartoteki się nie zmieniają: wszystkie artykuły z faktury czekają na ceny w Kontroli cen zakupów świeżych (tak samo przy wprowadzaniu faktury tego dostawcy we Wprowadzaniu danych).',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Asystent AI',
        text: 'Nowe narzędzie Asystent AI: zadajesz pytanie zwykłym zdaniem („Ile sprzedało się wódki Ogiński od 1 do 30 listopada?”, „Ile kupiliśmy mleka w tym miesiącu?”, „Jaka była marża nabiału w poprzednim tygodniu?”), a asystent sprawdza sprzedaż, zakupy z przyjęć i marżę w danych sklepu. Przy odpowiedzi o artykuł od razu widać jego dane (stan, ceny, marża, dostawca), a „Otwórz kartę” pokazuje pełną kartę artykułu z wykresem po prawej stronie. Rozmowy zostają na liście po lewej; usuniętą można przywrócić. Dostęp nadaje się w Hierarchii (Asystent AI), a dane asystent pokazuje tylko z narzędzi, do których masz uprawnienia.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'AI wykrywa anomalie na fakturze: gdy kod z pozycji wskazuje w kartotece zupełnie inny towar (np. „OGONY WP” od dostawcy mięsa trafiało w „Piwoszki rybne”), pozycja dostaje uwagę „Anomalia”, a automat od razu szuka właściwego artykułu w asortymencie dostawcy. Bez trafienia artykuł przypisujesz w podglądzie, a wybór zapamięta się dla tego kodu.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Dostawa nie przypina już sama faktury wystawionej na inny sklep firmy (ten sam NIP, inny odbiorca). Wcześniej taka dostawa była „Gotowa do wprowadzenia”, a „Wprowadź” kończyło się błędem „Nie znaleziono faktury”. W „Przypnij fakturę” są tylko faktury tego sklepu.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Faktura wystawiona kilka tygodni po WZ (np. zbiorcza) przypina się sama, gdy ma dokładnie ten numer WZ co dostawa. Wcześniej dostawa czekała na fakturę, choć ta była już w KSeF.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Statusy w Nowych dostawach zmieniają się od razu (faktura przypięta, podgląd gotowy, dostawa zapisana przez komputer sklepu), bez odświeżania strony.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Sztuki w opakowaniu z nazwy w zapisie „ilość/sztuk” (np. „M33 10/8” przy 10 opakowaniach to 8 sztuk w opakowaniu). Wcześniej AI mnożyło obie liczby i wychodziła za niska cena zakupu sztuki.',
      },
      {
        kind: 'added',
        area: 'Kolektor',
        topic: 'Listy',
        text: 'Kolektor 1.18.0: w menu jest „Wyślij listę jeszcze raz”. Wysłaną listę można wysłać ponownie w całości (np. gdy plik nie dotarł na komputer albo protokół nie wszedł do Mercalys): po postawieniu na podstawce kolektor zapyta o wysyłkę, także z „Wyślij i zrób…”, a w retilo pojawi się nowa lista.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: '„Wprowadź całą dostawę” kończy dostawę sama, gdy różnice z bonem są razem warte mniej niż 1 zł (drobne resztki, których nie trzeba poprawiać). Przebieg pokazuje wtedy, ile było różnic i na jaką kwotę. Większe różnice dalej zatrzymują wprowadzanie.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zamknij faktury',
        text: 'Zamykanie faktur nie zatrzymuje się już po integracji na „nie pojawił się element btnB4_CreationCommande”. Gdy Mercalys po integracji jeszcze pracuje, makro ponawia otwarcie Obsługi BL przez około 2,5 minuty, zamiast od razu kończyć błędem.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Oczekujące etykiety',
        text: 'RetiloDo 1.14: etykiety, które zostały w tabeli po wydruku (np. doszły w trakcie drukowania), drukują się teraz przez ponowne wejście w ten sam format. Wcześniej makro próbowało je zaznaczyć przyciskiem „Zaznacz”, co w Mercalys nie działało, i trzeba było klikać każdy wiersz ręcznie.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Nowe artykuły',
        text: 'RetiloDo 1.13:makra działają przy włączonym Caps Lock. Wcześniej wczytywanie pliku nowych artykułów stawało na „Nie udało się wpisać ścieżki w oknie wyboru pliku”, bo Caps Lock odwracał wielkość wpisywanych liter.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Bony PDF',
        text: 'Bony PDF znów zamykają się całym oknem programu, a nie tylko jako dokument. Mercalys czeka, aż program PDF się zamknie, więc zostawiony pusty Acrobat zatrzymywał makro, nawet po ręcznym zamknięciu bonu. Ręczne zamknięcie wszystkich PDF-ów nie każe już makru czekać do końca limitu.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Dostawa z bazy',
        text: 'Wprowadzanie dostawy z bazy nie staje już po „Suma zaimportowanych zamówień”: makro samo zamyka bony PDF, na które czeka Mercalys (także 2-3 bony otwierane po kolei, w każdej chwili czekania), a gdy Mercalys po bonach wróci na stronę startową, makro samo otwiera Obsługę BL i idzie dalej.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Dostawa z bazy',
        text: 'Po zakończeniu dostawy z bazy Mercalys przechodzi na zakładkę Artykuł, jak po innych makrach, zamiast zostawać w Zamówieniach.',
      },
    ],
  },
  {
    date: '2026-12-13',
    changes: [
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Nowe dostawy mają filtry: wyszukiwarka (dostawca, NIP, numer dokumentu, opis, kto zgłosił), okres zgłoszenia, rodzaj (z dokumentem albo kurier), „Z rozbieżnością”, „Temperatura poza normą”, a w „Do wprowadzenia” etap (czeka na fakturę, podgląd, błąd…). Liczniki zakładek liczą się z filtrami.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Lista dostaw wczytuje się po 20 i dociąga kolejne przy przewijaniu, więc otwiera się szybko i pokazuje też dostawy starsze niż 30 dni.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Dostawa zgłoszona z telefonu drugi raz (ten sam numer dokumentu) nie wisi już bez końca jako „Czeka na fakturę z KSeF”: ma oznaczenie „Zgłoszona drugi raz” z informacją, kto i kiedy zgłosił tamtą i czy jest już wprowadzona. Taką dostawę wystarczy anulować.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Magazyn i produkty',
        text: 'Karta artykułu (też okno statystyk artykułu) otwiera się dużo szybciej: lista dostaw wczytywała się do kilku sekund, teraz trwa ułamek sekundy.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'W kontroli są tylko artykuły z nomenklatury 14, 24 i 46 według kartoteki sklepu. Inne towary z bonu bazy (baza podaje im rejon 14) już się nie pokazują, a artykuł przeniesiony do innej nomenklatury znika.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Każdy artykuł jest w tabeli raz, w najnowszej dostawie. Pod nim są jego inne dostawy z ostatnich 14 dni: dostawca, numer i data dokumentu, ilość i zakup netto (i nowa cena, jeśli wtedy ją zmieniono).',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Faktura pojawia się w kontroli od razu po zapisaniu we Wprowadzaniu danych albo w Przyjęciu dostaw, bez czekania na zamknięcie i bez odświeżania strony. Tabela odświeża się też sama, gdy ktoś zmieni ceny na innym komputerze.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: 'Automatyczne wprowadzanie dostawy z bazy nie pomija już bonu z nowymi artykułami, gdy po aktualizacji programu żaden komputer sklepu jeszcze się nie odezwał. Bon czeka w kolejce i rusza, gdy komputer z RetiloDo się włączy.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Czat',
        text: 'Szybkie pisanie i kasowanie w polu wiadomości nie zacina się już w długiej rozmowie.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Czat',
        text: 'Rozmowa po wejściu zostaje na najnowszych wiadomościach, zamiast czasem odskakiwać w górę. Gdy czytasz starsze, nowa wiadomość i odświeżenie rozmowy nie przesuwają już tekstu, który masz na ekranie.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Etykiety i ceny na kasy',
        text: 'RetiloDo 1.11 pracuje tylko w tym oknie Mercalys, które samo otworzyło na początku makra. Przy kilku otwartych Mercalysach makro oczekujących etykiet brało liczbę stron z innego okna (np. 317 stron z Wysyłania do Kas), uznawało format za za duży i stawało. Aktualizacja danych na kilku Mercalysach naraz działa jak dotąd.',
      },
    ],
  },
  {
    date: '2026-12-12',
    title: 'Dostawy z bazy same',
    changes: [
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Oferty hurtowni',
        text: 'Nowe narzędzie w Zakupach: oferty, które hurtownie wysyłają mailem na skrzynkę ofert, pojawiają się same. W oknie „Hurtownie” wpisujesz adresy (albo całą domenę) hurtowni, od których wczytujemy oferty; nadawcy plików spoza listy czekają tam do dodania jednym kliknięciem, a ich wcześniejsze maile wczytują się po dodaniu. Od 6:00 skrzynka jest sprawdzana co 20 minut, dopóki każda hurtownia nie przyśle dzisiejszej oferty, a „Odśwież pocztę” sprawdza ją od razu. Każdy towar ma zdjęcie (także taki, którego nie ma w kartotece), cenę netto, ilość w opakowaniu i znacznik kaucji, a towar z kartoteki dodatkowo cenę zakupu z różnicą w procentach i statystyki. Filtr pokazuje osobno nowe towary. Dostęp nadaje się w rangach („Oferty hurtowni”).',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Ceny na półce',
        text: 'Raport domyślnie pomija nomenklatury 24, 36, 46, 60, 61, 90 i 91. Listę zmienisz przyciskiem pomijanych w nagłówku raportu.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Ceny zakupu w sklepach',
        text: 'Rozwinięte dostawy zaczynają się we wszystkich sklepach w tej samej linii, także gdy sklep ma kilka cen albo dopiski pod ceną.',
      },
      {
        kind: 'changed',
        area: 'Panel administratora',
        topic: 'Żądania',
        text: 'Każde żądanie ma opis po polsku (np. „Lista faktur · Faktury KSeF”) zamiast samej ścieżki, a ścieżka jest w szczegółach. Ikonka przy żądaniu pokazuje, czy wywołała je osoba (otworzyła stronę, kliknęła), czy aplikacja sama w tle (liczniki w menu, obecność, programy w sklepie). Nowy filtr „Kto”, a w widoku „Wszyscy” kolejne żądania z tła zwijają się w jeden wiersz. Wyszukiwarka szuka też w opisach.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Korekta bonu',
        text: 'W korekcie bonu wpisanej ręcznie można zmienić cenę, a nie tylko ilość. Po zmianie ilości cena przelicza się sama tak, żeby wartość z bonu została (np. ser 1,2 po 28 zł poprawiony na 6 daje 5,60 zł za sztukę, razem dalej 33,60 zł), a wpisana ręcznie cena ma pierwszeństwo; wyczyszczenie pola przywraca wyliczoną.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Ujemne stany',
        text: 'Tabela raportu jest węższa i mieści się na mniejszych ekranach: EAN jest pod ITM8, ostatni dostawca i liczba dostaw pod datą ostatniej dostawy, a sprzedaż brutto pod ilością sprzedaną.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Raporty',
        text: 'Każdy raport ma szukajkę nad tabelą i przycisk „Excel”, a raporty bez własnego wydruku także „Drukuj”. Plik ma dokładnie to, co widać na ekranie: po filtrach, zakładkach i wyszukiwaniu (w Porównaniu sprzedaży i Raporcie lady z poziomami tak, jak są rozwinięte). Raporty, które miały już własny wydruk PDF, zachowują go obok.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Karty',
        text: 'Strzałka powrotu u góry strony i w nagłówku cofa do poprzedniego ekranu w tej samej karcie. Wcześniej potrafiła przeskoczyć do innej otwartej karty.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Raporty',
        text: 'Wszystkie raporty mają jeden układ: tytuł z aktualnością danych i opisem, karta filtrów z podpisem nad każdym polem (okres, tryby, nomenklatura, dostawca, przełączniki), kafelki sum, a nad tabelą jeden pasek z szukajką i przyciskami (Oznaczone, Zleć wszystkie, Excel, PDF, Drukuj).',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'MEA',
        text: 'Duże gazetki MEA (ponad 300 pozycji, np. gazetka 2/2027) znów pokazują sprzedaż tygodniową pod nazwą artykułu. Sprzedaż wczytuje się w trakcie przewijania, więc dokument otwiera się szybciej.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: 'Bon z bazy pobrany z portalu może wprowadzić się sam, po jednym naraz: ceny mięsa z BL, warzywa do Kontroli cen zakupów świeżych, nowe artykuły (spożywka na dostawcę 539, alkohol na 88110), ITM8, integracja i zakończenie, gdy nie ma różnic. Gdy w Obsłudze BL bazy nie ma bonu, komputer zapisuje plik dostawy dla programu sklepu i szuka bonu jeszcze raz. Kolejny bon dnia rusza po końcu poprzedniego, także gdy poprzedni stanął na różnicach. Włączysz to w Ustawieniach sklepu → Agent sklepu → Dostawy z bazy.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: '„Wprowadź całą dostawę” najpierw wczytuje na komputerze sklepu nowe artykuły z bonu, a gdy w Obsłudze BL bazy nie ma bonu, zapisuje plik dostawy i zbiera ITM8 jeszcze raz.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Dostawa z bazy',
        text: 'RetiloDo 1.10 zamyka bony PDF po jednym dokumencie, a sam Acrobat zostaje schowany do końca makra. Wcześniej bony pierwszego dostawcy (538) się zamykały, a przy pierwszym bonie kolejnego (88110) Acrobat stawał razem z makrem, więc „Wprowadź dostawę z bazy” trzeba było zatrzymywać Esc i puszczać drugi raz. RetiloDo nie wyciąga już na wierzch Acrobata, który przestał odpowiadać, tylko na niego czeka.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'MEA',
        text: 'W panelu artykułu dokumentu MEA promocja z gazetki (cena dla klienta, mechanizm, limit) jest zaraz pod zdjęciem, przed poprzednimi gazetkami. Poprzednie gazetki pokazują trzy ostatnie, a „Pokaż starsze” rozwija resztę.',
      },
    ],
  },
  {
    date: '2026-12-11',
    title: 'Protokoły od razu w Mercalys',
    changes: [
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Ceny zakupu w sklepach',
        text: 'Towar przyjęty pod kodem, który wcześniej miał inny artykuł (np. serek pod dawnym kodem ajvaru), nie zaniża już ceny tamtego artykułu. Przyjęcie trafia do towaru o tym samym EAN-ie, a gdy takiego nie ma, jest osobnym wierszem z dopiskiem „dawny kod”. Kody sklepu i wagi łączą przyjęcie z artykułem tylko wtedy, gdy artykuł miał ten kod w dniu dostawy.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Opracowanie gazetki',
        text: 'Gdy komputer sklepu pobierze z portalu Grupy Muszkieterów nowy plik „Utrzymywanie cen” albo jego aktualizację, osoby opracowujące gazetkę dostają powiadomienie z przyciskiem „Otwórz”, a przy „Opracowanie gazetki” w menu pojawia się licznik. Znika, gdy ktoś otworzy tę gazetkę; na liście „Wgrane wcześniej” jest oznaczenie „Nowa” i „z portalu”.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Kody MEA',
        text: 'Kody MEA z nowo wgranego bonu z bazy albo gazetki wolny komputer sklepu wpisuje sam. Kody wpisane przez komputer (także zlecone przyciskiem „Wpisz na wolnym komputerze”) są potwierdzane same, bez „Potwierdź wpisanie”; kod bez pliku w Mercalys zostaje na liście i wraca do makra najwcześniej po 3 godzinach, gdy komputer skończy inne makro albo przyjdzie nowa dostawa. Automat wyłączysz w Ustawieniach sklepu → Agent sklepu → Kody MEA.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Sprzedaż za okres',
        text: '„Poziom” działa też na tabelę na stronie: od razu otwiera ją do rejonów, rodzin albo podrodzin. „Artykuły” pokazuje wszystkie artykuły bez podziału na nomenklaturę, alfabetycznie, tak samo na wydruku i w Excelu.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zwroty do dostawcy',
        text: 'Filtry stanu nad listą zwrotów (Otwarte, Wszystkie i pozostałe) znów działają. Wcześniej kliknięcie nic nie zmieniało.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Dane z kolektorów',
        text: 'Listy z kolektorów (użyte i nieużyte) po 24 godzinach same przechodzą do zakładki „Archiwum”. Stamtąd dalej można je otworzyć i zrobić z nich protokół, wydruk albo Excel.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Ujemne stany',
        text: 'Przy każdym artykule każdy pracownik z dostępem do raportu może zaznaczyć „Zrobione” albo „Nie poprawiamy”. Taki artykuł znika z raportu na stałe, a przycisk „Oznaczone” pokazuje listę z przywracaniem.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Raport zerówek',
        text: 'Każdy pracownik z dostępem do raportu może zablokować artykuł: nie trafia już do zerówek ani na wydruk. Przycisk „Zablokowane” pokazuje listę z przywracaniem.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: 'Za wysoka marża (co najmniej 25 pkt ponad wymaganą, bez wymaganej od 60%) jest na czerwono jak za niska i ma swój filtr „Za wysoka marża”. Zwykle oznacza złą cenę zakupu albo ilość w opakowaniu. Artykuł w trwającej promocji z kasy się nie liczy.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Pozycja z za wysoką marżą dostaje uwagę „Za wysoka marża”, marża jest na czerwono, a automat czeka na sprawdzenie. Artykuł w trwającej promocji z kasy jest w porządku.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Dokumenty i faktury KSeF',
        text: 'Kwota wpisana w wyszukiwarkę (np. 1234,56 albo 1234) znajduje dokumenty i faktury z tą kwotą netto albo brutto, też korekty na minusie. Nowy filtr „Kwota od – do” (w dokumentach zakup netto albo sprzedaż brutto, w fakturach netto albo brutto).',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Wierność',
        text: 'Wierność liczy obrót z dostawcami DDD także po wgraniu uzupełnionego pliku obrotów z portalu, nie tylko po „Uzupełnij plik obrotów”, i od razu po wgraniu (wcześniej przez kilka minut pokazywała stary wynik bez DDD).',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Przypisz artykuły → Nowy artykuł: przycisk „Wolny kod 24” dla towaru na wagę bez kodu z opakowania (ser, wędlina z lady). Wpisuje pierwszy wolny kod, którego nie ma w kartotece ani w innej pozycji tej dostawy.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Nowa wędlina albo ser z faktury z wagą z ułamkiem (np. 3,456 kg) sam dostaje wolny kod 24, jednostkę kg i podrodzinę z działu Wędliny Trad albo Nabiał Trad. PLU założy potem automat PLU na kodach priorytetowych. Gdy nazwa podaje wagę poniżej 1 kg, pozycja dostaje uwagę, że to może być kawałek na sztuki, i czeka na sprawdzenie.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: 'Nowe artykuły z działów Nabiał Trad i Wędliny Trad (32, 33) idą do programu sklepu zawsze w kilogramach.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Nowy artykuł z faktury za mniej niż połowę ceny zakupu podobnych artykułów (np. piwo z wyprzedaży po 1 zł) dostaje uwagę „może to wyprzedaż albo promocja dostawcy” z ceną, za jaką podobne sprzedajesz. Taka dostawa nie wchodzi już sama, cenę sprzedaży ustalasz w podglądzie.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Podgląd „Wprowadź” porównuje cenę zakupu z trzech ostatnich dostaw artykułu (z datą i dostawcą po najechaniu), a nie z ceny w kartotece. Jedna tania dostawa nie zaniża porównania, a dużo niższa cena niż w ostatnich dostawach dostaje uwagę, że to może być cena promocyjna zakupu.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Przycisk „Cenówki” i „Utwórz cenówki” w powiadomieniu po zmianie cen: cenówki zmienionych artykułów zrobisz od razu, bez przechodzenia do Magazynu.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Zmiana cen z kilku dostaw naraz idzie jednym plikiem. Wcześniej powstawały dwa pliki o tej samej nazwie i makro wczytywało dwa razy ten sam zamiast obu.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zmiany cen',
        text: 'Makro zmian cen, makro cen zwykłych w promocji i makro przeceny od razu wysyłają nowe ceny na kasy, także uruchomione z komputera sklepu i ze schowka.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Magazyn',
        text: 'Przecenę z karty artykułu wyślesz na komputer sklepu przyciskiem „Wyślij na komputer sklepu”: sam wpisze ją w Mercalys i wyśle ceny na kasy, a cenówka czeka na liście.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Przycisk „Akceptuj dostawę” zamyka całą dostawę od razu: pozostałe artykuły zostają w obecnej cenie, a dostawa znika z listy, zamiast czekać. Pomyłkę cofniesz przyciskiem „Przywróć”.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Każdy artykuł połączysz z artykułem innego sklepu, także gdy sklep ma towar z tym samym EAN-em. Sklepy mają różne towary pod tymi samymi kodami, a połączenie ma pierwszeństwo przed EAN-em.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Zakupy warzyw nazywają się teraz Kontrola cen zakupów świeżych, bo trafia tam też mięso z lady. Stary adres strony dalej działa.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Kontrola cen zakupów świeżych',
        text: 'Nowe artykuły z faktury (warzywa i mięso z lady, których sklep jeszcze nie miał) też trafiają do sprawdzenia cen, z oznaczeniem „nowy”. Cenę zmienisz od razu, a ITM8 pojawi się po imporcie kartoteki.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Protokoły',
        text: 'Wprowadzanie protokołu w Mercalys rusza na komputerze sklepu. Wcześniej RetiloDo nie podejmował makra i od razu był błąd, a potem czekał, aż Mercalys sam wczyta plik, czego Mercalys nie robi. Po nieudanym wprowadzeniu jest „Spróbuj ponownie” w oknie protokołu i na liście makr, bez ponownego zapisywania pliku.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Lista artykułów',
        text: 'Filtry listy artykułów nie rozjeżdżają się już na mniejszym ekranie: pola w jednym rzędzie mają tę samą wysokość, a przełączniki nie wychodzą poza kartę.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        text: 'W listach wyboru z wyszukiwarką (np. Marka, Dostawca w Liście artykułów) kilka pozycji zaznaczysz naraz: wciśnij mysz na pierwszej i przejedź po kolejnych. Przy krawędzi lista sama się przewija.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Mięso z lady (rejony 24 i 46) z faktury nie dostaje już ceny sugerowanej: cena zostaje, a artykuł czeka na nową cenę w Zakupach warzyw, tak jak warzywa.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zakupy warzyw',
        text: 'Mięso z lady z wprowadzonych faktur też trafia do Zakupów warzyw. Gdy ten sam artykuł przyjdzie w nowszej dostawie, zanim zmienisz cenę, w tabeli zostaje tylko nowsza dostawa.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Dostawa wchodzi do programu sklepu po kolei: najpierw nowe artykuły, potem plik faktury, potem zmiana cen, a dopiero na końcu zamknięcie. Plik faktury powstaje dopiero wtedy, gdy makro założy nowe artykuły albo potwierdzisz, że są w Mercalys („Artykuły są w programie sklepu”). Zamknięcie czeka, aż zmiana cen wejdzie do programu („Czeka na zmianę cen”). Wcześniej program sklepu wczytywał fakturę bez nowych artykułów i przyjmował ją z błędami.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Gdy zamknięcie dostawy się nie uda, w karcie dostawy jest przycisk „Wygeneruj XML ponownie”: nowy plik faktury idzie do programu sklepu, a dostawa wraca do kolejki zamknięć.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Nazwy nowych artykułów przy automatycznym wprowadzaniu nie mają kropek: długie słowa skracają się bez kropki („NATU” zamiast „NATU.”), kropki z faktury znikają, a ułamek w gramaturze ma przecinek.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Okno „Przypisz artykuły” mieści się na ekranie: przewija się sama lista pozycji, a przyciski na dole są zawsze widoczne.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: 'Skan kodu skanerem w tabeli (np. w nazwie) nie otwiera już okna pobranych plików przeglądarki, tylko przechodzi do następnej komórki jak Enter. Tak samo w całej aplikacji okno pobranych nie wyskakuje po skanie.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Lista artykułów',
        text: 'Filtry mają podpisy i prostszą kolejność: Stan mag., Pochodzenie (z cadencier albo spoza), Promocja, Kaucja i Czy zakupiony. Przy kaucji wybierzesz, jaka to kaucja (np. puszka, butelka). Filtr „Aktywny” zniknął.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zakupy warzyw',
        text: 'Ceny w innych sklepach są szukane po kodzie EAN (albo po połączeniu artykułów), a nie po ITM8.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Zakupy warzyw',
        text: 'Pole nowej ceny stoi obok ceny sprzedaży, a marża od razu liczy się z wpisanej ceny. Dostawy i faktury można zwijać i rozwijać.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Wprowadzanie danych',
        text: '„Zapisz” (plik XML) i „Dodaj nowe artykuły” nie zapiszą tabeli, w której artykuł nie ma EAN-u albo ma kod zastępczy z faktury. Wpisz EAN z towaru albo przypnij pozycję do artykułu z kartoteki; okno sprawdzenia pokazuje pierwszy taki wiersz.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        text: 'Raporty, strony i okna, które się wczytują (topy, MEA, kody MEA, inwentury, gazetka, karty produkcji, weryfikacja piekarni, nomenklatura w filtrach, kolejki plików, dostawy z portalu, faktury do zamknięcia, cenówki, kalkulacje garmażu, przełączanie kont i inne), pokazują przesuwający się refleks z napisem zamiast samego tekstu, więc widać, że dane się ładują.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Czat',
        text: 'Nowa wiadomość na czacie pokazuje na dole ekranu zwinięty czat z rozmową i liczbą nieprzeczytanych, nawet gdy był zamknięty, a pasek miga, aż go rozwiniesz. Przycisk czatu w nagłówku rozwija zwinięty czat.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'W podglądzie dostawy pozycję bez artykułu albo ze złym artykułem dodasz jako nowy artykuł: „Nowy artykuł” w oknie przypisania, zeskanuj kod z opakowania, a AI podpowie nazwę i podrodzinę.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Pozycji dostawy przypiszesz też artykuł już wprowadzony do Mercalys, którego nie ma jeszcze w kartotece (czeka na raport): okno przypisania pokazuje takie artykuły osobno, a zeskanowany kod takiego artykułu od razu go przypisuje.',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Przyjęcie dostaw',
        text: 'Artykuł źle dobrany przez AI da się zmienić przy każdej pozycji połączonej przez AI, także przy nowym kodzie EAN uznanym za artykuł z kartoteki i przy nowym artykule („Zmień artykuł”).',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Protokoły',
        text: 'Po zapisaniu protokołu (likwidacje, potrzeby sklepu, reklama, darowizna, reprezentacja, MM) można go od razu wprowadzić w Mercalys na komputerze sklepu: komputer tworzy protokół, wczytuje plik, kończy go i drukuje w wybranej liczbie kopii albo bez wydruku.',
      },
      {
        kind: 'added',
        area: 'Kolektor',
        topic: 'Protokoły',
        text: 'Po wyborze protokołu przy wysyłce kolektor pyta o wydruk (1 kopia, 2 kopie, bez wydruku albo tylko plik), a komputer sklepu wprowadza protokół w Mercalys.',
      },
      {
        kind: 'added',
        area: 'RetiloDo',
        text: 'RetiloDo 1.08 czeka, aż Mercalys wczyta plik protokołu, i drukuje PDF w kilku kopiach.',
      },
      {
        kind: 'fixed',
        area: 'RetiloDo',
        topic: 'Oczekujące etykiety',
        text: 'RetiloDo 1.09: gdy po wydruku etykiet w tabeli zostają pozycje, najpierw je zaznacza (Zaznacz, Zatwierdź) i dopiero drukuje dalej. Gdy Mercalys stoi na innym ekranie i nie otwiera „Oczekuje”, klika Powrót i próbuje jeszcze raz.',
      },
    ],
  },
  {
    date: '2026-12-10',
    title: 'Bezpieczniejsze logowanie',
    changes: [
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Agent sklepu',
        text: 'Raporty z portalu Grupy Muszkieterów pobierają się same przez komputer sklepu: wykaz incydentów po każdym zakończeniu dostawy z bazy i plik utrzymywania cen gazetki (od poniedziałku do czwartku co ok. 2 godziny), który od razu wczytuje się do Opracowania gazetki. Login i hasło do portalu wpisuje się raz w Ustawieniach sklepu → Agent sklepu, tam też jest „Sprawdź teraz” i lista ostatnich sprawdzeń.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Raporty sprzedaży',
        text: 'Nowy raport „Wierność”: wierność sklepu na bieżąco, jak w raporcie z portalu, po rejonach i departamentach. Obrót z bazą to zakup z przyjęć od 538, 88110 i 16538, obrót z dostawcami DDD to zakup od dostawców z pliku obrotów, liczony jak na portalu po kolumnach pliku obrotów albo po nomenklaturze, a obrót wg FIFO to koszt sprzedaży. Kolumnę, która obejmuje kilka rejonów, sklep raz przypisuje do wiersza wierności. Lista dostawców DDD zapisuje się przy „Uzupełnij plik obrotów” w Obrotach z dostawcami.',
      },
      {
        kind: 'added',
        area: 'ARetilo',
        text: 'Wersja 1.20.0: główny komputer sklepu pobiera raporty ze stron portalu Grupy Muszkieterów (portal wpuszcza konto sklepu tylko z sieci sklepu).',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Incydenty',
        text: 'Z pliku incydentów zapisują się wszystkie kolumny: baza, opakowanie, ITM8 odpowiednika i „Czy zamawiać”.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Dostawa z bazy',
        text: '„Wprowadź całą dostawę” robi wszystko po kolei na wolnym komputerze sklepu: ustawia ceny mięsa z ceny BL (mięso w promocji dostaje cenę zwykłą makrem), przenosi warzywa do Zakupów warzyw, zbiera i uzupełnia ITM8, integruje bony, zapisuje różnice i bez różnic od razu kończy dostawę. Przy różnicach staje, pokazuje je i można wznowić.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Zakupy warzyw',
        text: 'Nowa strona w Zakupach: warzywa z dostaw z bazy i wprowadzonych faktur z ceną BL albo sugerowaną z marży, marżą, różnicą i cenami w innych sklepach (najdroższy sklep, a po rozwinięciu wszystkie, z procentem drożej lub taniej). Zaznaczonym można wpisać ceny sugerowane, „Zmień ceny” wysyła je do programu sklepu z cenówkami, a artykułom w promocji ustawia cenę zwykłą makrem. Każdą dostawę można wydrukować albo pobrać jako PDF.',
      },
      {
        kind: 'changed',
        area: 'Aplikacja',
        topic: 'Nowe dostawy',
        text: 'Warzywa z faktur nie dostają już ceny sugerowanej: zostają w starej cenie i po wprowadzeniu czekają w Zakupach warzyw. Zakładka „Warzywa i mięso” i ustawienia dostawców warzyw i mięsa zniknęły.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Zakup mięsa',
        text: 'Porównanie cen można od razu wydrukować albo pobrać jako PDF lub Excel, z tymi samymi ustawieniami co na ekranie (okres, sposób liczenia, sklepy).',
      },
      {
        kind: 'fixed',
        area: 'Aplikacja',
        topic: 'Zakup mięsa',
        text: 'Podgląd skanu WZ w Chrome wypełnia szerokość okna zamiast pokazywać małą stronę z paskiem przewijania.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Logowanie',
        text: '„Nie pamiętasz hasła?” na ekranie logowania: link do ustawienia nowego hasła przychodzi na adres e-mail konta i działa przez godzinę. Konto bez adresu dalej dostaje hasło tymczasowe od przełożonego.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Moje konto',
        text: 'Weryfikacja dwuetapowa: przy logowaniu oprócz hasła kod z aplikacji uwierzytelniającej na telefonie (Google Authenticator, Microsoft Authenticator) albo kod wysyłany na e-mail. Włącza ją każdy sam w Moim koncie.',
      },
      {
        kind: 'added',
        area: 'Aplikacja mobilna',
        topic: 'Logowanie',
        text: 'Kod weryfikacji dwuetapowej przy logowaniu w aplikacji na telefonie.',
      },
      {
        kind: 'added',
        area: 'Panel administratora',
        topic: 'Użytkownicy',
        text: 'Wyłączenie weryfikacji dwuetapowej konta, gdy pracownik zgubi telefon albo nie ma dostępu do poczty.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Moje konto',
        text: 'Powiadomienia o nowych wersjach RetiloDo i ARetilo (pasek u góry i licznik przy „Do pobrania”) są domyślnie wyłączone; każdy może je włączyć w Moim koncie.',
      },
      {
        kind: 'added',
        area: 'Aplikacja',
        topic: 'Ustawienia',
        text: 'Lista zmian całej aplikacji, programów w sklepie i aplikacji mobilnej (ta strona).',
      },
      {
        kind: 'removed',
        area: 'Aplikacja',
        topic: 'Do pobrania',
        text: 'Listy „Dodano / Zmieniono / Naprawiono” przy wgrywaniu programu i „Historia zmian” na karcie programu: zmiany programów są teraz tutaj, razem z resztą aplikacji.',
      },
    ],
  },
]
