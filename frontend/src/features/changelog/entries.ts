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
    date: '2026-12-11',
    title: 'Protokoły od razu w Mercalys',
    changes: [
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
