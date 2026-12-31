# MM między sklepami

Towar wydany z jednego sklepu i przeliczony w drugim. Backend: moduł `transfernote` (V316, V327, V335, V336, V339, V342), front `features/transfers`, telefon `app/transfer-count` i `app/transfers.tsx`, oba kolektory. Ustalenia z użytkownikiem z 29.12.2026, zmienione 30.12.2026.

## Zasady

- **Każda MM ma sklep docelowy i komplet plików.** Skądkolwiek powstaje (asystent, Wprowadzanie danych, Dane z kolektorów, kolektor, zamówienie garmażu), idzie przez `TransferIssueService`: protokół 6, PDF, Excel, XML i makro `PROTOCOL`. Dawne wyjścia bez sklepu odpowiadają 409 (`/data-entry/protocols/TRANSFER`, `/collector-lists/protocols/TRANSFER`, `orders/{id}/export/proto` przy tym samym NIP-ie). Przeniesienie stanu i gratisy dotyczą jednego sklepu, więc zostają bez zmian.
- **Każda MM ma parę albo korektę** (30.12.2026). Przyjęcie bez wydania zostaje na liście obu sklepów, aż ktoś wskaże wydanie, utworzy je albo skoryguje przyjęcie. „Wyjaśnione” go nie zamyka. Szczegóły w „MM bez pary”.
- **Tylko ten sam NIP** (`SameCompany`). Zamówienie garmażu dla sklepu z innym NIP-em zostaje przy pliku, z napisem „Inny NIP: potrzebna faktura”.
- **Drugi sklep widzi MM od razu po utworzeniu**, nie po makrze. Nieudane makro widzi i ponawia sklep wydający.
- **Wydanie na plus, przyjęcie na minus.** Osoba zawsze wpisuje zwykłe ilości, znak ustawia program.
- **Liczący widzi ilość z dokumentu** (od 30.12.2026; wcześniej była ukryta). `CountItem.issued`, a `issued` w panelu, raporcie i PDF-ach nie jest już przed nikim ukryte.
- **ITM8 jest w każdym sklepie inne, a kody od 2 (waga, sklep) znaczą w każdym inny towar.** `TransferOwnArticles` bierze artykuł bez pytania po oficjalnym EAN-ie, a przy kodzie od 2 tylko z tymi samymi słowami w nazwie (`TransferArticles.matchOther`). Krótki kod warzyw i owoców (poniżej 8 cyfr, np. 219380) też wymaga tych samych słów w nazwie, a szuka go `ProductCodeLinkService.owners`, bo zwykłe wyszukiwanie wzięłoby go za ITM8 (od 30.12.2026; wcześniej był pomijany); inaczej biuro wybiera artykuł przy „Przyjmij MM”. Na szkicu przyjęcia pod naszą nazwą jest „Na MM: …” z nazwą drugiego sklepu. Przyjęcie bez liczenia łączy z dokumentem według tej samej zasady, a nierozpoznany towar zostaje bez `itm8` (tylko `readName` i `source_*`), nigdy z ITM8 drugiego sklepu.
- **Ilości porównujemy co do 0,01, jak w Mercalys** (`TransferQuantities`, na froncie `quantityDifference`; od 30.12.2026). Waga na MM z aplikacji bywa co do grama (2,837), a dokument ma dwa miejsca (2,84): to nie jest różnica ani inna MM. Dotyczy statusu, różnic do wprowadzenia, rozpoznawania dokumentu z raportu, ostrzeżenia o drugim wprowadzeniu i podpowiedzi par. Zapisane ilości i pliki dla Mercalys zostają bez zmian.
- **Kto przeliczył, może też przyjąć na komputerze** (od 30.12.2026, potrzebna edycja MM; wcześniej musiała to być inna osoba). Kto wydał MM, ten jej nie liczy. Wyjątek: kierownik (Aderon) i właściciel.

## Przebieg

| Stan (`status`) | Napis | Co dalej |
|---|---|---|
| `WAITING` | Czeka na przeliczenie | magazynier w telefonie: „Przyjęcie MM” |
| `COUNTED` | Przyjęta, czeka na komputer | biuro: „Przyjmij MM” albo ołówek i poprawione ilości |
| `UNDERWAY` | Komputer przyjmuje | makro protokołu 6 na minus |
| `RECEIVED` | Zakończona | nic |
| `DIFFERENCE` | Zakończona, różnica | sklep wydający: „Wprowadź poprawki” albo „Nie zgadzam się” |
| `RECOUNT` | Do ponownego przeliczenia | magazynier liczy jeszcze raz i widzi powód |
| `WITHDRAWN` | Wycofana, a przy samym przyjęciu Skorygowana | nic |
| `UNISSUED` | Przyjęta bez wydania | „Wskaż wydanie”, „Utwórz MM” (wydający) albo „Skoryguj przyjęcie” (przyjmujący) |

- **Liczenie:** wszystkie artykuły (nazwa, marka, EAN; przy mięsie marka to jego rodzaj), obok ilość z dokumentu. Puste pole = ilość z dokumentu, brak towaru wpisuje się jako 0. Bez zmian przycisk to „Wszystko się zgadza”, ze zmianami „Dalej”; przed zatwierdzeniem lista różnic i liczba pozycji bez wpisu. Ilość z dokumentu wysyła ekran: `null` w `POST /counts` nadal znaczy 0, bo tak zapisuje brak starsza aplikacja mobilna. Można wpisać więcej, niż wydano (sprawdza biuro), dodać towar spoza listy i uwagę do pozycji. `counted_quantity` zostaje, a `quantity` to ilość po poprawce na komputerze (kto i kiedy: `changed_by`, `changed_at`).
- **Różnice** sklep wydający dostaje dopiero, gdy przyjęcie weszło do Mercalys. Brak = minus u wydającego (wydano 10, przyszło 8 → −2), nadwyżka = plus. „Wprowadź poprawki” robi MM z samymi różnicami (`POST /differences`), po niej oba sklepy mają zero różnic i widać ją przy MM jako „Poprawka sklepu”.
- **„Nie zgadzam się”** (`POST /disputes`, tabela `transfer_disputes`) wymaga opisu. Ponowne liczenie potwierdza ilości (`CONFIRMED`) albo tworzy poprawkę przyjęcia (`CORRECTED`), a jej linie to zmiany ze znakiem.
- **Wycofanie:** do przeliczenia tylko cała MM („Wycofaj całą MM”, `TransferNoteResponse.withdrawal`), pojedyncze ilości dopiero po zakończeniu.
- **„Wyjaśnione”** (różnica zostaje bez dokumentu) może wpisać tylko kierownik i właściciel.

## MM bez pary

Przyjęcie bez wydania to w bazie zawsze `transfer_notes` rodzaju RECEIPT bez źródła. Robi to `TransferPairService`, wystarcza edycja MM w jednym z dwóch sklepów, a do Mercalys samo połączenie nic nie wprowadza.

- **„Przyjęte w Mercalys, wskaż sklep”** (`receipts` w `GET /unassigned`, `POST /unassigned/{documentId}/sender`): przyjęcia z raportu od początku kontroli ilości, których nikt nie wydał. Podpowiadany jest jedyny sklep z wydaniem tego samego towaru. Wskazany sklep dostaje zadanie. „Zmień sklep” działa, dopóki nie ma pary ani korekty.
- **„Wskaż wydanie” i „To ta MM”** (`GET /pairs`, `POST /pairs`, cofnięcie `DELETE /pairs/{receiptId}`): podpowiedzi to MM z choć jednym wspólnym artykułem z 60 dni, najpierw zgodne w całości. Towar porównuje `TransferGoods` (oficjalny EAN albo te same słowa w nazwie), nigdy ITM8. Różnice idą zwykłą drogą. Czekające przeliczenie tej MM odpada. Sklep wskazany przy dokumencie razem z połączeniem (`linked_target_id`) znika przy cofnięciu. Cofnąć nie można po poprawkach.
- **„Utwórz MM”** (`POST /pairs/{receiptId}/issue`): wydający robi brakujące wydanie z przyjętym towarem. Po zatwierdzeniu łączy się od razu, więc nikt nie liczy. Taką MM można anulować dopiero po „Cofnij połączenie”.
- **„Skoryguj przyjęcie”** (`POST /pairs/{receiptId}/correction`): przyjmujący zdejmuje towar ze stanu, zawsze w całości. MM jest zamknięta dopiero, gdy korekta weszła do Mercalys.
- **Ochrona przed drugim wejściem:** „Przyjmij MM” przy takim samym przyjęciu bez wydania odpowiada 409 z `existing`; „To ta sama” łączy zamiast wprowadzać. Na stronie MM jest „Ta MM wygląda na już przyjętą”.
- **„Ruch wewnątrz sklepu”** (`/unassigned/{documentId}/dismissal`): gratisy, przeniesienie stanu. Tylko kierownik i właściciel, opis obowiązkowy. V342 cofnęła dawne „nie dla sklepu” bez opisu, więc te dokumenty wróciły na listę.

## Bez makra i poza programem

- **„Usuń z listy”** (`POST /dismissals`, przywrócenie `DELETE`, tabela `transfer_dismissals`): czekająca MM, której nie trzeba już liczyć, np. dawno wprowadzona. W Mercalys nic się nie zmienia, znika z liczenia, liczników i przypomnień, a wydający widzi, kto ją usunął. W panelu jest 30 dni w grupie „Usunięte z listy”, potem przywraca się ją z Raportu MM.

Tylko kierownik (Aderon) i właściciel. Wszystko da się cofnąć, a w MM zostaje, kto i kiedy.

- **„Wprowadzone ręcznie”** (`POST /{id}/entered`, cofnięcie `DELETE`): przeliczone przyjęcie albo MM, której makro czeka lub stanęło. Czekające makro jest anulowane, a protokół, którego sklep jeszcze nie zapisał, znika z kolejki plików (cofnięcie go przywraca). Makra w trakcie nie da się tak przerwać. Cofnąć nie można, gdy raport dopiął dokument albo drugi sklep już coś poprawił.
- **„Już w Mercalys”** (`GET /confirmations/documents`, `POST /confirmations`): przyjęcie bez liczenia, gdy osoba wskaże dokument przyjęcia z raportu. Ilości i różnice są z dokumentu, z dopiskiem „bez przeliczenia”. Bez dokumentu trzeba przeliczyć.
- **„Zaległe”** (`legacy`): MM sprzed uruchomienia panelu (data w `transfer_control_start`, wpisuje ją V336). Nie trzeba ich liczyć i nie ma przypomnień; zamyka je dokument albo sam opis, a wtedy przyjęte = wydane.
- **„Ta MM wygląda na już wprowadzoną”:** przed utworzeniem MM szukamy z 60 dni wydania z tymi samymi artykułami i ilościami (`TransferDocuments.same`). Serwer odpowiada 409 z `existing`, a osoba wybiera „To ta sama” (`documentId`, bez makra) albo „To nowa MM” (`separate`). Pyta strona i telefon; MM z kolektora zostaje wtedy szkicem.
- **„Wystawione w Mercalys, wskaż sklep”** (`GET /unassigned`): wydania z raportu bez sklepu, z podpowiedzią. Sklep zatwierdza człowiek (`/unassigned/{documentId}/store`). MM bez drugiego sklepu zamyka „Ruch wewnątrz sklepu”.

## Skąd powstaje

- **Panel** Zakupy → MM między sklepami (`/zakupy/mm`): przychodzące, wydane i niedokończone, pliki od razu przy każdej MM, Raport MM (dawniej w Dokumentach).
- **Wprowadzanie danych i Dane z kolektorów:** wybór protokołu MM pyta o sklep. Ujemnych ilości nie przyjmuje; ilość innego kodu artykułu przelicza na główny.
- **Kolektor** (MC3190 od 1.22.0, Android od 1.2.0): „Na jaki sklep?”, potem wydruk. MM powstaje od razu, autorem jest nazwa kolektora (`transfer_notes.device_name`), a lista się zamyka; dalszy towar to nowa lista i osobna MM. Nieznany artykuł albo starszy program (nie wysyła sklepu) zostawia szkic w „Niedokończonych”. Szczegóły w `kolektory.md`.
- **Garmaż:** „Utwórz MM” z zamówienia. Druga MM do tego samego zamówienia wymaga potwierdzenia, a gdy towar pojechał na innej MM, jest „Zrealizuj bez MM”. `POST /issue` niesie też `orderItems`, ilości wszystkich pozycji zamówienia: 0 nie trafia na MM, ale zapisuje się w zamówieniu i nie zostawia go otwartego.
- **Asystent:** szkic i „Utwórz MM” jak w `asystent-ai.md`. Przyjęcia już nie robi, kieruje do panelu.
- **MM z raportu dokumentów** ze wskazanym sklepem (`dokumenty.md`) też czeka w panelu na przeliczenie.

## API i uprawnienia

`/api/stores/{storeId}/transfer-notes`, kategoria `TRANSFERS`: VIEW ogląda i liczy, EDIT tworzy, przyjmuje i poprawia. V335 dała EDIT rolom z Wprowadzaniem danych (każdy poziom) oraz z edycją Garmażu albo Dokumentów, a VIEW rolom z Przyjęciem dostaw albo podglądem Dokumentów.

- `GET /board`, `/board/counts`, `/movement?noteId|documentId|receiptId` (w `corrections` poprawki sklepu wydającego), `POST /issue`.
- `GET /counts`, `/counts/sheet`, `POST /counts` (VIEW, bo liczenie to praca magazyniera).
- `POST /differences`, `/disputes`, `/{id}/approve`, `/{id}/retry`, `/{id}/cancel`.
- `GET /incoming` i `/incoming/count` są dla starszej aplikacji mobilnej, a `POST /receipts` każe ją zaktualizować (409).
- Zdarzenie na żywo `transfer-notes`. O każdej nowej MM i o tym, co z nią zrobić dalej, pisze czat (`TransferMatters`, rozmowa „Intermanage” w czat.md): zmiana w aplikacji sprawdza sklep w ciągu minuty, raport z Mercalys najpóźniej po 10 min. Osobny push i `action=notice` (`TransferNotices.inform`) zostały tylko przy MM wycofanej i poprawionej, gdzie nie ma nic do zrobienia. Push otwiera `/transfer-count` (jedną MM od razu na liście towarów) albo `/transfers` w sklepie, którego dotyczy.

## Przypomnienia

`TransferReminderJob`, co godzinę między 7:20 a 19:20, tylko z `TRANSFER_REMINDERS_ENABLED=true` (produkcja), w rozmowie „Intermanage” na czacie. Niczego nie blokują. Po 24 h magazynierom (nieprzeliczona) albo osobom z EDIT (nieprzyjęta, różnica), po 48 h kierownikom obu sklepów. Każde raz na etap (`transfer_reminders`), a MM starsze niż 14 dni i zaległe nie są przypominane.

MM bez pary (`PAIR`) i dokumenty bez wskazanego sklepu (`STORE`) przypominają się dalej: po 24 h osobom z EDIT, po 48 h kierownikom, potem co tydzień aż do zamknięcia, bez granicy wieku. Przy `PAIR` dostają je oba sklepy.

## W telefonie

- **Przyjęcie MM** (`app/transfer-count`, kafelek z licznikiem przy `TRANSFERS`): lista MM, potem wszystkie artykuły z wyszukiwarką u góry i aparatem. Skan przechodzi do ilości; kodu spoza MM nie dopisuje, tylko o tym mówi. Wpisane ilości zapisują się w telefonie po każdej zmianie (`lib/transfer-count-draft.ts`) i wracają po zamknięciu aplikacji.
- **MM między sklepami** (`app/transfers.tsx`): sam podgląd stanu. Przyjęcie i poprawki są na komputerze.
- **Starsza aplikacja w telefonie** (zakładki „Do przyjęcia / Raport / Różnice”, sprzed 29.12.2026) zamyka się na stanie, którego nie zna. Dlatego `GET /report` bez `allStatuses=true` oddaje tylko stany znane tamtej wersji: `COUNTED` i `RECOUNT` jako `UNDERWAY`, a wycofanych (`WITHDRAWN`) nie ma wcale (`TransferReportService.reportForOldPhones`). Przeglądarka wysyła `allStatuses=true`. Nowy stan MM trzeba dopisać i tam.

## Niesprawdzone

Protokół 6 z ujemną ilością na prawdziwym Mercalys, rozpoznawanie „to ta sama MM” i podpowiedzi sklepu i pary na prawdziwych raportach, korekta przyjęcia na prawdziwym Mercalys, kolektor MC3190 i Zebra w ręku, skan aparatem i push na prawdziwym telefonie. Testy: `TransferReceiptIntegrationTests`, `TransferNoteIntegrationTests`, `StorePartnerTransferIntegrationTests`, `CollectorIntegrationTests`.
