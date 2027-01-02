using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Forms;

namespace Intermanage.AutoJob;

/// <summary>Pola linii WEBHEADERS, WEBCLOSE, WEBORDERROW i WEBFIXCN.</summary>
sealed class Step
{
    public string Title = "", Grid = "", Open = "", Field = "", Save = "", Dialog = "", DialogText = "", DialogButton = "";
    public string FirstPage = "", NextPage = "", DateField = "", Date = "", DatePattern = "", Close = "", Tick = "";
    public string List = "", ListElement = "", Header = "", Good = "", Card = "", Ean = "", Cn = "", CnCode = "", Vat = "", Back = "";
    public int NumberColumn, FieldColumn;
    public bool OptionalConfirm;
    public List<CardVariant> Cards = new();

    public Step Copy() => (Step)MemberwiseClone();
}

/// <summary>Karta otwierana dwuklikiem z listy WEBFIXCN (ca-e018 nowego artykułu albo ca-e019 dowiązanego).</summary>
sealed class CardVariant
{
    public CardVariant(string card, string ean, string vat, string save)
    {
        Card = card;
        Ean = ean;
        Vat = vat;
        Save = save;
    }

    public string Card { get; }
    public string Ean { get; }
    public string Vat { get; }
    public string Save { get; }
}

/// <summary>Komunikat zamiast oczekiwanej strony (WEBPAGE): okno, tekst, przycisk i etykieta przeskoku.</summary>
sealed class DialogCase
{
    public DialogCase(string title, string expected, string button, string label)
    {
        Title = title;
        Expected = expected;
        Button = button;
        Label = label;
    }

    public string Title { get; }
    public string Expected { get; }
    public string Button { get; }
    public string Label { get; }
    public string Shown = "";
}

/// <summary>Strony w Internet Explorerze: czekanie na okno i klikanie przycisków przez HTML, bez współrzędnych.</summary>
sealed partial class Player
{
    const string MercalysLoginField = "txtZ1_Identifiant_TxtBox";
    const string MercalysPasswordField = "txtZ2_MotDePasse_TxtBox";
    const string MercalysMenu = "mnTp_ACHAT"; // menu główne po zalogowaniu (Zakup)

    void Activate(IntPtr hwnd) => Win.Activate(hwnd, 300);

    /// <summary>Zwraca "", gdy kliknięto, a inaczej opis problemu. Okno i przycisk mogą pojawić się w trakcie czekania.</summary>
    string WebClick(string title, string button, int timeoutMs, bool onlyTick = false)
    {
        // Najpierw przerwa po wpisie, potem szukanie: pole potrafi przeładować stronę i przycisk byłby już z poprzedniej.
        UiNode.WaitAfterInput();
        var deadline = Tick + timeoutMs;
        var windowFound = false;
        var refused = "";
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                windowFound = true;
                foreach (var item in Html.FindElements(Html.Documents(hwnd), button))
                {
                    var element = item.Element;
                    if (Com.Truthy(element, "disabled") || !Html.IsShown(element))
                    {
                        refused = "jest nieaktywny albo niewidoczny";
                        continue;
                    }
                    if (onlyTick && Com.Truthy(element, "checked"))
                        return "";
                    Activate(hwnd);
                    try
                    {
                        Html.ClickWithoutWaiting(item.Doc, element);
                        return "";
                    }
                    catch (Exception problem) when (problem is not MacroStopped)
                    {
                        refused = "nie przyjął kliknięcia: " + problem.Message;
                    }
                }
            }
            if (Tick >= deadline)
                break;
            Pause(100);
        }
        if (refused != "")
            return "Przycisk \"" + button + "\" w oknie \"" + title + "\" " + refused + ".";
        return windowFound
            ? "Nie ma przycisku \"" + button + "\" w oknie \"" + title + "\"."
            : "Nie pojawiło się okno \"" + title + "\".";
    }

    /// <summary>WEBMOUSE: klik prawdziwą myszą w element nowego okna Mercalys, gdy klik przez dostępność nie działa.</summary>
    string WebMouse(string title, string button, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var last = "Nie ma elementu \"" + button + "\" w oknie \"" + title + "\".";
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var item in Html.FindElements(Html.Documents(hwnd), button))
                {
                    if (item.Element is not UiNode node)
                        return "WEBMOUSE działa tylko w nowym oknie Mercalys.";
                    try
                    {
                        node.MouseClick();
                        return "";
                    }
                    catch (Exception problem)
                    {
                        last = problem.Message;
                    }
                }
            }
            if (Tick >= deadline)
                return last;
            Pause(200);
        }
    }

    /// <summary>Zaznacza pierwszy wiersz siatki z pustą kolumną. "" = zaznaczony i potwierdzony, "BRAK" = lista jest, ale nie ma takiego wiersza.</summary>
    string WebSelectRow(string title, string grid, int column, int timeoutMs, out string key, HashSet<string>? handled, Func<object, bool>? accepts)
    {
        key = "";
        var deadline = Tick + timeoutMs;
        while (true)
        {
            var gridFound = false;
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    var rows = Html.GridRows(doc, grid);
                    if (rows.Count > 0)
                        gridFound = true;
                    foreach (var item in rows)
                    {
                        if (Html.CellText(item.Row, column) == "" && (accepts == null || accepts(item.Row)))
                        {
                            key = RowKey(item.Row);
                            if (handled != null && handled.Contains(key))
                                return "Wiersz " + key + " nadal jest pusty po kliknięciu.";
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
            if (gridFound)
                return "BRAK";
            if (Tick >= deadline)
                return "Nie ma listy \"" + grid + "\" w oknie \"" + title + "\".";
            Pause(100);
        }
    }

    string WebEnsure(string title, string element, string button)
    {
        if (WebWait(title, element, "", 500) == "")
            return "";
        var problem = WebClick(title, button, 10000);
        if (problem != "")
            return problem;
        // Wolny Mercalys potrafi zgubić klik w zakładkę, a drugi klik tylko pokazuje jej menu jeszcze raz.
        // Innych przycisków (np. Szczegóły) nie ponawiamy.
        for (var i = 0; i < 3 && button.StartsWith("mnTp_", StringComparison.Ordinal); i++)
        {
            if (WebWait(title, element, "", 8000) == "")
                return "";
            // Zakładka może na chwilę zniknąć przy przeładowaniu strony: to jeszcze nie błąd, czekamy dalej na element.
            if (WebClick(title, button, 2000) == "")
                UiTrace.Add("Ponowny klik w zakładkę " + button);
        }
        return WebWait(title, element, "", 30000);
    }

    string WebOpen(string title, string expander, string target, string expected)
    {
        if (WebWait(title, target, "", 500) != "")
        {
            var problem = WebClick(title, expander, 10000);
            if (problem != "")
                return problem;
        }
        if (expected == "")
            return WebClick(title, target, 10000);
        // Mercalys po cichu odrzuca klik w menu, gdy strona obok jeszcze pracuje, więc bez oczekiwanego ekranu klikamy ponownie.
        for (var i = 0; i < 4; i++)
        {
            var problem = WebClick(title, target, 10000);
            if (problem != "")
                return problem;
            if (WebWait(title, expected, "", 5000) == "")
                return "";
        }
        return "Po kliknięciu \"" + target + "\" nie pojawił się element \"" + expected + "\".";
    }

    /// <summary>
    /// Wpisuje Nr BL do nagłówka każdej dostawy z listy. Wiersz z tym samym numerem jest pomijany, więc makro można powtórzyć,
    /// a innej identyfikacji nie nadpisuje. Wpis idzie dopiero, gdy nagłówek pokazuje właściwy numer, a po zapisie lista musi go mieć.
    /// </summary>
    string WebHeaders(Step step, SortedDictionary<string, WantedItem> wanted, SortedDictionary<string, string> results, out bool finished)
    {
        var written = new StringBuilder();
        var existing = new StringBuilder();
        var others = new StringBuilder();
        var missing = new StringBuilder();
        string Done(string ending) => "Nagłówki wpisane: " + (written.Length == 0 ? "brak\n" : "\n" + written)
            + (existing.Length > 0 ? "Już były: \n" + existing : "") + (missing.Length > 0 ? "Nie ma na liście (już zakończone?):\n" + missing : "")
            + (others.Length > 0 ? "INNA identyfikacja, nie zmieniono:\n" + others : "") + ending;
        finished = false;
        foreach (var pair in wanted)
        {
            var item = pair.Value;
            var order = results[pair.Key];
            var current = "?";
            var problem = WebWait(step.Title, step.Open, "", 30000);
            if (problem == "")
                problem = FindOrderRow(step, order, out current);
            if (problem != "")
                return Done("ZATRZYMANE przy " + order + ": " + problem);
            if (current == "?")
            {
                // Powtórka zdalnego makra po przerwaniu: zakończonej już dostawy nie ma na liście, pozostałe idą dalej.
                if (RemoteId == "")
                    return Done("ZATRZYMANE: nie ma dostawy " + order + " na liście.");
                missing.Append(order).Append('\n');
                continue;
            }
            if (Ahk.ListKey(current, "") == Ahk.ListKey(item.Number, ""))
            {
                existing.Append(order).Append(' ').Append(item.Number).Append('\n');
                continue;
            }
            if (current != "")
            {
                others.Append(order).Append(": jest ").Append(current).Append(", miało być ").Append(item.Number).Append('\n');
                continue;
            }
            problem = WriteHeader(step, order, item.Number);
            if (problem == "")
                problem = ShowOrderRow(step, order);
            if (problem != "")
                return Done("ZATRZYMANE przy " + order + ": " + problem);
            current = GridCell(step, order, step.FieldColumn);
            if (Ahk.ListKey(current, "") != Ahk.ListKey(item.Number, ""))
                return Done("ZATRZYMANE przy " + order + ": po zapisie lista pokazuje \"" + current + "\" zamiast " + item.Number + ".");
            written.Append(order).Append(' ').Append(item.Number).Append('\n');
        }
        finished = others.Length == 0;
        return Done(others.Length == 0 ? (missing.Length == 0 ? "Wszystkie nagłówki są wpisane." : "Pozostałe nagłówki są wpisane.") : "Sprawdź dostawy z inną identyfikacją.");
    }

    /// <summary>Data w nagłówku: prawdziwe klawisze i Tab, bo pole Mercalys formatuje wpis; po nim strona ma dalej pokazywać to zamówienie.</summary>
    string WriteHeaderDate(Step step, string order)
    {
        if (WebValue(step.Title, step.DateField, step.DatePattern, 0, out _) == "")
            return "";
        // Klawisze bywają zgubione, gdy okno dopiero staje się aktywne; powtórka jest bezpieczna, bo zaczyna od zaznaczenia całego pola.
        var problem = "";
        for (var i = 0; i < 3; i++)
        {
            problem = WebKey(step.Title, step.DateField, "^a" + step.Date + "{Tab}", 10000);
            if (problem == "")
                problem = WebValue(step.Title, step.DateField, step.DatePattern, 3000, out _);
            if (problem == "")
                return WebWait(step.Title, step.Field, order, 30000);
        }
        return problem;
    }

    string WriteHeader(Step step, string order, string number)
    {
        var problem = WebPickRow(step.Title, step.Grid, step.NumberColumn, order, 10000);
        if (problem == "")
            problem = WebClick(step.Title, step.Open, 10000);
        if (problem == "")
            problem = WebWait(step.Title, step.Field, order, 30000);
        if (problem == "" && step.DateField != "")
            problem = WriteHeaderDate(step, order);
        if (problem == "")
            problem = WebSetValue(step.Title, step.Field, number, 10000);
        if (problem == "")
            problem = WebClick(step.Title, step.Save, 10000);
        if (problem == "")
            problem = WebWait(step.Dialog, step.DialogButton, step.DialogText, 30000);
        if (problem == "")
            problem = WebClick(step.Dialog, step.DialogButton, 10000);
        if (problem == "")
            problem = WebWait(step.Title, step.Open, "", 30000);
        return problem;
    }

    /// <summary>
    /// Zamyka dostawy z tego przebiegu z poprawnym nagłówkiem, po jednym potwierdzeniu, bo zamknięcia nie da się cofnąć.
    /// Dostawa musi zniknąć z listy: inaczej pętla staje, a kolejne zostają otwarte.
    /// </summary>
    string WebCloseRows(Step step, SortedDictionary<string, WantedItem> wanted, SortedDictionary<string, string> results, out bool finished, out int count)
    {
        count = 0;
        finished = true;
        var names = new StringBuilder();
        foreach (var pair in wanted)
            names.Append(results[pair.Key]).Append(' ').Append(pair.Value.Number).Append('\n');
        // Makro z przeglądarki zatwierdził już zlecający, a przy komputerze nikt by okna nie zamknął.
        if (RemoteId == "" && !app.AskYesNo("Zamknąć dostawy: " + wanted.Count + "?\nTego nie da się cofnąć.\n\n" + names, "Zamknięcie dostaw", true))
            return "Zamknięcia pominięte na życzenie.";
        var closed = new StringBuilder();
        var skipped = new StringBuilder();
        var gone = new StringBuilder();
        var closedCount = 0;
        string Done(string ending) => "Zamknięte: " + (closed.Length == 0 ? "brak\n" : "\n" + closed)
            + (gone.Length > 0 ? "Już zamknięte wcześniej (nie ma na liście):\n" + gone : "")
            + (skipped.Length > 0 ? "POMINIĘTE:\n" + skipped : "") + ending;
        foreach (var pair in wanted)
        {
            var item = pair.Value;
            var order = results[pair.Key];
            var current = "?";
            var problem = WebWait(step.Title, step.Close, "", 30000);
            if (problem == "")
                problem = FindOrderRow(step, order, out current);
            if (problem != "")
            {
                finished = false;
                count = closedCount;
                return Done("ZATRZYMANE przy " + order + ": " + problem);
            }
            if (current == "?")
            {
                // Powtórka zdalnego makra: dostawy zamknięte w poprzednim przebiegu zniknęły z listy, to nie błąd
                // (10023, 14.12.2026: 11583 i 11584 z wcześniejszego przebiegu dawały „Sprawdź pominięte dostawy”,
                // choć cztery nowe zamknęły się i wydrukowały). Krok nagłówków traktuje je tak samo.
                if (RemoteId != "")
                    gone.Append(order).Append('\n');
                else
                    skipped.Append(order).Append(": nie ma na liście\n");
                continue;
            }
            if (Ahk.ListKey(current, "") != Ahk.ListKey(item.Number, ""))
            {
                skipped.Append(order).Append(": w nagłówku jest \"").Append(current).Append("\" zamiast ").Append(item.Number).Append('\n');
                continue;
            }
            problem = CloseRow(step, order);
            if (problem != "")
            {
                finished = false;
                count = closedCount;
                return Done("ZATRZYMANE przy " + order + ": " + problem);
            }
            closed.Append(order).Append(' ').Append(item.Number).Append('\n');
            if (RemoteId != "")
            {
                lock (MacroCollected)
                    MacroCollected.Codes.Add("zamkniete=" + order);
            }
            closedCount++;
            if (PdfBatch.Mode != "" && closedCount % PdfBatch.Every == 0)
                PdfBatchRun(step.Title);
        }
        count = closedCount;
        finished = skipped.Length == 0;
        return Done(skipped.Length == 0 ? "Wszystkie dostawy z listy są zamknięte." : "Sprawdź pominięte dostawy.");
    }

    /// <summary>
    /// Zamknięcie dostawy z bazy (kilkaset pozycji) trwa w Mercalys dużo dłużej niż faktury: panel z wydrukiem przychodził
    /// po ponad 30 s, dlatego limity są długie. Krótka dostawa i tak idzie od razu dalej.
    /// </summary>
    string CloseRow(Step step, string order)
    {
        var problem = WebPickRow(step.Title, step.Grid, step.NumberColumn, order, 10000);
        var marked = problem == "" && MarkPage(step.Title, step.Tick);
        if (problem == "")
            problem = WebClick(step.Title, step.Close, 10000);
        if (problem == "")
            problem = WebWait(step.Dialog, step.DialogButton, step.DialogText, 120000);
        if (problem == "")
            problem = WebClick(step.Dialog, step.DialogButton, 10000);
        if (problem == "")
            problem = TickAfterReload(step.Title, step.Tick, 600000, marked);
        if (problem == "")
            problem = WebClick(step.Title, step.Save, 10000);
        if (problem == "")
            problem = WaitForRowGone(step, order, 600000);
        return problem;
    }

    /// <summary>
    /// Pole i przycisk panelu są na stronie także przed jego otwarciem, a przeładowanie kasuje zaznaczenie. Znacznik na
    /// stronie mówi, kiedy przeładowanie już było: wtedy wystarczy krótkie sprawdzenie zaznaczenia. Bez wykrytego
    /// przeładowania panel uznajemy za gotowy dopiero po 4 sekundach.
    /// </summary>
    string TickAfterReload(string title, string box, int timeoutMs, bool marked)
    {
        if (IsNewWindow(title))
            return TickInNewWindow(title, box, timeoutMs);
        var deadline = Tick + timeoutMs;
        var reloaded = marked && WaitForReload(title, box, 5000);
        var checks = reloaded ? 1 : 4;
        var pause = reloaded ? 200 : 1000;
        var stable = 0;
        while (true)
        {
            // Panel z polem bywa wolny, więc na pole czekamy do limitu kroku.
            var problem = WebClick(title, box, (int)Math.Max(deadline - Tick, 1000), true);
            if (problem != "")
                return problem;
            Pause(pause);
            stable = IsTicked(title, box) ? stable + 1 : 0;
            if (stable >= checks)
                return "";
            if (Tick >= deadline)
                return "Pole \"" + box + "\" nie zostaje zaznaczone.";
        }
    }

    /// <summary>
    /// Zaznaczenie pola panelu w nowym oknie. Spóźniony bon PDF poprzedniej dostawy zatrzymuje stronę (Mercalys czeka na
    /// koniec programu PDF), więc przy #PDFAUTOCLOSE jest zamykany także tutaj. Klik przez dostępność wysłany do stojącej
    /// strony czeka w kolejce, dlatego następny dopiero po 3 s bez skutku, a co trzeci idzie prawdziwą myszą. Pole ma zostać
    /// zaznaczone przez 4 s, bo przeładowanie po otwarciu panelu kasuje zaznaczenie.
    /// </summary>
    string TickInNewWindow(string title, string box, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var clicks = 0;
        var clickedAt = -3000L;
        var tickedAt = -1L;
        var last = "";
        while (true)
        {
            deadline += AutoClosePdfs();
            if (IsTicked(title, box))
            {
                if (tickedAt < 0)
                    tickedAt = Tick;
                if (Tick - tickedAt >= 4000)
                    return "";
            }
            else
            {
                tickedAt = -1;
                if (Tick - clickedAt >= 3000)
                {
                    var mouse = clicks % 3 == 2;
                    var problem = mouse ? WebMouse(title, box, 0) : WebClick(title, box, 0, true);
                    if (problem == "")
                        clickedAt = Tick;
                    // Nieudany klik też się liczy: pole, które odrzuca dostępność, ma dostać mysz.
                    if (problem == "" || PagesWith(title, box).Count > 0)
                        clicks++;
                    if (problem != last)
                        UiTrace.Add("pole " + box + (mouse ? " (mysz)" : "") + ": " + (problem == "" ? "kliknięte" : problem));
                    last = problem;
                }
            }
            if (Tick >= deadline)
                return "Pole \"" + box + "\" nie zostaje zaznaczone (prób: " + clicks + "). " + last + OpenPages(title);
            Pause(300);
        }
    }

    /// <summary>Nowe okno Mercalys (WebView2): strony czytane przez dostępność, nie przez kontrolkę Internet Explorera.</summary>
    static bool IsNewWindow(string title) =>
        Win.List(title).Exists(hwnd => Html.Documents(hwnd).Exists(doc => doc is UiNode));

    bool MarkPage(string title, string box)
    {
        var marked = false;
        foreach (var doc in PagesWith(title, box))
        {
            if (Html.Mark(doc))
                marked = true;
        }
        return marked;
    }

    bool WaitForReload(string title, string box, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var doc in PagesWith(title, box))
            {
                try
                {
                    if (!Html.HasMark(doc))
                        return true;
                }
                catch { }
            }
            if (Tick >= deadline)
                return false;
            Pause(50);
        }
    }

    /// <summary>Wczytane strony z tym elementem, także gdy jest jeszcze niewidoczny.</summary>
    static List<object> PagesWith(string title, string name)
    {
        var pages = new List<object>();
        foreach (var hwnd in Win.List(title))
        {
            foreach (var item in Html.FindElements(Html.Documents(hwnd), name))
            {
                if (Html.PageLoaded(item.Doc))
                    pages.Add(item.Doc);
            }
        }
        return pages;
    }

    static bool IsTicked(string title, string box)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var item in Html.FindElements(Html.Documents(hwnd), box))
            {
                if (Com.Truthy(item.Element, "checked"))
                    return true;
            }
        }
        return false;
    }

    string WaitForRowGone(Step step, string order, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            if (WebWait(step.Title, step.Close, "", 500) == "" && GridCell(step, order, step.NumberColumn) == "?")
                return "";
            if (Tick >= deadline)
                return "Dostawa nie zniknęła z listy po zatwierdzeniu." + (!IsNewWindow(step.Title) ? ""
                    : " Panel zamknięcia " + (PagesWith(step.Title, step.Tick).Count == 0 ? "jest zamknięty."
                        : "jest dalej otwarty, pole wydruku " + (IsTicked(step.Title, step.Tick) ? "zaznaczone." : "niezaznaczone."))
                    + OpenPages(step.Title));
            Pause(300);
        }
    }

    /// <summary>
    /// Dostawa bywa na innej stronie listy, a lista zostaje na stronie, na której była. Szukamy od pierwszej, bo dostawa może
    /// być przed bieżącą. "" też wtedy, gdy nie ma jej na żadnej stronie: to rozstrzyga GridCell w miejscu wywołania.
    /// </summary>
    string ShowOrderRow(Step step, string order)
    {
        if (step.FirstPage == "" || GridCell(step, order, step.NumberColumn) != "?")
            return "";
        if (PagerAvailable(step.Title, step.FirstPage))
        {
            var problem = TurnPage(step, step.FirstPage);
            if (problem != "")
                return problem;
        }
        while (true)
        {
            if (GridCell(step, order, step.NumberColumn) != "?" || !PagerAvailable(step.Title, step.NextPage))
                return "";
            var problem = TurnPage(step, step.NextPage);
            if (problem != "")
                return problem;
        }
    }

    /// <summary>
    /// Wartość kolumny pola w wierszu dostawy albo "?", gdy jej nie ma na żadnej stronie listy. Lista po zamknięciu
    /// poprzedniej dostawy bywa chwilę w przeładowaniu, a pusta siatka wyglądała jak brak dostawy (10023, 4.12.2026:
    /// 11418 z wpisanym nagłówkiem pominięta jako „nie ma na liście”). Dlatego "?" dopiero po trzech przejściach
    /// wczytanej listy z wierszami, sekundę od siebie; pusta albo przeładowywana lista czeka do 30 s.
    /// </summary>
    string FindOrderRow(Step step, string order, out string current)
    {
        current = "?";
        var deadline = Tick + 30000;
        var misses = 0;
        while (true)
        {
            if (HasGridRows(step.Title, step.Grid))
            {
                var problem = ShowOrderRow(step, order);
                if (problem != "")
                    return problem;
                current = GridCell(step, order, step.FieldColumn);
                if (current != "?" || ++misses >= 3)
                    return "";
            }
            if (Tick >= deadline)
                return "";
            Pause(1000);
        }
    }

    /// <summary>Jak WebPickRow, ale wiersz może być na dowolnej stronie listy (jak przy nagłówkach i zamykaniu dostaw).</summary>
    string WebPickRowOnAnyPage(string title, string grid, int column, string text, int timeoutMs, string firstPage, string nextPage)
    {
        var step = new Step { Title = title, Grid = grid, NumberColumn = column, FieldColumn = column, FirstPage = firstPage, NextPage = nextPage };
        var problem = FindOrderRow(step, text, out var current);
        if (problem != "")
            return problem;
        return current == "?" ? "Nie ma wiersza \"" + text + "\" na żadnej stronie listy \"" + grid + "\"."
            : WebPickRow(title, grid, column, text, timeoutMs);
    }

    static bool HasGridRows(string title, string grid)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                if (Html.GridRows(doc, grid).Count > 0)
                    return true;
            }
        }
        return false;
    }

    /// <summary>Na pierwszej stronie nie ma przycisku pierwszej, a na ostatniej następnej.</summary>
    static bool PagerAvailable(string title, string button)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var item in Html.FindElements(Html.Documents(hwnd), button))
            {
                if (!Com.Truthy(item.Element, "disabled") && Html.IsShown(item.Element))
                    return true;
            }
        }
        return false;
    }

    string TurnPage(Step step, string button)
    {
        var first = FirstRowKey(step.Title, step.Grid);
        var problem = WebClick(step.Title, button, 5000);
        if (problem != "")
            return problem;
        return WaitForNewPage(step.Title, step.Grid, first, 15000) ? "" : "Lista nie przeszła na inną stronę.";
    }

    /// <summary>Wartość kolumny w wierszu z numerem; "?", gdy takiego wiersza nie ma.</summary>
    static string GridCell(Step step, string order, int column)
    {
        foreach (var hwnd in Win.List(step.Title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                foreach (var item in Html.GridRows(doc, step.Grid))
                {
                    if (Ahk.ListKey(Html.CellText(item.Row, step.NumberColumn), "") == Ahk.ListKey(order, ""))
                        return Html.CellText(item.Row, column);
                }
            }
        }
        return "?";
    }

    /// <summary>
    /// Wpis, któremu strona przeładowała się pod klawiszami (nowe okno): pole szukane jest od nowa, najwyżej dwa razy, i tylko
    /// gdy żadne inne pole nie złapało części wpisu. Tab ani Enter jeszcze nie poszły, więc niczego to nie powtarza.
    /// </summary>
    sealed class Retyping
    {
        int lost;
        Dictionary<string, string>? before;

        public string Problem { get; private set; } = "";

        /// <summary>Prawda: pisać od nowa. Fałsz: result to wynik wpisu.</summary>
        public bool Again(UiNode node, string keys, Func<string> type, out string result)
        {
            before ??= node.OtherFields();
            if (lost > 0 && node.StrayField(before, keys) is { Length: > 0 } stray)
            {
                result = Problem + " Część wpisu trafiła do pola \"" + stray + "\".";
                return false;
            }
            result = type();
            if (!node.LostField || lost >= 2)
                return false;
            lost++;
            Problem = result;
            UiTrace.Add("pole zniknęło w trakcie wpisu, piszę od nowa (" + lost + ")");
            return true;
        }
    }

    /// <summary>Pola własne Mercalys reagują na klawisze, a nie na zmianę wartości: potrzebny jest fokus i prawdziwe naciśnięcie.</summary>
    string WebKey(string title, string field, string keys, int timeoutMs)
    {
        Typing.Translate(keys); // zły zapis klawiszy zatrzymuje makro, zanim cokolwiek się wciśnie
        var deadline = Tick + timeoutMs;
        var found = false;
        var retyping = new Retyping();
    search:
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    if (retyping.Problem != "" && !Html.PageLoaded(doc))
                        continue;
                    foreach (var element in Html.FormElements(doc))
                    {
                        if (!(Ahk.Eq(Com.Str(element, "id"), field) || Ahk.Eq(Com.Str(element, "name"), field)) || !Html.IsShown(element))
                            continue;
                        found = true;
                        // Klawisze idą do aktywnego okna: bez tego trafiłyby np. w otwarty PDF.
                        if (!Win.Activate(hwnd, 2000))
                            return "Okno \"" + title + "\" nie stało się aktywne, klawisze trafiłyby w inne okno.";
                        // Pola z własnym skryptem przy wejściu (np. NIP) potrafią rzucić błąd z focus(), choć kursor w nich staje.
                        var focused = true;
                        try { Com.Call(element, "focus"); }
                        catch { focused = false; }
                        Pause(100);
                        if (!focused && !Html.HasFocus(doc, element))
                        {
                            try { Com.Call(element, "click"); } catch { }
                            Pause(100);
                        }
                        if (focused || Html.HasFocus(doc, element))
                        {
                            if (element is UiNode node)
                            {
                                if (!retyping.Again(node, keys, () => node.TypeKeys(keys), out var result))
                                    return result;
                                deadline = Tick + timeoutMs;
                                Pause(300);
                                goto search;
                            }
                            Typing.Send(keys);
                            return "";
                        }
                    }
                }
            }
            if (Tick >= deadline)
                return retyping.Problem != "" ? retyping.Problem
                    : found ? "Nie udało się ustawić kursora w polu \"" + field + "\" w oknie \"" + title + "\"."
                    : "Nie ma pola \"" + field + "\" w oknie \"" + title + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// Pierwszy wolny kod od `first`, najwyżej `tries` prób. Każda próba na świeżej karcie (przycisk `fresh`, pole kodu 0
    /// albo puste), bo po zajętym kodzie w polu sprawdzanym zostałaby nazwa poprzedniej karty.
    /// </summary>
    string WebFreeCode(string title, string fresh, string codeField, string checkField, int first, int tries, int loadMs, out int found)
    {
        found = 0;
        for (var i = 0; i < tries; i++)
        {
            var code = first + i;
            var problem = WebClick(title, fresh, 10000);
            if (problem == "")
                problem = WebWait(title, codeField, "", 30000);
            if (problem == "")
                problem = WebValue(title, codeField, "^0?$", 30000, out _);
            // Znacznik na stronie: po kodzie Mercalys przeładowuje kartę, więc nie czekamy pełnego limitu, tylko na przeładowanie.
            MarkPage(title, codeField);
            if (problem == "")
                problem = WebKey(title, codeField, "^a" + code + "{Tab}", 10000);
            if (problem != "")
                return problem;
            // Po przeładowaniu karta (albo jej brak) już jest: krótkie sprawdzenie. Bez przeładowania cały limit.
            var reloaded = WaitForReload(title, codeField, loadMs);
            if (WebValue(title, checkField, @"\S", reloaded ? 400 : 0, out _) != "")
            {
                found = code;
                return "";
            }
        }
        return "Kody od " + first + " do " + (first + tries - 1) + " są zajęte. Wgraj aktualną listę i wygeneruj makro ponownie.";
    }

    /// <summary>Sprawdza wartość pola po wyrażeniu regularnym. Mercalys formatuje pola po wyjściu z nich, więc wzorzec dopuszcza oba zapisy.</summary>
    string WebValue(string title, string field, string pattern, int timeoutMs, out string value)
    {
        value = "";
        var deadline = Tick + timeoutMs;
        var last = "(brak pola)";
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var item in Html.FindElements(Html.Documents(hwnd), field))
                {
                    if (!(Html.PageLoaded(item.Doc) && Html.IsShown(item.Element)))
                        continue;
                    last = Ahk.Eq(Com.Str(item.Element, "type"), "checkbox")
                        ? (Com.Truthy(item.Element, "checked") ? "tak" : "nie")
                        : Com.Str(item.Element, "value").Trim();
                    if (Ahk.Match(last, pattern))
                    {
                        value = last;
                        return "";
                    }
                }
            }
            if (Tick >= deadline)
                return "Pole \"" + field + "\" ma wartość \"" + last + "\", a miało pasować do \"" + pattern + "\".";
            Pause(100);
        }
    }

    /// <summary>Czy pole da się zmienić; na odblokowanie (strona w trakcie wczytywania) czeka do limitu. "" = pole jest na stronie.</summary>
    string WebEnabled(string title, string field, int timeoutMs, out bool enabled)
    {
        enabled = false;
        var deadline = Tick + timeoutMs;
        var found = false;
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var item in Html.FindElements(Html.Documents(hwnd), field))
                {
                    if (!(Html.PageLoaded(item.Doc) && Html.IsShown(item.Element)))
                        continue;
                    found = true;
                    if (!Html.IsLocked(item.Element))
                    {
                        enabled = true;
                        return "";
                    }
                }
            }
            if (Tick >= deadline)
                return found ? "" : "Nie ma pola \"" + field + "\" w oknie \"" + title + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// Czeka na element i tekst na tej samej stronie: po przeładowaniu stara strona ma jeszcze stare wiersze. Liczba w tekście
    /// musi stać osobno: 10851 nie pasuje do 108510. Kilka tekstów po średniku: wystarczy jeden z nich.
    /// </summary>
    string WebWait(string title, string element, string text, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var pattern = Ahk.Alternatives(text, true);
        while (true)
        {
            deadline += AutoClosePdfs();
            foreach (var hwnd in Win.List(title))
            {
                foreach (var item in Html.FindElements(Html.Documents(hwnd), element))
                {
                    if (!(Html.PageLoaded(item.Doc) && Html.IsShown(item.Element)))
                        continue;
                    if (text == "")
                        return "";
                    try
                    {
                        if (pattern.IsMatch(Html.BodyText(item.Doc)))
                            return "";
                    }
                    catch { }
                }
            }
            if (Tick >= deadline)
                return text == "" ? "Nie pojawił się element \"" + element + "\"."
                    : "Nie pojawił się element \"" + element + "\" z tekstem \"" + text + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// Czeka na wczytaną stronę, której adres zawiera fragment, z widocznym elementem (albo jednym z kilku po przecinku).
    /// Komunikat z listy dialogs zamyka i zwraca "DIALOG" (hit = który). Komunikaty idą pierwsze.
    /// </summary>
    string WebPage(string title, string address, string element, int timeoutMs, List<DialogCase> dialogs, out DialogCase? hit)
    {
        hit = null;
        var deadline = Tick + timeoutMs;
        while (true)
        {
            deadline += AutoClosePdfs();
            foreach (var dialog in dialogs)
            {
                var problem = CloseAlert(dialog.Title, dialog.Expected, dialog.Button, out var shown);
                if (problem != "")
                {
                    dialog.Shown = shown;
                    hit = dialog;
                    return problem;
                }
            }
            foreach (var hwnd in Win.List(title))
            {
                var docs = Html.Documents(hwnd);
                foreach (var name in element.Split(','))
                {
                    foreach (var item in Html.FindElements(docs, name.Trim()))
                    {
                        if (Html.PageLoaded(item.Doc) && Ahk.Has(Html.Url(item.Doc), address) && Html.IsShown(item.Element))
                            return "";
                    }
                }
            }
            if (Tick >= deadline)
                return "Nie pojawiła się strona \"" + address + "\" z elementem \"" + element + "\"." + (timeoutMs > 0 ? OpenPages(title) : "");
            Pause(100);
        }
    }

    /// <summary>
    /// #PDFAUTOCLOSE: otwarte bony PDF zamykane całym oknem w trakcie czekania (wszystkie, też te, które przyjdą kilka
    /// sekund po poprzednim). Zwraca czas zamykania, o który czekanie się wydłuża.
    /// </summary>
    long AutoClosePdfs()
    {
        if (PdfAutoClose == "" || Win.List(PdfAutoClose).Count == 0)
            return 0;
        var started = Tick;
        WinCloseAll(PdfAutoClose, 15000);
        return Tick - started;
    }

    string WebPage(string title, string address, string element, int timeoutMs) =>
        WebPage(title, address, element, timeoutMs, new List<DialogCase>(), out _);

    /// <summary>
    /// Komunikat zamiast oczekiwanej strony: okno z przyciskiem i tekstem (w treści albo w adresie, np.
    /// BoiteAlerte.aspx?Msg=brak+PZ…). Zamyka je i zwraca "DIALOG"; bez takiego okna "".
    /// </summary>
    string CloseAlert(string title, string expected, string button, out string shown)
    {
        shown = "";
        foreach (var hwnd in Win.List(title))
        {
            var docs = Html.Documents(hwnd);
            var buttons = Html.FindElements(docs, button);
            // Nowe okno: komunikat po integracji (zintegrowane i błędy) zatrzymał makro (19.12.2026), więc zwykły
            // komunikat poznajemy po tym, że nie jest pytaniem, a nie tylko po adresie i napisie przycisku.
            var alert = Ahk.Eq(button, "Fermer") && UiDialog.Is(hwnd) && !UiDialog.IsQuestion(docs);
            if (alert && buttons.Count == 0 && UiDialog.CloseButton(docs) is { } close)
                buttons.Add(close);
            foreach (var item in buttons)
            {
                if (!Html.PageLoaded(item.Doc))
                    continue;
                var text = "";
                try { text = Html.BodyText(item.Doc); } catch { }
                // Nowe okno koduje spacje i polskie litery przez %, dawne przez +.
                var url = Uri.UnescapeDataString(Html.Url(item.Doc).Replace("+", " "));
                // Komunikat z „Fermer” to w nowym oknie DialogAlert.aspx; makra z serwera pytają o dawną nazwę BoiteAlerte.
                if (alert || Ahk.Has(url, "DialogAlert.aspx"))
                    url += " BoiteAlerte.aspx";
                var matched = false;
                foreach (var piece in expected.Split(';'))
                {
                    if (piece.Trim() != "" && (Ahk.Has(text, piece.Trim()) || Ahk.Has(url, piece.Trim())))
                        matched = true;
                }
                if (!matched)
                    continue;
                shown = Ahk.Collapse(text.Trim());
                Activate(hwnd);
                Html.ClickWithoutWaiting(item.Doc, item.Element);
                return Win.WaitClose(hwnd, 10000, Pause) ? "DIALOG" : "Okno komunikatu \"" + expected + "\" się nie zamknęło.";
            }
        }
        return "";
    }

    /// <summary>Czeka na okno komunikatu z tekstem i je zamyka. "" albo opis problemu.</summary>
    string WebAlert(string title, string expected, string button, int timeoutMs, out string shown)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            var problem = CloseAlert(title, expected, button, out shown);
            if (problem == "DIALOG")
                return "";
            if (problem != "")
                return problem;
            if (Tick >= deadline)
                return "Nie pojawiło się okno komunikatu \"" + expected + "\"." + OpenPages("Mercalys");
            Pause(100);
        }
    }

    /// <summary>Ustawia pole albo listę i sprawdza wynik; lista bez takiej pozycji to błąd, nie cicha zmiana na inną.</summary>
    string WebSetValue(string title, string field, string value, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var retyping = new Retyping();
    search:
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    if (retyping.Problem != "" && !Html.PageLoaded(doc))
                        continue;
                    foreach (var element in Html.FormElements(doc))
                    {
                        if (!Ahk.Eq(Com.Str(element, "id"), field) && !Ahk.Eq(Com.Str(element, "name"), field))
                            continue;
                        if (Com.Truthy(element, "disabled") || !Html.IsShown(element))
                            continue;
                        // Po przerwanym wpisie sama wartość nie wystarcza: pole trzeba jeszcze zatwierdzić Tabem.
                        if (retyping.Problem == "" && Ahk.Eq(Com.Str(element, "value"), value))
                            return "";
                        if (int.TryParse(Com.Str(element, "maxLength"), NumberStyles.Integer, CultureInfo.InvariantCulture, out var limit)
                            && limit > 0 && limit < 100000 && value.Length > limit)
                            return "Wartość \"" + value + "\" jest dłuższa niż pole \"" + field + "\" (najwyżej " + limit + " znaków).";
                        if (element is UiNode { IsTextField: true } node)
                        {
                            if (!Win.Activate(hwnd, 2000))
                                return "Okno \"" + title + "\" nie stało się aktywne, klawisze trafiłyby w inne okno.";
                            try { node.Call("focus", new object?[0]); }
                            catch { break; } // strona się przeładowała: szukamy pola od nowa
                            Pause(100);
                            if (!retyping.Again(node, value, () => node.EnterText(value), out var result))
                                return result;
                            deadline = Tick + timeoutMs;
                            Pause(300);
                            goto search;
                        }
                        try
                        {
                            var previous = Com.Str(element, "value");
                            Com.Set(element, "value", value);
                            if (!Ahk.Eq(Com.Str(element, "value"), value))
                            {
                                Com.Set(element, "value", previous); // lista bez tej pozycji zostałaby pusta
                                return "Pole \"" + field + "\" nie przyjęło wartości \"" + value + "\".";
                            }
                            Activate(hwnd);
                            Html.FireChange(doc, element);
                            return "";
                        }
                        catch { }
                    }
                }
            }
            if (Tick >= deadline)
                return retyping.Problem != "" ? retyping.Problem : "Nie ma pola \"" + field + "\" w oknie \"" + title + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// Okno z wynikiem blokuje główną stronę. Zamyka je tylko oczekiwany komunikat, każdy inny zatrzymuje pętlę. Liczą się
    /// tylko strony z przyciskiem okna (np. „Fermer”): główne okno Mercalys też ma w tytule „Les Mousquetaires”.
    /// </summary>
    string ConfirmDialog(string title, string expected, string button, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    var text = "";
                    try
                    {
                        if (Html.PageLoaded(doc) && Html.FindElements(new List<object> { doc }, button).Count > 0)
                            text = Html.BodyText(doc).Trim();
                    }
                    catch { }
                    if (text == "")
                        continue;
                    if (!Ahk.Has(text, expected))
                        return "Mercalys pokazał inny komunikat: " + text;
                    var problem = WebClick(title, button, 5000);
                    if (problem != "")
                        return problem;
                    return Win.WaitClose(hwnd, 10000, Pause) ? "" : "Okno potwierdzenia się nie zamknęło.";
                }
            }
            if (Tick >= deadline)
                return "Nie pojawiło się okno potwierdzenia \"" + expected + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// Pytanie, które pojawia się tylko czasem. Liczą się tylko strony z tym przyciskiem. Okno z innym tekstem zostaje dla
    /// kolejnych linii makra, więc nie czekamy wtedy do końca limitu. „*” = każde okno z tym przyciskiem.
    /// </summary>
    string OptionalDialog(string title, string expected, string button, int timeoutMs, out bool clicked, out string shown)
    {
        clicked = false;
        shown = "";
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    object? element = null;
                    var text = "";
                    try
                    {
                        // Przycisk po id, a bez niego po name, value albo tekście (np. „Fermer” w oknie komunikatu bez id).
                        if (Html.PageLoaded(doc))
                        {
                            var found = Html.FindElements(new List<object> { doc }, button);
                            if (found.Count > 0)
                            {
                                element = found[0].Element;
                                text = Html.BodyText(doc).Trim();
                            }
                        }
                    }
                    catch { }
                    if (text == "" || element == null)
                        continue;
                    var matched = expected == "*";
                    foreach (var piece in expected.Split(';'))
                    {
                        if (piece.Trim() != "" && piece.Trim() != "*" && Ahk.Has(text, piece.Trim()))
                            matched = true;
                    }
                    if (!matched)
                        return "";
                    Activate(hwnd);
                    Html.ClickWithoutWaiting(doc, element);
                    clicked = true;
                    shown = Ahk.Collapse(text);
                    return Win.WaitClose(hwnd, 10000, Pause) ? "" : "Okno pytania \"" + expected + "\" się nie zamknęło.";
                }
            }
            if (Tick >= deadline)
                return "";
            Pause(100);
        }
    }

    /// <summary>
    /// Najgłębszy widoczny element z tekstem (bez wielkości liter). Jedno pole wyboru obok napisu (w nim, w jego rodzicu
    /// albo dziadku) dostaje klik, gdy nie jest zaznaczone; bez pola klik idzie w sam napis.
    /// </summary>
    string WebTextClick(string title, string text, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    if (!Html.PageLoaded(doc))
                        continue;
                    object? target = null;
                    try
                    {
                        var all = Com.Get(doc, "all");
                        var count = Com.Length(all);
                        for (var i = 0; i < count; i++)
                        {
                            var element = Com.Item(all, i);
                            var tag = Com.Str(element, "tagName").ToUpperInvariant();
                            if (tag == "HTML" || tag == "BODY" || tag == "SCRIPT" || tag == "STYLE" || tag == "FORM")
                                continue;
                            // Kolejność dokumentu: potomek stoi po przodku, więc ostatni pasujący jest najgłębszy.
                            if (Ahk.Has(Com.Str(element, "innerText"), text) && Html.IsShown(element!))
                                target = element;
                        }
                    }
                    catch { }
                    if (target == null)
                        continue;
                    object? box = null;
                    object? node = target;
                    for (var level = 0; level < 3; level++)
                    {
                        var boxes = new List<object>();
                        foreach (var input in Html.Tags(node!, "input"))
                        {
                            if (" checkbox radio ".Contains(" " + Com.Str(input, "type").ToLowerInvariant() + " "))
                                boxes.Add(input);
                        }
                        if (boxes.Count == 1)
                        {
                            box = boxes[0];
                            break;
                        }
                        if (boxes.Count > 1)
                            break;
                        node = Com.TryGet(node, "parentElement");
                        if (!Com.IsObject(node))
                            break;
                    }
                    Activate(hwnd);
                    if (box != null)
                    {
                        if (!Com.Truthy(box, "checked"))
                            Html.ClickWithoutWaiting(doc, box);
                    }
                    else
                        Html.ClickWithoutWaiting(doc, target);
                    return "";
                }
            }
            if (Tick >= deadline)
                return "Nie ma napisu \"" + text + "\" w oknie \"" + title + "\".";
            Pause(100);
        }
    }

    /// <summary>
    /// Podwójny klik w wiersz z tekstem. Siatka "*" = każdy najgłębszy wiersz tabeli strony, bo nazwy listy kodów EAN
    /// karty artykułu (ar-e005) nie znamy.
    /// </summary>
    string WebDoubleClickRow(string title, string grid, string text, int timeoutMs)
    {
        var deadline = Tick + timeoutMs;
        var pattern = new Regex(@"(?<!\d)" + Regex.Escape(text) + @"(?!\d)");
        while (true)
        {
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    if (!Html.PageLoaded(doc))
                        continue;
                    var candidates = new List<object>();
                    if (grid != "*")
                    {
                        foreach (var item in Html.GridRows(doc, grid))
                            candidates.Add(item.Row);
                    }
                    else
                    {
                        foreach (var row in Html.Tags(doc, "tr"))
                        {
                            if (Html.Tags(row, "tr").Count == 0)
                                candidates.Add(row);
                        }
                    }
                    foreach (var row in candidates)
                    {
                        if (!(Html.IsShown(row) && pattern.IsMatch(Html.RowText(row))))
                            continue;
                        Activate(hwnd);
                        try
                        {
                            Html.DoubleClickRow(doc, row);
                            return "";
                        }
                        catch { }
                    }
                }
            }
            if (Tick >= deadline)
                return "Nie ma wiersza z \"" + text + "\" w oknie \"" + title + "\".";
            Pause(100);
        }
    }

    /// <summary>WEBSHOW: HTML elementów (albo wiersza z komórką o tym tekście) do Schowka, niczego nie klika.</summary>
    string WebShow(string title, string buttons)
    {
        var report = new StringBuilder("Odtwarzacz w wersji " + App.Version + "\n");
        foreach (var raw in buttons.Split(','))
        {
            var button = raw.Trim();
            var found = false;
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    foreach (var element in Html.AllElements(doc))
                    {
                        if (!Html.IsButton(element, button))
                            continue;
                        found = true;
                        var holder = element;
                        for (var i = 0; i < 2; i++)
                        {
                            var parent = Com.TryGet(holder, "parentElement");
                            if (Com.IsObject(parent))
                                holder = parent!;
                        }
                        report.Append('\n').Append(button).Append(" na ").Append(Html.Url(doc)).Append(":\n")
                            .Append(Ahk.Left(Com.Str(holder, "outerHTML"), 6000)).Append('\n');
                    }
                }
            }
            if (!found)
            {
                // Wiersz listy to nie przycisk: szukamy komórki o tym tekście i pokazujemy jej wiersz.
                foreach (var hwnd in Win.List(title))
                {
                    foreach (var doc in Html.Documents(hwnd))
                    {
                        foreach (var cell in Html.Tags(doc, "td"))
                        {
                            if (!found && Ahk.Eq(Com.Str(cell, "innerText").Trim(), button))
                            {
                                found = true;
                                report.Append("\nWiersz ").Append(button).Append(" na ").Append(Html.Url(doc)).Append(":\n")
                                    .Append(Ahk.Left(Com.Str(Com.TryGet(cell, "parentElement"), "outerHTML"), 6000)).Append('\n');
                            }
                        }
                    }
                }
            }
            if (!found)
                report.Append('\n').Append(button).Append(": nie znaleziono\n");
        }
        App.SetClipboard(report.ToString());
        return report.ToString();
    }
}
