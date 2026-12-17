# Zamówienie warzyw

- Kategoria `ORDERS` (VIEW: propozycja i kalendarz, EDIT: ustawienie stanów, budowanie i poprawianie kalendarza), moduł `produceorder`, front `/zamowienia` (`features/produce-orders`, w menu w Zakupach; zakładki Propozycja i Kalendarz sezonowości), API `/api/stores/{storeId}/produce-orders` (V280). Warzywa i owoce = nomenklatura rodziny `1401`. To tylko propozycja: zamówienie wpisuje się w SOWA na portalu Grupy Muszkieterów, integracji nie ma.
- **Rodzaj** (`produce_kinds`, np. „Borówka”) łączy artykuły wszystkich sklepów, gramatur i krajów. Artykuł należy do rodzaju po znormalizowanej **nazwie** (`produce_kind_names`, `ReportText.normalize`), nie po ITM8, bo kody wracają do obiegu. Nazwa bez rodzaju (`kind_id` pusty) = to nie warzywo ani owoc.
- **Opakowania liczą się w kilogramach** (`component/ProduceArticle`): waga z nazwy, a bez niej z kartoteki. Borówka 125 g i 250 g to jedna prognoza i jeden procent strat; dodawanie sztuk byłoby błędem. Bez znanej wagi zostają sztuki, więc rodzaj może mieć dwa wiersze (kg i „na sztuki”). Przy artykule straty są pokazane osobno. Na wagę = w sprzedaży są ułamki. Do opakowań zbiorczych nie zaokrąglamy (ustalenie użytkownika).

## Kalendarz sezonowości

- Jeden dla wszystkich sklepów. `ProduceCalendarService` zbiera nazwy z 400 dni ze wszystkich aktywnych sklepów (takie same raz) i w tle woła Gemini (`GeminiProduceCalendarModel`, mocny model, `AiFeature.PRODUCE_CALENDAR`): lista rodzajów (także takich, których sklepy nie mają) → nazwy do rodzajów po 100 → sezony po 20 (popyt 0-100 i pochodzenie na każdy miesiąc, trwałość, podstawowy czy niszowy, uwaga). Do modelu idą nazwy i, przy opisie sezonu, sprzedaż rodzaju w 12 miesiącach wobec najlepszego miesiąca (0-100, razem ze sklepów z pełnym rokiem, `findMonthSales`), bez kwot i bez podziału na sklepy. Bez tego model zgadywał z ogólnej wiedzy: ogórek gruntowy „tylko latem”, choć u nas sprzedaje się cały rok.
- Rodzaje mają być **szerokie** (jabłka razem, ostre papryczki razem), bo na drobnych prognoza się sypie: pierwsze zapytanie dało 404 rodzaje, obecne 241 (77 podstawowych), około 6 minut i 30 zapytań. Artykuły i tak są w wierszu osobno.
- Każda paczka zapisuje się od razu, więc po błędzie ponowne uruchomienie pyta tylko o resztę; tak samo dochodzą nowe artykuły. Budowanie włącza człowiek (przycisk z potwierdzeniem, to kosztuje), nic nie startuje samo. Jedno naraz (`produce_calendar_runs`), przerwane restartem serwera dostaje `FAILED`.
- Poprawki: sezon, trwałość, nazwa, przenoszenie artykułu do innego rodzaju, usunięcie ze znacznikiem i „Przywróć”.

## Liczenie ilości

`ProduceDemand` (prognoza, bez bazy) i `OrderQuantity` (straty, zapas). Dla każdego rodzaju i dnia od dostawy do dnia przed następną dostawą (`coverDays`, bez świąt, chyba że sklep ma je otwarte w grafiku):

**poziom × dzień tygodnia × sezon × promocja**

- **Poziom**: sprzedaż z 56 dni, świeższe dni ważą więcej (połowa wagi po 10 dniach). Pomija do 3 dni z rzędu, w których towaru najpewniej zabrakło (dłuższa cisza liczy się jak zero), i dni sprzed powrotu do oferty. Średnia ze wszystkich dni wchodzi z wagą 5 dni (`FULL_RANGE_DAYS`): bez niej towary sprzedawane kilka razy w miesiącu były zawyżone ponad dwukrotnie. Pojedynczy dzień ponad 3 × typowy w okolicy (zakup firmy) jest przycięty.
- **Dzień tygodnia**: własny, a przy rzadkiej sprzedaży dociągany do całego stoiska.
- **Sezon i święta**: jak rok temu zmieniała się sprzedaż rodzaju między dzisiejszymi tygodniami a dniami zamówienia, ze wszystkich sklepów z historią; im mniej historii, tym bardziej według kalendarza. Przy Wielkanocy odpowiednikiem jest dzień względem świąt, nie data (`ProduceSeason.yearAgo`). Zmiana liczy się w części (`SEASON_POWER` 0,5), a w całości tylko przy Bożym Narodzeniu i Wielkanocy: pełna zeszłoroczna zmiana przesadzała. Przy 1 listopada pełna siła zawyżała o połowę.
- **Sprzedaż artykułu usuniętego z kartoteki** zostaje w prognozie (ten sam rodzaj sprzedaje się dalej pod nowym ITM8). Odpada tylko sprzedaż innego towaru spod ponownie użytego kodu (`article_epochs.next_from`).
- **Ten sam EAN pod nowym ITM8** (np. sklep założył lokalny 99046199 „PAPRYKA POMARANCZOWA LUZ KL1” zamiast centralnego 3424181, kod wagi ten sam): w podziale zamówienia na artykuły to jeden wiersz. ITM8, nazwę i jednostkę bierze aktywny, ostatnio sprzedawany artykuł, a udział, straty i stan są sumą (`Calculation.articles`). Łączymy tylko w obrębie rodzaju, bo krótkie kody sklepu bywają oddawane innym towarom.
- **Promocja**: gazetki i lista promocji; mnożnik z dawnych promocji rodzaju, bez nich 1,25. Głębokość obniżki nie poprawiała prognozy. Gazetka jest krajowa, więc wgrana w jednym sklepie działa we wszystkich (`shareLeaflets`); lista promocji z Mercalys tylko w swoim.
- **Kuchnia** (wydania RWREK, RWREP, do tego RWDA i RWPO) składa własne zamówienie, które sklep dokłada ręcznie (ustalenie 17.12.2026), więc nie wchodzi do `quantity`. Średnia z 56 dni (`ProduceDemand.dailyUse`, `ownUse`) jest tylko pokazana w szczegółach i pomniejsza stan, który doczeka dostawy. W 06713 to 11-12% zakupów (pieczarki, brokuły, papryka).
- **Pomyłka w protokole** (linia od 1000 zł i większa niż sprzedaż rodzaju z miesiąca, np. 9405 włoszczyzn zamiast 9) nie liczy się ani do strat, ani do wydań, tak samo jej cofnięcie.
- **Rodzaj, którego teraz nie sprzedajemy**: tylko w sezonie, z ilością z innych sklepów (na złotówkę stoiska) albo z naszej sprzedaży rok temu, i tylko gdy nie mamy go w drugiej jednostce (ziemniaki na wagę zamiast na sztuki). `missing` = podstawowy rodzaj w sezonie, którego nie ma nikt, bez ilości.
- **Straty** (protokoły PL: ilość dodatnia, wartość ujemna) zmniejszają zamówienie: do 5% zamawia się prognozę z drobnym dodatkiem na ubytek (najwyżej 2%), powyżej odejmuje się połowę nadwyżki, najwyżej 15%. Procent liczy się od pierwszego protokołu w sklepie (`findFirstLossDate`), bo sprzedaż z dni bez protokołów go zaniżała.
- **Stany** (`produce_order_settings.use_stock`, domyślnie wyłączone, bo stany warzyw się nie zgadzają): wyłączone = cała przewidywana sprzedaż, bez zapasu bezpieczeństwa (kumulowałby się z dostawy na dostawę). Włączone = odejmuje stan, który doczeka dostawy, i dolicza zapas (`OrderQuantity.buffer`) zależny od marży i prawdziwych strat rodzaju; cięcia za straty wtedy nie ma. Poprzedni zapas z trwałości z kalendarza zamawiał o wiele za mało (24-43% braków).
- **Data zamówienia z przeszłości** (do 180 dni) liczy tak, jakby nowszej sprzedaży nie było, i pokazuje obok prawdziwą sprzedaż (`sold`): tak sprawdza się prognozę.
- **Sprawdzenie 16.12.2026** na kopii danych produkcyjnych (zamówienia na 2 dni, 20.07-12.12.2026, kalendarz zbudowany ze sprzedaży sprzed tego okresu). Błąd = suma różnic w zł / sprzedaż. Sklep 06713 (73 zamówienia): prognoza 47%, te same dni tygodnia 51%, średnia z 4 tygodni 56%; nadmiar 25%. 10023: 48% / 52% / 59%, 10024: 50% / 55% / 58%. Na pierwszej wersji było 55% i nadmiar 33%. Granica jest blisko: średnia z tygodni przed **i po** zamówieniu myliła się o około 50%, bo zakupy pojedynczego rodzaju w 2 dni są przypadkowe. Wartość całego zamówienia różniła się od sprzedaży średnio o 12%. Parametry dobrane na 10023 i 10024, nie na 06713; zmiany połowy wagi (7-14 dni) dawały najwyżej pół punktu.
- **Porównanie z dostawami 06713, 17.12.2026** (74 zamówienia na wt., czw. i sob., 25.06-15.12.2026, symulacja na kopii danych: stany odtworzone z dokumentów, psucie dobrane do protokołów PL, braki liczone od sprzedaży i wydań w cenie zakupu):

  | | wyrzucone | braki |
  |---|---|---|
  | sklep (prawdziwe dostawy) | 80,6 tys. zł | 1,5% |
  | propozycja przed zmianami | 38,7 tys. zł | 16,5% |
  | teraz, bez stanów | 49,1 tys. zł | 7,4% |
  | teraz, ze stanami, 3 razy w tygodniu | 35,0 tys. zł | 4,8% |
  | **codziennie pn.-sob., ze stanami** | 38,5 tys. zł | 3,4% |
  | codziennie, ze stanami z dużym błędem | 36,9 tys. zł | 6,6% |
  | teraz, ze stanami z dużym błędem | 32,5 tys. zł | 8,0% |

  W wierszach „teraz” zamówienie kuchni to jej prawdziwe wydania z tych dni. Od lokalnych dostawców można zamawiać codziennie (ustalenie 17.12.2026), a obecny wzór zapasu jest wtedy najlepszy z wypróbowanych: większe zamówienia 3 razy w tygodniu z małymi uzupełnieniami dawały więcej braków przy tych samych stratach. W niedzielę nie ma dostaw, więc domyślne daty ją omijają (`nextDeliveryDay`); z niedzielą braki rosły do 7,2%, a w samą niedzielę do 25%. Przy ostrzejszym psuciu: sklep 113,9 tys. zł i 2,8%, teraz ze stanami 65,7 tys. zł i 5,6%. Braki sklepu są zaniżone z założenia, bo popyt znamy tylko ze sprzedaży. Przed inwenturą stany warzyw w 06713 mylą się o 20-25% wartości, co wystarcza do zamawiania. Siłę sezonu dobrano na 09575, 10023, 10024 i 10025, nie na 06713.
- Sprzedaż starsza niż 3 dni przed zamówieniem daje ostrzeżenie na stronie.

## Na później

Stały harmonogram zamówień i dostaw z zamówieniami pozaterminowymi, wysyłka do SOWA, prognoza pogody (dziś upał widać dopiero w sprzedaży po kilku dniach).

Testy: `ProduceDemandTests` (model), `ProduceOrderIntegrationTests` (model AI podstawiony).
