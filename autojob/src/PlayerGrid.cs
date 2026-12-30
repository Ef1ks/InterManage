using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace Intermanage.AutoJob;

/// <summary>Listy Mercalys: bony z listy, wiersze z przyciskami, zbieranie kodów, zamówienia z bazy, błędy pobrania, CN.</summary>
sealed partial class Player
{
    /// <summary>
    /// Obsługuje bony z listy strona po stronie: tylko wiersz z listy i z pustą kolumną dostaje kliknięcie, najwyżej raz,
    /// a pętla czeka na wpisanie wyniku. Kończy się, gdy każdy bon z listy ma wynik; podsumowanie mówi, czego nie było.
    /// </summary>
    string WebEachRow(string title, string grid, int column, string button, string nextPage, int maxCount,
        SortedDictionary<string, WantedItem> wanted, string[]? confirm, SortedDictionary<string, string> results)
    {
        var handled = new HashSet<string>();
        var count = 0;
        bool Accepts(object row) => WantedKey(row, wanted) != "";
        // Przed podsumowaniem czekamy jeszcze na wyniki klikniętych bonów: przy ostatnim bonie Mercalys wpisuje Nr Zamów
        // w ostatecznej postaci chwilę po kliknięciu.
        string Summary(string ending)
        {
            AwaitHandledResults(title, grid, column, wanted, handled, results, 15000);
            // Kliknięty bon potrafi po wygenerowaniu kodu przeskoczyć na inną stronę (lista wraca na pierwszą albo
            // sortuje się na nowo), a wyżej czytamy tylko widoczną: brakujące wyniki szukamy na wszystkich stronach.
            if (results.Count < wanted.Count)
                ScanResultPages(title, grid, column, nextPage, wanted, results);
            return ListSummary(wanted, results, count, ending);
        }
        while (true)
        {
            ReadResults(title, grid, column, wanted, results);
            if (results.Count >= wanted.Count)
                return Summary("Wszystkie bony z listy mają wynik.");
            if (count >= maxCount)
                return Summary("Osiągnięto limit " + maxCount + ".");
            var problem = WebSelectRow(title, grid, column, 15000, out var key, handled, Accepts);
            if (problem == "BRAK")
            {
                var first = FirstRowKey(title, grid);
                if (WebClick(title, nextPage, 2000) != "")
                    return Summary("Koniec listy.");
                if (!WaitForNewPage(title, grid, first, 8000))
                    return Summary("Koniec listy.");
                continue;
            }
            if (problem != "")
                return Summary("ZATRZYMANE: " + problem);
            problem = WebClick(title, button, 10000);
            if (problem != "")
                return Summary("ZATRZYMANE: " + problem);
            handled.Add(key);
            count++;
            if (confirm != null)
            {
                problem = ConfirmDialog(confirm[0], confirm[1], confirm[2], 30000);
                if (problem != "")
                    return Summary("ZATRZYMANE przy wierszu " + key + ": " + problem);
            }
            if (!WaitForRowResult(title, grid, column, key, 30000))
                return Summary("ZATRZYMANE: nie widać wyniku przy wierszu " + key + ". Sprawdź go ręcznie, makro nie kliknie go ponownie.");
        }
    }

    /// <summary>Klucz z listy dla wiersza; pusty kod na liście oznacza dowolnego dostawcę.</summary>
    static string WantedKey(object row, SortedDictionary<string, WantedItem> wanted)
    {
        var key = Ahk.ListKey(Html.CellText(row, 0), Html.CellText(row, 1));
        if (wanted.ContainsKey(key))
            return key;
        key = Ahk.ListKey(Html.CellText(row, 0), "");
        return wanted.ContainsKey(key) ? key : "";
    }

    static void ReadResults(string title, string grid, int column, SortedDictionary<string, WantedItem> wanted, SortedDictionary<string, string> results)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                foreach (var item in Html.GridRows(doc, grid))
                {
                    var key = WantedKey(item.Row, wanted);
                    var value = Html.CellText(item.Row, column);
                    if (key != "" && value != "" && value != "?")
                        results[key] = value;
                }
            }
        }
    }

    /// <summary>Czyta listę, aż każdy kliknięty bon ma wynik albo minie limit (strona po kliknięciu jeszcze się przeładowuje).</summary>
    void AwaitHandledResults(string title, string grid, int column, SortedDictionary<string, WantedItem> wanted, HashSet<string> handled,
        SortedDictionary<string, string> results, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            ReadResults(title, grid, column, wanted, results);
            var waiting = false;
            foreach (var rowKey in handled)
            {
                // handled trzyma klucz wiersza („numer / kod”), results klucz z listy WEBLIST
                var cells = rowKey.Split(new[] { " / " }, StringSplitOptions.None);
                var key = Ahk.ListKey(cells[0], cells.Length >= 2 ? cells[1] : "");
                if (!wanted.ContainsKey(key))
                    key = Ahk.ListKey(cells[0], "");
                if (wanted.ContainsKey(key) && !results.ContainsKey(key))
                    waiting = true;
            }
            if (!waiting || Tick >= deadline)
                return;
            Pause(300);
        }
    }

    /// <summary>
    /// Czyta wyniki ze wszystkich stron listy bez klikania wierszy: od pierwszej strony (przycisk jak następna strona,
    /// tylko „Premier” zamiast „Suivant”), potem następne, aż każdy bon ma wynik albo strony się skończą.
    /// </summary>
    void ScanResultPages(string title, string grid, int column, string nextPage, SortedDictionary<string, WantedItem> wanted,
        SortedDictionary<string, string> results)
    {
        var firstPage = Regex.Replace(nextPage, "Suivant", "Premier", RegexOptions.IgnoreCase);
        if (!Ahk.Eq(firstPage, nextPage) && PagerAvailable(title, firstPage))
        {
            var before = FirstRowKey(title, grid);
            if (WebClick(title, firstPage, 5000) == "")
                WaitForNewPage(title, grid, before, 15000);
        }
        for (var i = 0; i < 50; i++)
        {
            ReadResults(title, grid, column, wanted, results);
            if (results.Count >= wanted.Count || !PagerAvailable(title, nextPage))
                return;
            var before = FirstRowKey(title, grid);
            if (WebClick(title, nextPage, 5000) != "" || !WaitForNewPage(title, grid, before, 15000))
                return;
        }
    }

    static string ListSummary(SortedDictionary<string, WantedItem> wanted, SortedDictionary<string, string> results, int count, string ending)
    {
        var report = new StringBuilder("Kody utworzone teraz: " + count + "\nBony z listy: " + wanted.Count + "\n");
        var found = new StringBuilder();
        var missing = new StringBuilder();
        foreach (var pair in wanted)
        {
            if (results.TryGetValue(pair.Key, out var result))
                found.Append(pair.Value.Number).Append(" -> ").Append(result).Append('\n');
            else
                missing.Append(pair.Value.Number).Append(pair.Value.Code != "" ? " (dostawca " + pair.Value.Code + ")" : "").Append('\n');
        }
        if (found.Length > 0)
            report.Append("\nNr BL -> Nr Zamów:\n").Append(found);
        if (missing.Length > 0)
            report.Append("\nBEZ WYNIKU, sprawdź ręcznie:\n").Append(missing);
        return report + "\n" + ending;
    }

    /// <summary>Wynik widać, gdy kolumna wiersza się wypełni albo lista wróciła bez niego (inna strona, nowe sortowanie).</summary>
    bool WaitForRowResult(string title, string grid, int column, string key, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    var rows = Html.GridRows(doc, grid);
                    if (rows.Count == 0)
                        continue;
                    var present = false;
                    foreach (var item in rows)
                    {
                        if (Ahk.Eq(RowKey(item.Row), key))
                        {
                            present = true;
                            var value = Html.CellText(item.Row, column);
                            if (value != "" && value != "?") // „?” to jeszcze nie Nr Zamów
                                return true;
                        }
                    }
                    if (!present)
                        return true;
                }
            }
            if (Tick >= deadline)
                return false;
            Pause(200);
        }
    }

    bool WaitForNewPage(string title, string grid, string previous, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            var first = FirstRowKey(title, grid);
            if (first != "" && !Ahk.Eq(first, previous))
                return true;
            if (Tick >= deadline)
                return false;
            Pause(200);
        }
    }

    static string FirstRowKey(string title, string grid)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                var rows = Html.GridRows(doc, grid);
                if (rows.Count > 0)
                    return RowKey(rows[0].Row);
            }
        }
        return "";
    }

    /// <summary>Numer dokumentu i kod dostawcy: sam numer bywa taki sam u dwóch dostawców.</summary>
    static string RowKey(object row) => Html.CellText(row, 0) + " / " + Html.CellText(row, 1);

    /// <summary>Klik w wiersz zapisuje jego numer w ukrytym polu siatki: bez tego kolejny przycisk trafiłby w poprzednio zaznaczony wiersz.</summary>
    string WaitForSelection(object doc, string grid, GridRow item, long deadline)
    {
        if (item.Row is UiNode clicked)
        {
            var doubt = UiSelection.Confirm(clicked, item.Grid, Pause, out var retry);
            // Klik w wiersz potrafi przepaść, gdy strona stoi po bonie PDF albo jeszcze się przeładowuje: zaznaczony
            // zostaje pierwszy wiersz listy (09575, 30.12.2026, zamknięcie 18. faktury z 19). Ponowny klik w ten sam wiersz
            // niczego nie zmienia, a dalej makro idzie i tak dopiero po widocznym zaznaczeniu.
            for (var attempt = 2; retry != null && attempt <= 4; attempt++)
            {
                AutoClosePdfs();
                Pause(1000 * (attempt - 1));
                UiTrace.Add("wiersz nadal niezaznaczony, klik " + attempt + ": " + doubt);
                doubt = UiSelection.ClickAgain(retry, item.Grid, Pause, out retry);
            }
            return doubt == "" ? "" : "Nie widać, czy wiersz \"" + (Html.CellText(item.Row, 0) + " " + Html.CellText(item.Row, 1)).Trim()
                + "\" jest zaznaczony (" + doubt + ").";
        }
        while (true)
        {
            try
            {
                if (Ahk.Eq(Com.Str(Html.ById(doc, grid + "_hiddenFocus"), "value"), item.Index))
                    return "";
            }
            catch { }
            if (Tick >= deadline)
                return "Nie udało się zaznaczyć wiersza \"" + Html.CellText(item.Row, 0) + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// "" = widoczny wiersz o tym numerze jest (id jego przycisku w buttonId), "SKIP" = przefiltrowana lista ma mniej
    /// wierszy, inaczej opis problemu. Lista jest gotowa, gdy pole strony (filtr) ma ten tekst, a widoczne wiersze nie
    /// zmieniają się przez 0,5 s (pusta przez 2 s).
    /// </summary>
    string WebIfRow(string title, string page, string grid, string button, int number, string text, int timeoutMs, out string buttonId, out string seen)
    {
        buttonId = "";
        var deadline = Tick + timeoutMs;
        var pattern = new Regex(@"(?<!\d)" + Regex.Escape(text) + @"(?!\d)", RegexOptions.IgnoreCase);
        var lastState = "";
        long stableSince = 0;
        seen = "nie ma strony z polem \"" + page + "\""; // opis do błędu: co makro widziało ostatnio
        while (true)
        {
            var state = "";
            var found = "";
            foreach (var doc in PagesWith(title, page))
            {
                var filter = Com.Str(Html.ById(doc, page), "value");
                if (!Ahk.Has(filter, text))
                {
                    seen = "pole \"" + page + "\" ma wartość \"" + filter + "\"";
                    continue;
                }
                var visible = 0;
                var rows = new List<object>();
                var first = "";
                foreach (var item in Html.GridRows(doc, grid))
                {
                    if (!Html.IsShown(item.Row))
                        continue;
                    visible++;
                    var rowText = Html.RowText(item.Row);
                    if (first == "")
                        first = rowText;
                    if (pattern.IsMatch(rowText))
                        rows.Add(item.Row);
                }
                seen = "widoczne wiersze: " + visible + ", z tekstem: " + rows.Count + (first != "" ? ", pierwszy: \"" + first + "\"" : "");
                if (rows.Count >= number)
                {
                    foreach (var input in Html.Tags(rows[number - 1], "input"))
                    {
                        var id = Com.Str(input, "id");
                        if (id.EndsWith("_" + button, StringComparison.OrdinalIgnoreCase))
                            found = id;
                    }
                    if (found == "")
                        return "Wiersz " + number + " listy nie ma przycisku \"" + button + "\".";
                }
                state = visible + ":" + rows.Count + ":" + found;
                break;
            }
            if (state != "" && state == lastState)
            {
                // Przeskok do następnego kodu dopiero po 2 s takiej samej listy: chwilowo pusta lista w trakcie
                // filtrowania albo przeładowania nie może zakończyć kodu.
                if (Tick - stableSince >= (found == "" ? 2000 : 500))
                {
                    if (found == "")
                        return "SKIP";
                    buttonId = found;
                    return "";
                }
            }
            else
            {
                lastState = state;
                stableSince = Tick;
            }
            if (Tick >= deadline)
                return "Lista nie pokazała wierszy z tekstem \"" + text + "\" (" + seen + ").";
            Pause(100);
        }
    }

    sealed class RowButton
    {
        public object Doc = null!;
        public IntPtr Hwnd;
        public string Id = "";
        public string Text = "";
    }

    /// <summary>
    /// Przyciski w widocznych wierszach siatki: wiersz to TR nad przyciskiem z id `&lt;siatka&gt;__ctlN_&lt;przycisk&gt;`,
    /// więc siatka nie musi mieć setSelectedLigne (historia pobierania danych).
    /// </summary>
    static List<RowButton> RowButtons(string title, string grid, string button)
    {
        var found = new List<RowButton>();
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                if (!Html.PageLoaded(doc))
                    continue;
                foreach (var element in Html.Tags(doc, "input"))
                {
                    var id = Com.Str(element, "id");
                    if (!(Ahk.StartsWith(id, grid + "__ctl") && id.EndsWith("_" + button, StringComparison.OrdinalIgnoreCase) && Html.IsShown(element)))
                        continue;
                    var row = Html.GridRowOf(element, grid);
                    if (row != null)
                        found.Add(new RowButton { Doc = doc, Hwnd = hwnd, Id = id, Text = Html.RowText(row) });
                }
            }
        }
        return found;
    }

    /// <summary>"" = kliknięto przycisk wiersza pasującego do wyrażenia, "SKIP" = żadna z przejrzanych stron go nie ma.</summary>
    string WebRowButton(string title, string grid, string pattern, string button, string nextPage, int maxPages, int timeoutMs, out string seen)
    {
        var seenText = new StringBuilder();
        var deadline = Tick + timeoutMs;
        var page = 1;
        var signature = "";
        long stableSince = 0;
        while (true)
        {
            var rows = RowButtons(title, grid, button);
            foreach (var row in rows)
            {
                if (Ahk.Match(row.Text, pattern))
                {
                    Activate(row.Hwnd);
                    try
                    {
                        var element = Html.ById(row.Doc, row.Id);
                        if (element != null)
                        {
                            Html.ClickWithoutWaiting(row.Doc, element);
                            seen = seenText.ToString();
                            return "";
                        }
                    }
                    catch { }
                }
            }
            var current = rows.Count + ":" + (rows.Count > 0 ? rows[0].Text : "");
            if (current != signature)
            {
                signature = current;
                stableSince = Tick;
            }
            else if (rows.Count > 0 && Tick - stableSince >= 1000)
            {
                // Strona ustała i nie ma wiersza: następna strona albo koniec.
                seenText.Append("  strona ").Append(page).Append(": ").Append(rows[0].Text)
                    .Append(rows.Count > 1 ? "  …  " + rows[rows.Count - 1].Text : "").Append('\n');
                seen = seenText.ToString();
                if (page >= maxPages || nextPage == "" || !PagerAvailable(title, nextPage))
                    return "SKIP";
                if (WebClick(title, nextPage, 5000) != "")
                    return "SKIP";
                page++;
                var first = rows[0].Text;
                var waitUntil = Tick + 15000;
                while (true)
                {
                    Pause(200);
                    var fresh = RowButtons(title, grid, button);
                    if (fresh.Count > 0 && fresh[0].Text != first)
                        break;
                    // Ta sama strona po kliknięciu: to była ostatnia (przycisk nie zawsze jest wyłączony), więc wiersza nie ma.
                    if (Tick >= waitUntil)
                        return "SKIP";
                }
                signature = "";
                continue;
            }
            if (Tick >= deadline)
            {
                seen = seenText.ToString();
                return rows.Count == 0 ? "Nie pojawiła się lista \"" + grid + "\" z przyciskami \"" + button + "\"." : "SKIP";
            }
            Pause(100);
        }
    }

    /// <summary>
    /// "" = warunek spełniony, "EMPTY" = przy `all` tabela pusta przez 3 s, inaczej opis problemu. `all` = co najmniej
    /// jeden wiersz i każdy pasuje; `none` = tabela bez wierszy przez 1 s (z wyrażeniem: każdy pozostały pasuje);
    /// `page` = jak `all`, ale wyrażenie sprawdza tekst całej strony.
    /// </summary>
    string WebGridWait(string title, string element, string condition, string pattern, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        long since = 0;
        var lastState = "";
        var seen = "nie ma strony z elementem \"" + element + "\"";
        while (true)
        {
            var state = "";
            var total = 0;
            var matching = 0;
            foreach (var doc in PagesWith(title, element))
            {
                total = 0;
                matching = 0;
                var first = "";
                foreach (var item in Html.GridRows(doc, "*"))
                {
                    if (!Html.IsShown(item.Row))
                        continue;
                    total++;
                    var text = Html.RowStateText(item.Row);
                    if (first == "")
                        first = text;
                    if (pattern != "" && Ahk.Match(text, pattern))
                        matching++;
                }
                if (condition == "page")
                {
                    var body = "";
                    try { body = Regex.Replace(Html.BodyText(doc).Replace('\u00A0', ' '), "[ \t]+", " "); } catch { }
                    matching = Ahk.Match(body, pattern) ? total : 0;
                }
                state = total + ":" + matching;
                // Pierwszy wiersz w opisie: bez niego błąd nie mówi, jak Mercalys pokazuje stan wiersza.
                seen = "wiersze: " + total + ", pasujące: " + matching + (first != "" ? ", pierwszy: " + Ahk.Left(first, 200) : "");
                break;
            }
            if (state != lastState)
            {
                lastState = state;
                since = Tick;
            }
            if (state != "")
            {
                if (condition == "none" && (pattern == "" ? total == 0 : matching == total) && Tick - since >= 1000)
                    return "";
                if (condition == "all" || condition == "page")
                {
                    if (total > 0 && matching == total && Tick - since >= 500)
                        return "";
                    if (total == 0 && Tick - since >= 3000)
                        return "EMPTY";
                }
            }
            if (Tick >= deadline)
                return "Tabela nie doszła do stanu \"" + condition + "\" (" + seen + ").";
            Pause(200);
        }
    }

    /// <summary>Zaznacza wiersz z tekstem w kolumnie (bez spacji i wielkości liter) i sprawdza, że zaznaczenie się przyjęło.</summary>
    string WebPickRow(string title, string grid, int column, string text, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var wanted = Ahk.ListKey(text, "");
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    foreach (var item in Html.GridRows(doc, grid))
                    {
                        if (Ahk.ListKey(Html.CellText(item.Row, column), "") == wanted)
                        {
                            Activate(hwnd);
                            try
                            {
                                Html.ClickWithoutWaiting(doc, item.Row);
                                return WaitForSelection(doc, grid, item, deadline);
                            }
                            catch { }
                        }
                    }
                }
            }
            if (Tick >= deadline)
                return "Nie ma wiersza \"" + text + "\" na liście \"" + grid + "\".";
            Pause(100);
        }
    }

    /// <summary>Zaznacza pierwszy wiersz, którego tekst pasuje do wyrażenia. Lista bez takiego wiersza przez 2 s to błąd, bez czekania do limitu.</summary>
    string WebPickRowMatching(string title, string grid, string pattern, int timeoutMs, out bool missing)
    {
        missing = false;
        var deadline = Tick + timeoutMs;
        long gridSince = 0;
        long pageSince = 0;
        while (true)
        {
            var gridFound = false;
            var pageLoaded = false;
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    if (Html.PageLoaded(doc))
                        pageLoaded = true;
                    var rows = Html.GridRows(doc, grid);
                    // Pusta lista (siatka bez wierszy, np. bon bez pliku 88110) też jest listą: wiersza na niej nie będzie.
                    if (rows.Count > 0 || Html.GridPresent(doc, grid))
                        gridFound = true;
                    foreach (var item in rows)
                    {
                        if (Ahk.Match(Html.RowText(item.Row), pattern))
                        {
                            Activate(hwnd);
                            try
                            {
                                Html.ClickWithoutWaiting(doc, item.Row);
                                return WaitForSelection(doc, item.Grid, item, deadline);
                            }
                            catch { }
                        }
                    }
                }
            }
            if (gridFound)
            {
                if (gridSince == 0)
                    gridSince = Tick;
                else if (Tick - gridSince >= 2000)
                {
                    missing = true;
                    return "Na liście nie ma wiersza pasującego do \"" + pattern + "\".";
                }
            }
            else if (pageLoaded)
            {
                // Strona wczytana, a listy nie ma (Mercalys nie rysuje pustej siatki): pliku też nie ma.
                if (pageSince == 0)
                    pageSince = Tick;
                else if (Tick - pageSince >= 4000)
                {
                    missing = true;
                    return "Nie ma listy \"" + grid + "\" w oknie \"" + title + "\".";
                }
            }
            if (Tick >= deadline)
            {
                missing = gridFound;
                return gridFound ? "Na liście nie ma wiersza pasującego do \"" + pattern + "\"." : "Nie ma listy \"" + grid + "\" w oknie \"" + title + "\".";
            }
            Pause(100);
        }
    }

    /// <summary>
    /// Kod z wiersza: z podanej kolumny albo (auto) z pierwszej komórki z samym kodem do 8 cyfr, także dopełnionym zerami
    /// do 13. Bez zer wiodących; "" = wiersz nie ma kodu.
    /// </summary>
    static string RowCode(object row, string column)
    {
        if (Ahk.IsInteger(column))
        {
            var text = Html.CellText(row, Ahk.Int(column));
            return Regex.IsMatch(text, @"^\d+$") ? Ahk.LTrimZeros(text) : "";
        }
        foreach (var cell in Html.Cells(row))
        {
            var text = Com.Str(cell, "innerText").Replace('\u00A0', ' ').Trim();
            if (Regex.IsMatch(text, @"^0*\d{5,8}$"))
                return Ahk.LTrimZeros(text);
        }
        return "";
    }

    /// <summary>Wiersze siatki z pierwszej strony okna, która ją ma; czeka, aż strona się wczyta.</summary>
    List<GridRow> VisibleGridRows(string title, string grid, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    var rows = Html.GridRows(doc, grid);
                    if (rows.Count > 0)
                        return rows;
                }
            }
            if (Tick >= deadline)
                return new List<GridRow>();
            Pause(200);
        }
    }

    /// <summary>Numer bieżącej strony i ostatniej z listy stron (pgrDetail_ddlGoTo); puste, gdy listy stron nie ma.</summary>
    static (string Current, string Last) PagerState(string title, string field)
    {
        if (field == "")
            return ("", "");
        foreach (var hwnd in Win.List(title))
        {
            foreach (var item in Html.FindElements(Html.Documents(hwnd), field))
            {
                try
                {
                    var options = Com.Get(item.Element, "options");
                    var count = Com.Length(options);
                    return (Com.Str(item.Element, "value"), Com.Str(Com.Item(options, count - 1), "value"));
                }
                catch { }
            }
        }
        return ("", "");
    }

    string PageSignature(string title, string grid, string field)
    {
        var rows = VisibleGridRows(title, grid, 0);
        return PagerState(title, field).Current + "|" + (rows.Count > 0 ? Html.RowText(rows[0].Row) : "");
    }

    /// <summary>Numer bonu do porównania: same cyfry bez zer wiodących.</summary>
    static string BonDigits(string text) => Ahk.LTrimZeros(Regex.Replace(text, @"\D", ""));

    /// <summary>Ten sam bon: numery równe albo jeden jest końcówką drugiego (lista może pokazywać numer bez przedrostka), od 6 cyfr.</summary>
    static bool SameBon(string shown, string wanted)
    {
        if (shown == "" || wanted == "")
            return false;
        if (shown == wanted)
            return true;
        var shorter = shown.Length < wanted.Length ? shown : wanted;
        var longer = shown.Length < wanted.Length ? wanted : shown;
        return shorter.Length >= 6 && longer.EndsWith(shorter, StringComparison.Ordinal);
    }

    /// <summary>
    /// Ze stron listy zbiera kody z wierszy z tym tekstem (np. „ITM nie istnieje”), bez powtórzeń i zer wiodących, i kładzie
    /// je do Schowka. Kody z kolejnych WEBCOLLECT w jednym makrze sumują się w Schowku.
    /// </summary>
    string WebCollect(string title, string grid, string text, string column, string nextPage, string pageField, bool stopOnEmptyPage,
        Collected collected, string bonColumn, string bonNumber, out string problem)
    {
        problem = "";
        var codes = new List<string>();
        var seen = new HashSet<string>();
        var pages = 0;
        var matched = 0;
        var withoutCode = 0;
        var wanted = Ahk.Collapse(text);
        var wantedBon = BonDigits(bonNumber);
        while (true)
        {
            var rows = VisibleGridRows(title, grid, 30000);
            if (rows.Count == 0)
            {
                problem = "Nie ma listy \"" + grid + "\" w oknie \"" + title + "\" (strona " + (pages + 1) + ").";
                return "";
            }
            pages++;
            var pageMatched = 0;
            if (wantedBon != "" && Ahk.IsInteger(bonColumn))
            {
                foreach (var item in rows)
                {
                    var shown = Html.CellText(item.Row, Ahk.Int(bonColumn));
                    if (!SameBon(BonDigits(shown), wantedBon))
                    {
                        problem = "Otworzył się inny bon: na liście jest \"" + shown + "\", a miał być " + bonNumber + ". Nic nie zebrano z tego pliku.";
                        return "";
                    }
                }
            }
            foreach (var item in rows)
            {
                if (!Ahk.Has(Html.RowText(item.Row), wanted))
                    continue;
                matched++;
                pageMatched++;
                var code = RowCode(item.Row, column);
                if (code == "")
                {
                    withoutCode++;
                    continue;
                }
                if (seen.Add(code))
                    codes.Add(code);
            }
            if (stopOnEmptyPage && pageMatched == 0)
                break;
            var state = PagerState(title, pageField);
            if (state.Current != "" && state.Current == state.Last)
                break;
            if (pages >= 500 || !PagerAvailable(title, nextPage))
                break;
            var before = PageSignature(title, grid, pageField);
            problem = WebClick(title, nextPage, 5000);
            if (problem != "")
                return "";
            var deadline = Tick + 20000;
            while (true)
            {
                Pause(200);
                var after = PageSignature(title, grid, pageField);
                if (after != before && VisibleGridRows(title, grid, 0).Count > 0)
                    break;
                if (Tick >= deadline)
                {
                    problem = "Lista nie przeszła na stronę " + (pages + 1) + ".";
                    return "";
                }
            }
        }
        // Kody z tej listy dochodzą do zebranych wcześniej w tym makrze; Schowek ma zawsze wszystkie.
        lock (collected)
        {
            foreach (var code in codes)
            {
                if (collected.Seen.Add(code))
                    collected.Codes.Add(code);
            }
        }
        App.SetClipboard(string.Concat(collected.Codes.Select(code => code + "\r\n")));
        var shownCodes = new StringBuilder();
        for (var i = 0; i < codes.Count; i++)
        {
            if (i >= 40)
            {
                shownCodes.Append("… i ").Append(codes.Count - 40).Append(" więcej\n");
                break;
            }
            shownCodes.Append(codes[i]).Append('\n');
        }
        var result = (bonNumber != "" ? "Bon " + bonNumber + ":\n" : "") + "Przejrzane strony: " + pages + "\nWiersze z błędem \"" + text + "\": " + matched + "\n";
        if (withoutCode > 0)
            result += "BEZ KODU ITM8 (sprawdź ręcznie): " + withoutCode + "\n";
        result += codes.Count == 0 ? "Nie ma kodów w tym pliku.\n" : "Kody z tego pliku: " + codes.Count + "\n" + shownCodes;
        result += collected.Codes.Count == 0 ? "\nSchowek jest pusty.\n"
            : "\nKody w Schowku razem: " + collected.Codes.Count + ". Wklej je w retilo (Uzupełnij ITM8).\n";
        return result;
    }

    // --- Dostawa z bazy: zamówienia oczekujące i wybrane ---
    // Budowy obu list nie znamy ze skanu, więc wiersze rozpoznajemy po treści, a każdy krok sprawdzamy po skutku.
    // Nierozpoznana lista zatrzymuje makro z opisem wierszy, zanim cokolwiek się zapisze.

    /// <summary>Nazwa do porównania: same wielkie litery łacińskie i cyfry.</summary>
    static string NameKey(string text) => Regex.Replace(text.ToUpperInvariant(), "[^A-Z0-9]", "");

    /// <summary>Nazwa dostawcy w wierszu (lista może ją uciąć, więc wystarczy początek).</summary>
    static bool HasSupplierName(string text, string name)
    {
        var key = NameKey(name);
        return key != "" && NameKey(text).Contains(Ahk.Left(key, 10));
    }

    /// <summary>Data DD/MM/RRRR albo DD/MM/RR jako RRRRMMDD; "" bez daty.</summary>
    static string DateKey(string text)
    {
        var found = Regex.Match(text, @"(?<!\d)(\d{2})[/.\-](\d{2})[/.\-](\d{4}|\d{2})(?!\d)");
        if (!found.Success)
            return "";
        var year = found.Groups[3].Value;
        return (year.Length == 2 ? "20" + year : year) + found.Groups[2].Value + found.Groups[1].Value;
    }

    /// <summary>Położenie kolumn z nagłówka listy (numer zamówienia, data dostawy); -1 = nie ma.</summary>
    static (int Number, int Date, int Count) OrderColumns(List<object> rows)
    {
        var best = (Number: -1, Date: -1, Count: 0);
        foreach (var row in rows)
        {
            var number = -1;
            var date = -1;
            var count = Html.CellCount(row);
            for (var i = 0; i < count; i++)
            {
                var text = Html.CellText(row, i);
                if (number < 0 && Regex.IsMatch(text, @"^(nr|numer)\.?\s*(zam|kod)", RegexOptions.IgnoreCase))
                    number = i;
                if (date < 0 && Regex.IsMatch(text, @"^data\s*dost", RegexOptions.IgnoreCase))
                    date = i;
            }
            if (number >= 0 || date >= 0)
                best = (number, date, count);
            if (number >= 0 && date >= 0)
                return best;
        }
        return best;
    }

    /// <summary>Czy wiersz stoi na liście wybranych: po id pojemnika listy, bez niego po położeniu tabeli pod strzałką.</summary>
    static bool InChosenList(object row, object arrow)
    {
        object? table = null;
        object? node = row;
        for (var i = 0; i < 30; i++)
        {
            node = Com.TryGet(node, "parentElement");
            if (!Com.IsObject(node))
                break;
            if (table == null && Ahk.Eq(Com.Str(node, "tagName"), "TABLE"))
                table = node;
            var id = Com.Str(node, "id");
            if (Ahk.Has(id, "CdeSelection"))
                return true;
            if (Ahk.Has(id, "CdeEnAtt"))
                return false;
        }
        try
        {
            var top = Convert.ToDouble(Com.Get(Com.Call(table ?? row, "getBoundingClientRect"), "top"));
            var arrowTop = Convert.ToDouble(Com.Get(Com.Call(arrow, "getBoundingClientRect"), "top"));
            return top > arrowTop;
        }
        catch { return false; }
    }

    sealed class OrderInfo
    {
        public object Row = null!;
        public List<string> Texts = new();
        public string Text = "";
        public string Number = "";
        public string Date = "";
        public bool Named;
        public GridRow? Entry;
    }

    sealed class OrderPageState
    {
        public object Doc = null!;
        public IntPtr Hwnd;
        public List<OrderInfo> Waiting = new();
        public List<OrderInfo> Chosen = new();
        public List<object> Rows = new();
        /// <summary>Jest nagłówek listy oczekujących, a na stronie nie ma żadnego wiersza z numerem: lista jest naprawdę pusta.</summary>
        public bool Empty;
    }

    /// <summary>Strona z listami zamówień; null = strona jeszcze się nie wczytała (w trakcie przeładowania odmawia odczytu).</summary>
    static OrderPageState? OrderPage(string title, string arrowId, string code, string name)
    {
        try { return ReadOrderPage(title, arrowId, code, name); }
        catch { return null; }
    }

    static OrderPageState? ReadOrderPage(string title, string arrowId, string code, string name)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var item in Html.FindElements(Html.Documents(hwnd), arrowId))
            {
                if (!(Html.PageLoaded(item.Doc) && Html.IsShown(item.Element)))
                    continue;
                var page = new OrderPageState { Doc = item.Doc, Hwnd = hwnd, Rows = Html.LeafRows(item.Doc) };
                var grid = new Dictionary<string, GridRow>(); // wiersze z setSelectedLigne: numer do sprawdzenia zaznaczenia
                foreach (var entry in Html.GridRows(item.Doc, "*"))
                    grid[Com.Str(entry.Row, "sourceIndex")] = entry;
                var columns = OrderColumns(page.Rows);
                foreach (var row in page.Rows)
                {
                    var info = ReadOrderInfo(row, columns, code);
                    info.Named = HasSupplierName(info.Text, name);
                    if (info.Number == "" || (info.Date == "" && !info.Named))
                        continue;
                    info.Entry = grid.TryGetValue(Com.Str(row, "sourceIndex"), out var entry) ? entry : null;
                    (InChosenList(row, item.Element) ? page.Chosen : page.Waiting).Add(info);
                }
                // Wiersz z cyframi, którego nie umiemy odczytać, to nieznana budowa listy, a nie pusta lista.
                page.Empty = columns.Number >= 0 && columns.Date >= 0 && !page.Rows.Any(row => Regex.IsMatch(Html.RowText(row), @"\d{2,}"));
                return page;
            }
        }
        return null;
    }

    static OrderInfo ReadOrderInfo(object row, (int Number, int Date, int Count) columns, string code)
    {
        var texts = new List<string>();
        var count = Html.CellCount(row);
        for (var i = 0; i < count; i++)
            texts.Add(Html.CellText(row, i));
        var sameLayout = columns.Count == texts.Count;
        var number = "";
        if (sameLayout && columns.Number >= 0)
        {
            var found = Regex.Match(texts[columns.Number], @"^0*(\d{2,10})$");
            if (found.Success)
                number = found.Groups[1].Value;
        }
        if (number == "")
        {
            // Bez nagłówka: pierwsza komórka z samym numerem, która nie jest kodem dostawcy.
            foreach (var text in texts)
            {
                if (Regex.IsMatch(text, @"^\d{4,10}$") && Ahk.LTrimZeros(text) != Ahk.LTrimZeros(code))
                {
                    number = Ahk.LTrimZeros(text);
                    break;
                }
            }
        }
        var date = sameLayout && columns.Date >= 0 ? DateKey(texts[columns.Date]) : "";
        if (date == "" && !(sameLayout && columns.Date >= 0))
        {
            // Bez nagłówka najpóźniejsza data wiersza: dostawa jest po utworzeniu i przesłaniu zamówienia.
            foreach (var text in texts)
            {
                var key = DateKey(text);
                if (key != "" && (date == "" || long.Parse(key) > long.Parse(date)))
                    date = key;
            }
        }
        return new OrderInfo { Row = row, Texts = texts, Text = Html.RowText(row), Number = number, Date = date };
    }

    static bool HasOrigin(OrderInfo info, string origins)
    {
        foreach (var text in info.Texts)
        {
            foreach (var origin in origins.Split(';'))
            {
                if (origin.Trim() != "" && Ahk.Eq(text, origin.Trim()))
                    return true;
            }
        }
        return false;
    }

    /// <summary>Opis wierszy strony do wyniku, gdy listy nie da się odczytać: tabela, kliknięcie i treść.</summary>
    static string DescribeOrderRows(OrderPageState? page)
    {
        if (page == null)
            return "";
        var text = new StringBuilder("\nWiersze strony:");
        for (var i = 0; i < page.Rows.Count; i++)
        {
            if (i >= 14 || text.Length > 2200)
                break;
            var row = page.Rows[i];
            var id = "";
            object? node = row;
            for (var level = 0; level < 12; level++)
            {
                node = Com.TryGet(node, "parentElement");
                if (!Com.IsObject(node))
                    break;
                id = Com.Str(node, "id");
                if (id != "")
                    break;
            }
            var found = Regex.Match(Com.Str(row, "outerHTML"), "onclick=\"?([^\">]{1,60})", RegexOptions.IgnoreCase);
            var click = found.Success ? found.Groups[1].Value : "";
            text.Append("\n[").Append(id).Append("] {").Append(click).Append("} ").Append(Ahk.Left(Html.RowText(row), 110));
        }
        return text.ToString();
    }

    static string DescribeOrders(List<OrderInfo> list) => string.Join(", ", list.Select(info => info.Number + " (" + info.Date + ")"));

    /// <summary>"" = zamówienie przeniesione do wybranych, "NONE" = dostawca nie ma takiego zamówienia, inaczej opis problemu.</summary>
    string WebOrderPick(string title, string[] arrows, string code, string name, string origins, string today, string known, int timeoutMs, out string order, out string note)
    {
        order = "";
        note = "";
        var deadline = Tick + timeoutMs;
        var emptySince = 0L;
        OrderPageState? page;
        while (true)
        {
            page = OrderPage(title, arrows[0].Trim(), code, name);
            if (page != null && page.Waiting.Count + page.Chosen.Count > 0)
                break;
            // Sam nagłówek przez 5 s: nie ma żadnego oczekującego zamówienia, więc makro tworzy kod (22.12.2026, 10025).
            if (page is not { Empty: true })
                emptySince = 0;
            else if (emptySince == 0)
                emptySince = Tick;
            else if (Tick - emptySince >= 5000)
            {
                note = "Dostawca " + code + ": lista oczekujących zamówień jest pusta";
                return "NONE";
            }
            if (Tick >= deadline)
                return "Nie widzę żadnego zamówienia na liście oczekujących. Wybierz zamówienie albo utwórz kod ręcznie." + DescribeOrderRows(page);
            Pause(300);
        }
        Pause(1000); // lista mogła się dopiero dopełniać
        page = OrderPage(title, arrows[0].Trim(), code, name);
        if (page == null)
            return "Lista zamówień zniknęła w trakcie odczytu.";
        if (page.Chosen.Count > 0)
            return "W wybranych zamówieniach już coś jest: " + DescribeOrders(page.Chosen) + ". Zdejmij je i uruchom makro ponownie." + DescribeOrderRows(page);
        OrderInfo? best = null;
        OrderInfo? later = null; // najbliższe późniejsze: tylko, gdy nie ma żadnego do dziś
        foreach (var info in page.Waiting)
        {
            if (!(info.Named && HasOrigin(info, origins)))
                continue;
            if (info.Date == "")
                return "Zamówienie " + info.Number + " dostawcy " + code + " nie ma czytelnej daty dostawy: " + info.Text + DescribeOrderRows(page);
            if (long.Parse(info.Date) > long.Parse(today))
            {
                if (later == null || long.Parse(info.Date) < long.Parse(later.Date))
                    later = info;
                continue;
            }
            if (best == null || long.Parse(info.Date) > long.Parse(best.Date))
                best = info;
        }
        best ??= later;
        // Zamówienie tego dostawcy założone już w tym bonie (np. dla artykułów niezamówionych): cały bon na jedno.
        best = page.Waiting.FirstOrDefault(info => known != "" && info.Named && info.Number == known) ?? best;
        if (best == null)
        {
            note = "Dostawca " + code + ": brak zamówienia z bazy (zamówień na liście: " + page.Waiting.Count + ")";
            return "NONE";
        }
        order = best.Number;
        note = "Dostawca " + code + ": wybrane zamówienie " + order + ", data dostawy " + best.Date;
        Activate(page.Hwnd);
        if (best.Entry != null)
        {
            Html.ClickWithoutWaiting(page.Doc, best.Row);
            var problem = WaitForSelection(page.Doc, best.Entry.Grid, best.Entry, Tick + 8000);
            if (problem != "")
                return problem;
        }
        else
        {
            var cells = Html.Cells(best.Row);
            Html.ClickWithoutWaiting(page.Doc, cells.Count > 0 ? cells[0] : best.Row);
            Pause(1500);
        }
        foreach (var arrow in arrows)
        {
            if (WebClick(title, arrow.Trim(), 5000) != "")
                continue;
            var moveDeadline = Tick + 15000;
            while (true)
            {
                Pause(400);
                page = OrderPage(title, arrows[0].Trim(), code, name);
                if (page != null && page.Chosen.Count > 0)
                    return page.Chosen.Count == 1 && page.Chosen[0].Number == order ? ""
                        : "Do wybranych trafiło inne zamówienie (" + DescribeOrders(page.Chosen) + ") zamiast " + order + ". Zdejmij je z wybranych." + DescribeOrderRows(page);
                if (Tick >= moveDeadline)
                    break;
            }
        }
        return "Zamówienie " + order + " nie przeszło do wybranych." + DescribeOrderRows(page);
    }

    /// <summary>Jedyne wybrane zamówienie, tego dostawcy (i to samo, które przenieśliśmy). "" = numer w order.</summary>
    string WebOrderRead(string title, string arrow, string code, string name, string expected, int timeoutMs, out string order)
    {
        order = "";
        var deadline = Tick + timeoutMs;
        OrderPageState? page;
        while (true)
        {
            page = OrderPage(title, arrow, code, name);
            if (page != null && page.Chosen.Count > 0)
            {
                Pause(700);
                page = OrderPage(title, arrow, code, name);
                if (page != null && page.Chosen.Count > 0)
                    break;
            }
            if (Tick >= deadline)
                return "Nie ma zamówienia w wybranych." + DescribeOrderRows(page);
            Pause(300);
        }
        if (page.Chosen.Count != 1)
            return "W wybranych jest kilka zamówień: " + DescribeOrders(page.Chosen) + "." + DescribeOrderRows(page);
        var info = page.Chosen[0];
        if (!info.Named)
            return "Wybrane zamówienie " + info.Number + " nie jest dostawcy " + code + " (" + name + "): " + info.Text;
        if (expected != "" && info.Number != expected)
            return "W wybranych jest zamówienie " + info.Number + " zamiast " + expected + ".";
        order = info.Number;
        return "";
    }

    /// <summary>Zaznacza zamówienie na liście Wprowadzania zamówień i sprawdza dostawcę w jego wierszu.</summary>
    string WebOrderRow(Step step, string order, string code, string name, int timeoutMs)
    {
        var problem = ShowOrderRow(step, order);
        if (problem != "")
            return problem;
        foreach (var hwnd in Win.List(step.Title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                foreach (var item in Html.GridRows(doc, step.Grid))
                {
                    if (Ahk.ListKey(Html.CellText(item.Row, step.NumberColumn), "") != Ahk.ListKey(order, ""))
                        continue;
                    var supplier = HasSupplierName(Html.RowText(item.Row), name);
                    var count = Html.CellCount(item.Row);
                    for (var i = 0; i < count; i++)
                        supplier = supplier || Ahk.LTrimZeros(Html.CellText(item.Row, i)) == code;
                    if (!supplier)
                        return "Zamówienie " + order + " na liście nie jest dostawcy " + code + ": " + Html.RowText(item.Row);
                    return WebPickRow(step.Title, step.Grid, step.NumberColumn, order, timeoutMs);
                }
            }
        }
        return "Nie ma zamówienia " + order + " na liście zamówień oczekujących na dostawę.";
    }

    /// <summary>
    /// Lista błędów pobrania: "" = każdy wiersz to dozwolony błąd, inaczej opis z niedozwolonymi. Wiersze z tekstem
    /// unorderedText (artykuł dostarczony, a niezamówiony) trafiają do unordered: obsługuje je HandleUnordered.
    /// </summary>
    string WebErrors(string title, string element, string[] allowed, string unorderedText, int timeoutMs, out string summary, out List<string> unordered)
    {
        summary = "";
        unordered = new List<string>();
        var deadline = Tick + timeoutMs;
        var previous = -1;
        List<string> texts;
        while (true)
        {
            texts = new List<string>();
            foreach (var hwnd in Win.List(title))
            {
                foreach (var item in Html.FindElements(Html.Documents(hwnd), element))
                {
                    if (!(Html.PageLoaded(item.Doc) && Html.IsShown(item.Element)))
                        continue;
                    foreach (var entry in Html.GridRows(item.Doc, "*"))
                        texts.Add(Html.RowText(entry.Row));
                    if (texts.Count == 0)
                    {
                        // Siatka bez setSelectedLigne: wiersze danych mają kod (od 5 cyfr), nagłówek nie.
                        foreach (var row in Html.LeafRows(item.Doc))
                        {
                            if (Regex.IsMatch(Html.RowText(row), @"(?<!\d)\d{5,13}(?!\d)"))
                                texts.Add(Html.RowText(row));
                        }
                    }
                }
                if (texts.Count > 0)
                    break;
            }
            // Dwa takie same odczyty: lista już się nie dopełnia.
            if (texts.Count > 0 && texts.Count == previous)
                break;
            previous = texts.Count;
            if (Tick >= deadline)
                return "Nie udało się odczytać listy błędów pobrania. Sprawdź ją w Mercalys.";
            Pause(500);
        }
        // Kolejne strony listy: Mercalys pokazuje po 20 błędów, a wyczyszczenie usuwa wszystkie.
        var step = new Step { Title = title, Grid = "*" };
        for (var i = 0; i < 100; i++)
        {
            if (!PagerAvailable(title, "pgrDetail_ibtSuivant"))
                break;
            var problem = TurnPage(step, "pgrDetail_ibtSuivant");
            if (problem != "")
                return "Lista błędów pobrania: " + problem + " Sprawdź ją w Mercalys.";
            foreach (var item in VisibleGridRows(title, "*", 10000))
                texts.Add(Html.RowText(item.Row));
        }
        var bad = new StringBuilder();
        var count = 0;
        foreach (var text in texts)
        {
            if (Ahk.Has(text, unorderedText))
            {
                unordered.Add(text);
                continue;
            }
            var matched = allowed.Any(piece => piece.Trim() != "" && Ahk.Has(text, piece.Trim()));
            if (!matched)
            {
                count++;
                if (count <= 10)
                    bad.Append('\n').Append(text);
            }
        }
        if (count > 0)
            return "Lista błędów pobrania ma inne błędy niż dozwolone (" + count + " z " + texts.Count + "), sprawdź je w Mercalys:" + bad;
        summary = "Błędy pobrania (tylko dozwolone): " + (texts.Count - unordered.Count);
        return "";
    }

    // --- Cadencier bezpośredni: artykuły z błędem na liście ---
    // Siatki listy (ca-e013) nie znamy ze skanu, więc kolumnę znajdujemy po nagłówku, a nierozpoznana lista zatrzymuje
    // makro z opisem wierszy, zanim cokolwiek się zmieni.

    sealed class Anomaly
    {
        public object Doc = null!;
        public object Row = null!;
        public string Text = "";
    }

    string WebFixCn(Step step, Dictionary<string, string> vatCodes, out int fixedCount)
    {
        fixedCount = 0;
        var fixedKeys = new HashSet<string>();
        for (var i = 0; i < 2000; i++)
        {
            var problem = FindAnomaly(step, out var found);
            if (problem != "")
                return problem;
            if (found == null)
                return "";
            var alert = "";
            Html.DoubleClickRow(found.Doc, found.Row);
            var card = OpenedCard(step, 30000, ref alert, out problem);
            // Po zamkniętym komunikacie Mercalys bywa, że zostaje na liście: drugi dwuklik na tym samym wierszu.
            if (card == null && alert != "")
            {
                problem = FindAnomaly(step, out found);
                if (problem != "")
                    return problem;
                if (found == null)
                    return "";
                Html.DoubleClickRow(found.Doc, found.Row);
                card = OpenedCard(step, 30000, ref alert, out problem);
            }
            if (card == null)
                return "Artykuł z błędem (" + found!.Text + ") się nie otworzył. " + problem
                    + (alert != "" ? " Ostatni komunikat Mercalys: \"" + alert + "\"." : "");
            problem = WebValue(card.Title, card.Ean, @"^\s*\d+\s*$", 10000, out var ean);
            if (problem != "")
                return "Artykuł z błędem (" + found.Text + ") nie ma EAN-u. " + problem;
            var key = Ahk.LTrimZeros(ean.Trim());
            if (fixedKeys.Contains(key))
                return "Artykuł " + ean + " dalej ma błąd po wpisaniu kodu CN i VAT. Popraw go w Mercalys.";
            if (!vatCodes.TryGetValue(key, out var vatCode))
                return "Artykuł " + ean + " z błędem nie jest z tego pliku (albo plik nie ma jego stawki VAT). Popraw go w Mercalys.";
            problem = FillCnCard(card, vatCode);
            if (problem != "")
                return "Artykuł " + ean + ": " + problem;
            fixedKeys.Add(key);
            fixedCount++;
        }
        return "Za dużo artykułów z błędem.";
    }

    /// <summary>
    /// Karta otwarta dwuklikiem z listy (jedna z step.Cards): kopia kroku z jej polami albo null z opisem błędu.
    /// Komunikat z Fermer, który wyskakuje w trakcie otwierania (kod CN z pliku nieznany, np. „1905”: „Wprowadzony kod
    /// CN nie jest znany lub nie kwalifikuje się do wpisu”, sklep 10023, 9.12.2026), jest zamykany, a jego treść idzie
    /// do alert; do 1.05 makro czekało na kartę przy otwartym komunikacie i stawało po 30 s.
    /// </summary>
    Step? OpenedCard(Step step, int timeoutMs, ref string alert, out string problem)
    {
        problem = "";
        var deadline = Tick + timeoutMs;
        while (true)
        {
            CloseCardAlert(0, ref alert);
            for (var i = 0; i < step.Cards.Count; i++)
            {
                var variant = step.Cards[i];
                if (WebPage(step.Title, variant.Card, variant.Ean, 0) == "")
                {
                    var card = step.Copy();
                    card.Card = variant.Card;
                    card.Ean = variant.Ean;
                    card.Vat = variant.Vat;
                    card.Save = variant.Save;
                    card.OptionalConfirm = i > 0;
                    return card;
                }
            }
            if (Tick >= deadline)
            {
                problem = "Nie pojawiła się karta " + string.Join(" ani ", step.Cards.Select(variant => variant.Card)) + ".";
                return null;
            }
            Pause(200);
        }
    }

    /// <summary>
    /// Kod CN z Enterem (Mercalys sprawdza go i potrafi przeładować kartę), potem stawka; zatwierdza dopiero przy obu
    /// wartościach. Każdy komunikat Mercalys z przyciskiem Fermer na karcie jest zamykany, a kod CN i stawka idą od nowa.
    /// Kod CN, który nie został w polu (Mercalys po „kod CN nie jest znany” wraca do kodu z pliku), też idzie od nowa.
    /// Po 4 podejściach makro staje z treścią ostatniego komunikatu.
    /// </summary>
    string FillCnCard(Step step, string vatCode)
    {
        var cnCode = step.CnCode;
        var alert = "";
        // Komunikat bywa już przy otwarciu karty (kod CN z pliku nieznany, np. „1905”: „Wprowadzony kod CN nie jest
        // znany lub nie kwalifikuje się do wpisu”, sklep 10023, 9.12.2026), czasem po paru sekundach i kilka po kolei:
        // wszystkie zamknięte, zanim makro zacznie pisać.
        CloseCardAlerts(3000, ref alert);
        var saved = false;
        for (var i = 0; i < 4; i++)
        {
            var problem = WebPage(step.Title, step.Card, step.Cn, 30000);
            if (problem != "")
                return problem;
            problem = WebKey(step.Title, step.Cn, "^a" + cnCode + "{Enter}", 10000);
            if (problem != "")
                return problem;
            Pause(1500);
            CloseCardAlerts(1000, ref alert);
            problem = WebPage(step.Title, step.Card, step.Vat, 30000);
            if (problem != "")
                return problem;
            // Po komunikacie o nieznanym kodzie Mercalys potrafi wrócić do starego kodu z pliku: kod CN od nowa.
            if (WebValue(step.Title, step.Cn, @"^\s*" + cnCode + @"\s*$", 3000, out _) != "")
                continue;
            problem = WebKey(step.Title, step.Vat, "^a" + vatCode + "{Tab}", 10000);
            if (problem != "")
                return problem;
            Pause(800);
            if (CloseCardAlert(500, ref alert))
                continue;
            if (WebValue(step.Title, step.Cn, @"^\s*" + cnCode + @"\s*$", 3000, out _) != ""
                || WebValue(step.Title, step.Vat, @"^\s*0*" + vatCode + @"\s*$", 3000, out _) != "")
                continue;
            problem = SaveCnCard(step, ref alert);
            if (problem == "ALERT")
                continue;
            if (problem != "")
                return problem;
            saved = true;
            break;
        }
        if (!saved)
            return "Karta nie zapisała się po 4 próbach z kodem CN " + cnCode + " i stawką " + vatCode + "."
                + (alert != "" ? " Ostatni komunikat Mercalys: \"" + alert + "\"." : " Pola nie przyjęły wartości.")
                + (Ahk.Has(alert, "GTU") ? " " + GtuFields(step) : "");
        Pause(1000);
        if (WebPage(step.Title, step.List, step.ListElement, 10000) == "")
            return "";
        // Karta została na ekranie po zapisie: wraca się przyciskiem.
        if (WebPage(step.Title, step.Card, step.Back, 500) == "")
        {
            var problem = WebClick(step.Title, step.Back, 5000);
            if (problem != "")
                return problem;
        }
        return WebPage(step.Title, step.List, step.ListElement, 30000);
    }

    /// <summary>
    /// Zamyka komunikaty strony z Fermer, aż przez timeoutMs (po pierwszym: 1 s) nie pojawi się następny, najwyżej 5;
    /// treść ostatniego idzie do text.
    /// </summary>
    void CloseCardAlerts(int timeoutMs, ref string text)
    {
        for (var i = 0; i < 5 && CloseCardAlert(i == 0 ? timeoutMs : 1000, ref text); i++)
            Pause(300);
    }

    /// <summary>Zamyka komunikat strony z przyciskiem Fermer (dowolna treść); true = był, jego treść idzie do text.</summary>
    bool CloseCardAlert(int timeoutMs, ref string text)
    {
        OptionalDialog("okno dialogowe strony", "*", "Fermer", timeoutMs, out var clicked, out var shown);
        if (clicked)
            text = shown;
        return clicked;
    }

    /// <summary>
    /// Zatwierdzenie karty: „ALERT” = Mercalys odpowiedział komunikatem z Fermer, inaczej opis błędu albo "". Na pytanie
    /// o zachowanie wpisu i na komunikat (np. „GTU jest obowiązkowe”) czekamy naraz przez cały limit: komunikat potrafi
    /// przyjść po kilku sekundach (do 0.84 makro patrzyło na niego tylko 1,5 s, a potem czekało na samo „Tak” i stawało
    /// z komunikatem na ekranie) albo dopiero po „Tak”.
    /// </summary>
    string SaveCnCard(Step step, ref string alert)
    {
        var problem = WebClick(step.Title, step.Save, 10000);
        if (problem != "")
            return problem;
        // Druga karta (ca-e019): nie wiemy, czy pyta o zachowanie wpisu. Bez pytania idziemy dalej; niezapisany artykuł
        // zostanie na liście z błędem i WebFixCn zatrzyma się na nim przy drugim podejściu.
        var deadline = Tick + (step.OptionalConfirm ? 5000 : 30000);
        while (true)
        {
            if (CloseCardAlert(0, ref alert))
                return "ALERT";
            problem = ConfirmDialog(step.Dialog, step.DialogText, step.DialogButton, 0);
            if (!problem.Contains("Nie pojawiło się okno potwierdzenia"))
            {
                if (problem != "")
                    return problem;
                return CloseCardAlert(1500, ref alert) ? "ALERT" : "";
            }
            if (Tick >= deadline)
                return step.OptionalConfirm ? "" : problem;
            Pause(100);
        }
    }

    /// <summary>Pola z GTU na karcie do opisu błędu (id i pozycje listy), żeby dało się dopisać obsługę.</summary>
    static string GtuFields(Step step)
    {
        var found = new StringBuilder();
        foreach (var doc in PagesWith(step.Title, step.Ean))
        {
            foreach (var element in Html.FormElements(doc))
            {
                var id = Com.Str(element, "id");
                if (!Ahk.Has(id + " " + Com.Str(element, "name"), "GTU"))
                    continue;
                found.Append('\n').Append(id).Append(": \"").Append(Com.Str(element, "value")).Append('"');
                try
                {
                    var options = Com.Get(element, "options");
                    var count = Com.Length(options);
                    for (var i = 0; i < count; i++)
                        found.Append(" [").Append(Com.Str(Com.Item(options, i), "innerText").Trim()).Append(']');
                }
                catch { }
            }
        }
        return found.Length == 0 ? "(Na karcie nie ma pola z GTU w nazwie, zeskanuj ją Alt+R.)" : "Pola GTU:" + found;
    }

    /// <summary>Pierwszy wiersz z błędem na wszystkich stronach listy (found = null bez błędów).</summary>
    string FindAnomaly(Step step, out Anomaly? found)
    {
        found = null;
        if (PagerAvailable(step.Title, "pgrDetail_ibtPremier"))
        {
            var problem = TurnPage(step, "pgrDetail_ibtPremier");
            if (problem != "")
                return problem;
        }
        for (var i = 0; i < 200; i++)
        {
            var problem = PageAnomaly(step, out found);
            if (problem != "" || found != null)
                return problem;
            if (!PagerAvailable(step.Title, "pgrDetail_ibtSuivant"))
                return "";
            problem = TurnPage(step, "pgrDetail_ibtSuivant");
            if (problem != "")
                return problem;
        }
        return "Lista artykułów ma za dużo stron.";
    }

    /// <summary>Strona listy: kolumna po nagłówku, wiersze danych stabilne w dwóch odczytach.</summary>
    string PageAnomaly(Step step, out Anomaly? found)
    {
        found = null;
        var deadline = Tick + 30000;
        var previous = "";
        var reason = "Nie pojawiła się lista artykułów (" + step.List + ").";
        while (true)
        {
            foreach (var doc in PagesWith(step.Title, step.ListElement))
            {
                if (!Ahk.Has(Html.Url(doc), step.List))
                    continue;
                var rows = new List<object>();
                foreach (var item in Html.GridRows(doc, "*"))
                {
                    if (Html.IsShown(item.Row))
                        rows.Add(item.Row);
                }
                if (rows.Count == 0)
                {
                    foreach (var row in Html.LeafRows(doc))
                    {
                        if (Regex.IsMatch(Html.RowText(row), @"(?<!\d)\d{8,13}(?!\d)"))
                            rows.Add(row);
                    }
                }
                var signature = rows.Count + string.Concat(rows.Select(row => "|" + Html.RowText(row)));
                if (rows.Count == 0)
                {
                    reason = "Lista artykułów jest pusta albo ma nieznaną budowę." + Html.DescribeLeafRows(doc);
                    continue;
                }
                if (signature != previous)
                {
                    previous = signature;
                    reason = "Lista artykułów się zmienia.";
                    continue;
                }
                HeaderColumn(doc, step.Header, out var column, out var width);
                if (column < 0)
                {
                    reason = "Na liście artykułów nie ma kolumny \"" + step.Header + "\"." + Html.DescribeLeafRows(doc);
                    continue;
                }
                Anomaly? bad = null;
                foreach (var row in rows)
                {
                    var cells = Html.CellCount(row);
                    var value = Html.CellText(row, column);
                    // Krótka litera w każdym wierszu: inna szerokość albo długi tekst = zła kolumna, niczego nie klikamy.
                    if (cells != width || value == "" || value == "?" || value.Length > 3)
                        return "Kolumna \"" + step.Header + "\" listy artykułów ma nieoczekiwaną wartość \"" + value + "\" (nagłówek " + width + " kolumn, wiersz " + cells + ")." + Html.DescribeLeafRows(doc);
                    if (!Ahk.Eq(value, step.Good) && bad == null)
                        bad = new Anomaly { Doc = doc, Row = row, Text = Html.RowText(row) };
                }
                found = bad;
                return "";
            }
            if (Tick >= deadline)
                return reason;
            Pause(500);
        }
    }

    /// <summary>Numer kolumny z nagłówkiem (z kropką albo bez) i liczba kolumn nagłówka.</summary>
    static void HeaderColumn(object doc, string header, out int column, out int width)
    {
        column = -1;
        width = 0;
        var wanted = header.TrimEnd('.').ToUpperInvariant();
        foreach (var row in Html.Tags(doc, "tr"))
        {
            var cells = Html.Cells(row);
            for (var i = 0; i < cells.Count; i++)
            {
                var text = Com.Str(cells[i], "innerText").Replace('\u00A0', ' ').Trim();
                if (text.TrimEnd('.', ' ').ToUpperInvariant() == wanted)
                {
                    column = i;
                    width = cells.Count;
                    return;
                }
            }
        }
    }
}
