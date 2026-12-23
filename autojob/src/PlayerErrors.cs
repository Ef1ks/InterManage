using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;

namespace Intermanage.AutoJob;

/// <summary>Pola WEBERRORS za limitem: błąd „art. dostarczony nie wybrany” i przypisanie go do zamówienia dostawcy.</summary>
sealed class UnorderedStep
{
    /// <summary>Tekst błędu na liście i przycisk „Przetw. ano.”.</summary>
    public string Text = "", Handle = "";
    /// <summary>Pole „Dostawa z przeznaczenia nr”, „Tworzenie kodu” i „Zatwierdź” na ekranie artykułu.</summary>
    public string Field = "", Create = "", Approve = "";
    public string Supplier = "", SupplierName = "", Origins = "";
    /// <summary>Ekran pustego zamówienia: kod dostawcy, lista, Zatwierdź i pytanie o puste zamówienie.</summary>
    public string SupplierField = "", SupplierGrid = "", SupplierApprove = "", Dialog = "", DialogText = "", DialogButton = "";
}

/// <summary>
/// Artykuły dostarczone, a niezamówione, na liście błędów pobrania dostawy z bazy (opis pracownika sklepu z 19.12.2026):
/// wiersz → „Przetw. ano.” → zamówienie dostawcy z listy (bez niego „Tworzenie kodu”) → Zatwierdź, aż znikną wszystkie.
/// Tylko nowe okno Mercalys: listy zamówień w dawnym oknie nie da się odczytać.
/// </summary>
sealed partial class Player
{
    /** Mercalys rano potrafi wczytywać ekran kilka minut. */
    const int ErrorsPageMs = 300000;
    const int OrderListMs = 10000;
    const string ErrorsFirstPage = "pgrDetail_ibtPremier";
    const string ErrorsNextPage = "pgrDetail_ibtSuivant";

    /// <summary>
    /// "" = na liście nie ma już tych błędów, inaczej opis problemu. order: na wejściu zamówienie tego dostawcy znane
    /// z makra albo "", na wyjściu to, do którego trafiły artykuły. expected: ile razy każdy wiersz był na liście.
    /// </summary>
    string HandleUnordered(string title, string listElement, UnorderedStep step, List<string> expected, ref string order, out int handled)
    {
        handled = 0;
        var left = expected.GroupBy(text => text).ToDictionary(group => group.Key, group => group.Count());
        while (true)
        {
            var problem = FindUnordered(title, listElement, step.Text, out var found);
            if (problem != "")
                return problem;
            if (found == null)
                return "";
            var text = Html.RowText(found.Row);
            var code = Html.CellText(found.Row, 0);
            if (!Regex.IsMatch(code, @"^\d+$"))
                return "Wiersz z błędem \"" + step.Text + "\" nie ma kodu artykułu: " + text;
            // Wiersz, który po zatwierdzeniu dalej stoi na liście, zapętliłby makro.
            if (!left.TryGetValue(text, out var times) || times == 0)
                return "Artykuł po przypisaniu do zamówienia " + order + " dalej jest na liście błędów: " + text;
            left[text] = times - 1;

            problem = WebPickRowMatching(title, found.Grid, "i)^" + code + @"(?!\d).*" + Regex.Escape(step.Text), 10000, out _);
            if (problem == "")
                problem = WebClick(title, step.Handle, 10000);
            if (problem == "")
                problem = WebWait(title, step.Field, code, ErrorsPageMs);
            if (problem == "")
                problem = ChooseOrder(title, step, ref order);
            if (problem == "")
                problem = WebClick(title, step.Approve, 10000);
            if (problem == "")
                problem = WebWait(title, listElement, "", ErrorsPageMs);
            if (problem != "")
                return "Artykuł " + text + ": " + problem + OpenPages(title);
            handled++;
        }
    }

    /// <summary>Pierwszy wiersz z tym błędem, od pierwszej strony listy; found = null, gdy nie ma go na żadnej.</summary>
    string FindUnordered(string title, string listElement, string text, out GridRow? found)
    {
        found = null;
        var step = new Step { Title = title, Grid = "*" };
        var rows = ErrorRows(title, listElement);
        if (rows == null)
            return "Nie wczytała się lista błędów pobrania." + OpenPages(title);
        if (rows.Count > 0 && PagerAvailable(title, ErrorsFirstPage))
        {
            var problem = TurnPage(step, ErrorsFirstPage);
            if (problem != "")
                return "Lista błędów pobrania: " + problem;
            rows = VisibleGridRows(title, "*", 10000);
        }
        while (true)
        {
            found = rows.FirstOrDefault(item => Ahk.Has(Html.RowText(item.Row), text));
            if (found != null || !PagerAvailable(title, ErrorsNextPage))
                return "";
            var problem = TurnPage(step, ErrorsNextPage);
            if (problem != "")
                return "Lista błędów pobrania: " + problem;
            rows = VisibleGridRows(title, "*", 10000);
        }
    }

    /// <summary>Wiersze wczytanej listy błędów; pusta dopiero po 3 s bez wierszy, null = lista się nie wczytała.</summary>
    List<GridRow>? ErrorRows(string title, string listElement)
    {
        var deadline = Tick + ErrorsPageMs;
        long emptySince = 0;
        while (true)
        {
            var pages = PagesWith(title, listElement);
            foreach (var doc in pages)
            {
                var rows = Html.GridRows(doc, "*");
                if (rows.Count > 0)
                    return rows;
            }
            if (pages.Count == 0)
                emptySince = 0;
            else if (emptySince == 0)
                emptySince = Tick;
            else if (Tick - emptySince >= 3000)
                return new List<GridRow>();
            if (Tick >= deadline)
                return null;
            Pause(200);
        }
    }

    /// <summary>Wybiera zamówienie dostawcy w „Dostawa z przeznaczenia nr”; gdy nie ma żadnego, tworzy puste i wybiera je.</summary>
    string ChooseOrder(string title, UnorderedStep step, ref string order)
    {
        for (var created = false; ; created = true)
        {
            var rows = OpenOrderList(title, step.Field, out var popup);
            var fitting = rows.Where(row => HasSupplierName(Html.RowText(row), step.SupplierName)
                && Html.Cells(row).Any(cell => step.Origins.Split(';').Any(origin => Ahk.Eq(Ahk.Trim(Com.Str(cell, "innerText").Replace('\u00A0', ' ')), origin.Trim()))))
                .ToList();
            var wanted = order;
            var choice = wanted != "" ? rows.FirstOrDefault(row => OrderNumber(row) == wanted) : fitting.Count == 1 ? fitting[0] : null;
            if (choice != null)
            {
                var number = OrderNumber(choice);
                if (number == "")
                    return "Zamówienie na liście nie ma numeru: " + Html.RowText(choice);
                Html.ClickWithoutWaiting(popup!, choice);
                var problem = WebValue(title, step.Field, "^0*" + number + "$", 15000, out _);
                if (problem != "")
                    return problem;
                order = number;
                Pause(1000); // wybór z listy potrafi przeładować stronę
                return WebWait(title, step.Approve, "", ErrorsPageMs);
            }
            CloseOrderList(popup);
            var shown = string.Join("; ", rows.Select(Html.RowText));
            if (wanted != "")
                return "Na liście dostaw nie ma zamówienia " + wanted + " dostawcy " + step.Supplier + (shown == "" ? "." : ": " + shown);
            // Lista nie ma dat, więc nie wiadomo, które zamówienie jest tej dostawy.
            if (fitting.Count > 1)
                return "Dostawca " + step.Supplier + " ma kilka zamówień, wybierz właściwe ręcznie: " + shown;
            if (created)
                return "Po „Tworzenie kodu” na liście dostaw dalej nie ma zamówienia dostawcy " + step.Supplier + (shown == "" ? "." : ": " + shown);
            var creating = CreateEmptyOrder(title, step);
            if (creating != "")
                return "Tworzenie zamówienia dostawcy " + step.Supplier + ": " + creating;
        }
    }

    static string OrderNumber(object row)
    {
        var text = Html.CellText(row, 0);
        return Regex.IsMatch(text, @"^\d+$") ? Ahk.LTrimZeros(text) : "";
    }

    /// <summary>
    /// Rozwija listę pola (ramka ListeDeroulantePage.aspx na głównej stronie) i zwraca jej wiersze. Lista, która się nie
    /// pokazała po dwóch klikach, liczy się jak pusta: nie wiadomo, czy Mercalys otwiera listę bez pozycji.
    /// </summary>
    List<object> OpenOrderList(string title, string field, out object? popup)
    {
        popup = null;
        var arrow = Regex.Replace(field, "_TxtBox$", "", RegexOptions.IgnoreCase) + "_ZoneClickable";
        for (var attempt = 1; attempt <= 2; attempt++)
        {
            // Lista z poprzedniego otwarcia może jeszcze wisieć; nowa ma inny numer strony.
            var before = new HashSet<string>(OrderLists(title, field).Select(doc => Com.Str(doc, "uniqueID")));
            if (WebClick(title, arrow, 10000) != "")
                continue;
            var started = Tick;
            long emptySince = 0;
            while (Tick - started < OrderListMs)
            {
                Pause(200);
                var doc = OrderLists(title, field).FirstOrDefault(page => !before.Contains(Com.Str(page, "uniqueID")) || Tick - started >= 5000);
                if (doc == null || !Html.PageLoaded(doc))
                    continue;
                popup = doc;
                var rows = Html.GridRows(doc, "*").Select(item => item.Row).ToList();
                if (rows.Count > 0)
                    return rows;
                if (emptySince == 0)
                    emptySince = Tick;
                else if (Tick - emptySince >= 2000)
                    return rows;
            }
        }
        UiTrace.Add("lista " + field + " się nie otworzyła");
        return new List<object>();
    }

    static List<object> OrderLists(string title, string field) =>
        Win.List(title).SelectMany(Html.Documents)
            .Where(doc => Ahk.Has(Html.Url(doc), "ListeDeroulantePage") && Ahk.Has(Html.Url(doc), field)).ToList();

    /// <summary>Krzyżyk listy (odnośnik z obrazkiem „Fermer”).</summary>
    void CloseOrderList(object? popup)
    {
        if (popup == null)
            return;
        try
        {
            var cross = Html.Tags(popup, "a").FirstOrDefault();
            if (cross != null)
                Html.ClickWithoutWaiting(popup, cross);
        }
        catch { }
        Pause(500);
    }

    /// <summary>„Tworzenie kodu”, jak w integracji bez zamówienia: kod dostawcy, Zatwierdź, Tak = puste zamówienie.</summary>
    string CreateEmptyOrder(string title, UnorderedStep step)
    {
        var problem = WebClick(title, step.Create, 10000);
        if (problem == "")
            problem = WebWait(title, step.SupplierField, "", ErrorsPageMs);
        if (problem == "")
            problem = WebKey(title, step.SupplierField, "^a" + step.Supplier + "{Enter}", 10000);
        if (problem != "")
            return problem;
        Pause(1500);
        // Lista pod kodem bywa pusta (Enter już wybrał dostawcę): wtedy od razu Zatwierdź.
        problem = WebPickRowMatching(title, step.SupplierGrid, @"(?<!\d)0*" + step.Supplier + @"(?!\d)", 5000, out var missing);
        if (problem != "" && !missing)
            return problem;
        problem = WebClick(title, step.SupplierApprove, 10000);
        if (problem == "")
            problem = WebWait(step.Dialog, step.DialogButton, step.DialogText, ErrorsPageMs);
        if (problem == "")
            problem = WebClick(step.Dialog, step.DialogButton, 10000);
        if (problem != "")
            return problem;
        Pause(1500);
        return WebWait(title, step.Field, "", ErrorsPageMs);
    }

    /// <summary>
    /// Do opisu błędu: otwarte strony nowego okna Mercalys, a przy komunikacie także treść i przyciski. Bez tego wynik
    /// makra ze sklepu nie mówił, na jakim komunikacie stanęło.
    /// </summary>
    static string OpenPages(string title)
    {
        try
        {
            var pages = Win.List(title).Where(hwnd => !UiDialog.Is(hwnd)).SelectMany(UiNode.Documents).ToList();
            if (pages.Count == 0)
                return "";
            var lines = pages.Where(page => page.Frame != null).Select(page => "- " + UiTrace.Page(page) + (page.DialogKey == "" ? ""
                : ", treść: " + Ahk.Left(Ahk.Collapse(Html.BodyText(page)), 300)
                    + ", przyciski: " + string.Join(", ", Html.ClickableElements(page).Select(UiDialog.Caption))));
            return "\nOtwarte strony Mercalys:\n" + Ahk.Left(string.Join("\n", lines), 1500);
        }
        catch { return ""; }
    }

    /// <summary>
    /// Do opisu błędu: treść i przyciski komunikatów Mercalys otwartych w chwili zatrzymania, w starym i nowym oknie.
    /// Komunikat zostaje otwarty, więc przy komputerze widać to samo, co w wyniku makra.
    /// </summary>
    static string OpenMessages()
    {
        try
        {
            var lines = new List<string>();
            foreach (var hwnd in Win.List("Les Mousquetaires"))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    var text = Ahk.Collapse(Html.BodyText(doc)).Trim();
                    if (text == "")
                        continue;
                    var buttons = Html.ClickableElements(doc).Select(UiDialog.Caption).Where(caption => caption.Trim() != "");
                    lines.Add("- " + Ahk.Left(text, 400) + " [przyciski: " + string.Join(", ", buttons) + "]");
                }
            }
            return lines.Count == 0 ? "" : "\nOtwarty komunikat Mercalys:\n" + Ahk.Left(string.Join("\n", lines.Distinct()), 1500);
        }
        catch { return ""; }
    }
}
