using System;
using System.Collections.Generic;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;

namespace Intermanage.AutoJob;

/// <summary>Element strony razem z dokumentem, w którym stoi (ramki mają własne dokumenty).</summary>
sealed class Found
{
    public Found(object doc, object element)
    {
        Doc = doc;
        Element = element;
    }

    public object Doc { get; }
    public object Element { get; }
}

/// <summary>Wiersz siatki Mercalys z numerem z setSelectedLigne i nazwą siatki.</summary>
sealed class GridRow
{
    public GridRow(object row, string index, string grid)
    {
        Row = row;
        Index = index;
        Grid = grid;
    }

    public object Row { get; }
    public string Index { get; }
    public string Grid { get; }
}

/// <summary>
/// Strony HTML w oknach Mercalys (kontrolka Internet Explorer_Server) przez COM: odpowiedniki HtmlDocuments,
/// FindElements, IsShown, ClickWithoutWaiting, GridRows, CellText i reszty pomocników stron z player.ahk.
/// </summary>
static class Html
{
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern uint RegisterWindowMessage(string name);
    [DllImport("user32.dll", SetLastError = true)] static extern IntPtr SendMessageTimeout(IntPtr hwnd, uint msg, IntPtr wParam, IntPtr lParam, uint flags, uint timeout, out IntPtr result);
    [DllImport("oleacc.dll")] static extern int ObjectFromLresult(IntPtr result, ref Guid iid, IntPtr wParam, [MarshalAs(UnmanagedType.IUnknown)] out object document);

    static readonly uint HtmlGetObject = RegisterWindowMessage("WM_HTML_GETOBJECT");
    internal const string ServerClass = "Internet Explorer_Server";
    static Guid IHTMLDocument2 = new("332C4425-26CB-11D0-B483-00C04FD90119");
    const uint SMTO_ABORTIFHUNG = 2;
    const char Nbsp = ' ';
    static int markCounter;

    // --- Dokumenty i elementy ---

    /// <summary>Dokumenty wszystkich widocznych kart okna razem z ramkami. Działa też dla okien dialogowych strony.</summary>
    public static List<object> Documents(IntPtr hwnd)
    {
        var docs = new List<object>();
        try
        {
            foreach (var control in Win.Children(hwnd))
            {
                if (Win.ClassName(control) != ServerClass || !Win.Visible(control))
                    continue;
                var doc = DocumentOf(control);
                if (doc != null)
                    AddWithFrames(doc, docs);
            }
            // Nowe okno Mercalys (WebView2): bez kontrolki IE, strona przez dostępność Windows.
            if (docs.Count == 0)
                docs.AddRange(UiDialog.Pages(hwnd));
        }
        catch { }
        return docs;
    }

    static void AddWithFrames(object doc, List<object> docs)
    {
        docs.Add(doc);
        try
        {
            var frames = Com.Get(doc, "frames");
            var count = Com.Length(frames);
            for (var i = 0; i < count; i++)
            {
                try
                {
                    var frame = Com.Item(frames, i);
                    var inner = Com.Get(frame, "document");
                    if (inner != null)
                        AddWithFrames(inner, docs);
                }
                catch { }
            }
        }
        catch { }
    }

    static object? DocumentOf(IntPtr control)
    {
        if (SendMessageTimeout(control, HtmlGetObject, IntPtr.Zero, IntPtr.Zero, SMTO_ABORTIFHUNG, 1000, out var result) == IntPtr.Zero)
            return null;
        if (result == IntPtr.Zero)
            return null;
        var iid = IHTMLDocument2;
        return ObjectFromLresult(result, ref iid, IntPtr.Zero, out var doc) == 0 ? doc : null;
    }

    /// <summary>Dla Alt+R: czemu kontrolka strony nie oddała dokumentu (zawieszona, bez uprawnień, ukryta).</summary>
    internal static string WhyNoDocument(IntPtr control)
    {
        if (SendMessageTimeout(control, HtmlGetObject, IntPtr.Zero, IntPtr.Zero, SMTO_ABORTIFHUNG, 5000, out var result) == IntPtr.Zero)
            return "brak odpowiedzi, błąd Windows " + Marshal.GetLastWin32Error();
        if (result == IntPtr.Zero)
            return "kontrolka nie podała dokumentu";
        var iid = IHTMLDocument2;
        var code = ObjectFromLresult(result, ref iid, IntPtr.Zero, out _);
        return code == 0 ? "odczytana" : "błąd COM 0x" + code.ToString("X8");
    }

    /// <summary>Strona w trakcie przeładowania odmawia dostępu: to znaczy tylko, że jeszcze jej nie ma.</summary>
    public static bool PageLoaded(object doc)
    {
        try { return Com.Text(Com.Get(doc, "readyState")) == "complete"; }
        catch { return false; }
    }

    public static string Url(object doc) => Com.Str(doc, "URL");

    public static string BodyText(object doc) => Com.Text(Com.Get(Com.Get(doc, "body"), "innerText"));

    public static object? ById(object doc, string id)
    {
        try
        {
            var element = Com.Call(doc, "getElementById", id);
            return Com.Str(element, "tagName") != "" ? element : null;
        }
        catch { return null; }
    }

    /// <summary>Najpierw po id (szybko), potem pełny przegląd po id, name, value i tekście (przyciski po napisie).</summary>
    public static List<Found> FindElements(List<object> docs, string name)
    {
        var found = new List<Found>();
        foreach (var doc in docs)
        {
            var element = ById(doc, name);
            if (element != null)
                found.Add(new Found(doc, element));
        }
        if (found.Count > 0)
            return found;
        foreach (var doc in docs)
        {
            foreach (var element in AllElements(doc))
            {
                if (IsButton(element, name))
                    found.Add(new Found(doc, element));
            }
        }
        // Nowe okno: komunikat BoiteAlerte ma odnośnik „Zamknij” bez id, a makra pytają o „Fermer” (Różne ceny, 30.12.2026).
        if (found.Count == 0 && Ahk.Eq(name, "Fermer") && UiDialog.NamedCloseButton(docs) is { } close)
            found.Add(close);
        return found;
    }

    public static bool IsButton(object element, string button)
    {
        foreach (var name in new[] { "id", "name", "value", "innerText" })
        {
            if (Ahk.Eq(Com.Str(element, name).Trim(), button))
                return true;
        }
        return false;
    }

    /// <summary>Pole, którego nie da się zmienić: wyłączone albo tylko do odczytu.</summary>
    public static bool IsLocked(object element) => Com.Truthy(element, "disabled") || Com.Truthy(element, "readOnly");

    /// <summary>Przyciski Mercalys to puste odnośniki o szerokości 0, więc o widoczności decyduje styl elementu i rodziców.</summary>
    public static bool IsShown(object element)
    {
        try
        {
            if (Com.Str(Com.TryGet(element, "currentStyle"), "visibility") == "hidden")
                return false;
            object? node = element;
            while (Com.IsObject(node))
            {
                if (Com.Str(Com.TryGet(node, "currentStyle"), "display") == "none")
                    return false;
                node = Com.TryGet(node, "parentElement");
            }
            return true;
        }
        catch
        {
            return false;
        }
    }

    public static List<object> Tags(object root, string tag)
    {
        var elements = new List<object>();
        try
        {
            var found = Com.Call(root, "getElementsByTagName", tag);
            var count = Com.Length(found);
            for (var i = 0; i < count; i++)
            {
                var element = Com.Item(found, i);
                if (element != null)
                    elements.Add(element);
            }
        }
        catch { }
        return elements;
    }

    public static List<object> ClickableElements(object doc)
    {
        var elements = new List<object>();
        try
        {
            foreach (var tag in new[] { "button", "input", "a" })
            {
                foreach (var element in Tags(doc, tag))
                {
                    if (tag != "input" || " button submit reset image checkbox radio ".Contains(" " + Com.Str(element, "type").ToLowerInvariant() + " "))
                        elements.Add(element);
                }
            }
        }
        catch { }
        return elements;
    }

    /// <summary>Pola do wypełniania: skanowanie pokazuje je obok przycisków, a WEBSET szuka w nich po id albo name.</summary>
    public static List<object> FormElements(object doc)
    {
        var elements = new List<object>();
        try
        {
            foreach (var tag in new[] { "select", "input", "textarea" })
            {
                foreach (var element in Tags(doc, tag))
                {
                    if (tag != "input" || " text password ".Contains(" " + Com.Str(element, "type").ToLowerInvariant() + " "))
                        elements.Add(element);
                }
            }
        }
        catch { }
        return elements;
    }

    public static List<object> AllElements(object doc)
    {
        var elements = ClickableElements(doc);
        elements.AddRange(FormElements(doc));
        return elements;
    }

    // --- Kliknięcia skryptem strony ---

    /// <summary>
    /// Skrypt strony przez setTimeout, żeby nie czekać na okno modalne, które otworzy przycisk. Element wskazuje
    /// document.all[sourceIndex] (AutoHotkey dopisywał go do okna strony, czego C# nie zrobi); bez sourceIndex id.
    /// </summary>
    static void RunLater(object doc, object element, string script)
    {
        string reference;
        var index = Com.Str(element, "sourceIndex");
        if (index != "" && int.TryParse(index, out _))
            reference = "document.all[" + index + "]";
        else
        {
            var id = Com.Str(element, "id");
            if (id == "")
            {
                id = "__macroTarget" + (++markCounter);
                Com.Set(element, "id", id);
            }
            reference = "document.getElementById('" + id.Replace("'", "\\'") + "')";
        }
        Timeout(doc, script.Replace("@EL", reference));
    }

    static void Timeout(object doc, string script)
    {
        var window = Com.Get(doc, "parentWindow");
        Com.Call(window, "setTimeout", script, 0, "JScript");
    }

    /// <summary>Mercalys: click() pokazałby wynik funkcji z href jako stronę ("false"), więc href javascript: idzie przez setTimeout.</summary>
    public static void ClickWithoutWaiting(object doc, object element)
    {
        if (element is UiNode node)
        {
            node.Click();
            return;
        }
        try
        {
            var href = Com.Str(element, "href");
            if (href.StartsWith("javascript:", StringComparison.OrdinalIgnoreCase))
            {
                // canSubmit sprawdza onclick przycisku.
                Timeout(doc, "if (typeof canSubmit == 'undefined' || canSubmit) { " + href.Substring(11) + " }");
                return;
            }
            RunLater(doc, element, "@EL.click()");
        }
        catch
        {
            Com.Call(element, "click");
        }
    }

    public static void FireChange(object doc, object element)
    {
        // Wpis przez dostępność sam zgłasza stronie zmianę pola.
        if (element is not UiNode)
            RunLater(doc, element, "@EL.fireEvent('onchange')");
    }

    /// <summary>
    /// Mercalys: klik zaznacza wiersz (setSelectedLigne), dwuklik to __doPostBack z atrybutu ondblclick wiersza.
    /// Kod z atrybutu uruchamiamy wprost; bez niego zdarzenie idzie do pierwszej komórki i wypływa do wiersza.
    /// </summary>
    public static void DoubleClickRow(object doc, object row)
    {
        if (row is UiNode node)
        {
            node.DoubleClick();
            return;
        }
        var dbl = "";
        var match = Regex.Match(Com.Str(row, "outerHTML"), "ondblclick=\"([^\"]+)\"", RegexOptions.IgnoreCase);
        if (match.Success)
            dbl = match.Groups[1].Value.Replace("&quot;", "\"").Replace("&#39;", "'").Replace("&amp;", "&");
        RunLater(doc, row, "var t = @EL; t.click(); " + (dbl != "" ? dbl : "t.cells[0].fireEvent('ondblclick');"));
    }

    /// <summary>Czy kursor stoi w polu (aktywny element strony to ono).</summary>
    public static bool HasFocus(object doc, object element)
    {
        try
        {
            var active = Com.Get(doc, "activeElement");
            var id = Com.Str(element, "id");
            return id != "" ? Ahk.Eq(Com.Str(active, "id"), id) : Ahk.Eq(Com.Str(active, "uniqueID"), Com.Str(element, "uniqueID"));
        }
        catch
        {
            return false;
        }
    }

    // --- Siatki i wiersze ---

    /// <summary>
    /// Wiersze danych siatki z numerami z setSelectedLigne; pusto, gdy strona jeszcze się ładuje.
    /// Siatka "*" = każda siatka strony (gdy jej nazwy nie znamy); wiersz niesie wtedy nazwę swojej siatki.
    /// </summary>
    public static List<GridRow> GridRows(object doc, string grid)
    {
        var rows = new List<GridRow>();
        if (doc is UiNode page)
        {
            if (!PageLoaded(doc))
                return rows;
            // Numeru wiersza z setSelectedLigne dostępność nie podaje: zamiast niego numer elementu (zaznaczenie: RowSelected).
            foreach (var node in page.All)
            {
                if (node.IsGridRow && (grid == "*" || Ahk.Eq(node.GridName, grid)))
                    rows.Add(new GridRow(node, node.Key, node.GridName));
            }
            return rows;
        }
        try
        {
            if (!PageLoaded(doc) || (grid != "*" && ById(doc, grid + "_hiddenFocus") == null))
                return rows;
            var name = grid == "*" ? "[^']+" : Regex.Escape(grid);
            var pattern = new Regex(@"setSelectedLigne\('(" + name + @")',[^,]+,(\d+),");
            foreach (var row in Tags(doc, "tr"))
            {
                // Wiersz z tabelą w środku (ramka listy, np. Lista Cadencier) ma w HTML kliknięcia swoich wierszy, ale sam nim nie jest.
                if (Tags(row, "tr").Count > 0)
                    continue;
                var match = pattern.Match(Com.Str(row, "outerHTML"));
                if (match.Success)
                    rows.Add(new GridRow(row, match.Groups[2].Value, match.Groups[1].Value));
            }
        }
        catch { }
        return rows;
    }

    /// <summary>Czy strona ma siatkę (także pustą): jej ukryte pole fokusu albo tabela o tym id.</summary>
    public static bool GridPresent(object doc, string grid)
    {
        if (grid == "*")
            return false;
        try
        {
            if (!PageLoaded(doc))
                return false;
            return ById(doc, grid + "_hiddenFocus") != null || ById(doc, grid) != null;
        }
        catch { return false; }
    }

    public static List<object> Cells(object row)
    {
        var cells = new List<object>();
        try
        {
            var found = Com.Get(row, "cells");
            var count = Com.Length(found);
            for (var i = 0; i < count; i++)
            {
                var cell = Com.Item(found, i);
                if (cell != null)
                    cells.Add(cell);
            }
        }
        catch { }
        return cells;
    }

    public static int CellCount(object row) => Com.Length(Com.TryGet(row, "cells"));

    /// <summary>Tekst komórki bez spacji i &amp;nbsp;; komórki spoza wiersza to "?", żeby krótszy wiersz nie został wybrany.</summary>
    public static string CellText(object row, int column)
    {
        try
        {
            var cells = Com.Get(row, "cells");
            if (column >= 0 && column < Com.Length(cells))
                return Ahk.Trim(Com.Str(Com.Item(cells, column), "innerText").Replace(Nbsp, ' '));
        }
        catch { }
        return "?";
    }

    /// <summary>
    /// Tekst całego wiersza z pojedynczymi spacjami. Komórki rozdziela spacja: innerText wiersza w IE skleja je
    /// („… 52817” + „19/11/2026” = „5281719/11/2026”), a liczba musi stać osobno.
    /// </summary>
    public static string RowText(object row)
    {
        var text = new StringBuilder();
        foreach (var cell in Cells(row))
            text.Append(' ').Append(Com.Str(cell, "innerText"));
        var result = text.Length > 0 ? text.ToString() : Com.Str(row, "innerText");
        return Regex.Replace(result.Replace(Nbsp, ' '), @"\s+", " ").Trim();
    }

    /// <summary>
    /// Tekst wiersza razem z jego stanem, którego nie ma w samym tekście: zaznaczone pole wyboru dopisuje „[zaznaczone]”,
    /// a obrazki i przyciski swój opis (alt, title), bo Mercalys pokazuje zaznaczenie wiersza także ikoną.
    /// </summary>
    public static string RowStateText(object row)
    {
        var text = RowText(row);
        var extra = new StringBuilder();
        try
        {
            foreach (var item in Tags(row, "input"))
            {
                var kind = Com.Str(item, "type").ToLowerInvariant();
                if ((kind == "checkbox" || kind == "radio") && Com.Truthy(item, "checked"))
                    extra.Append(" [zaznaczone]");
                foreach (var name in new[] { "alt", "title" })
                {
                    var value = Ahk.Trim(Com.Str(item, name));
                    if (value != "")
                        extra.Append(' ').Append(value);
                }
            }
            foreach (var item in Tags(row, "img"))
            {
                foreach (var name in new[] { "alt", "title" })
                {
                    var value = Ahk.Trim(Com.Str(item, name));
                    if (value != "")
                        extra.Append(' ').Append(value);
                }
            }
        }
        catch { }
        return (text + extra).Trim();
    }

    /// <summary>
    /// Wiersz siatki, w którym stoi element. Przycisk Mercalys (ImgButton) ma własną tabelkę, więc szukamy &lt;tr&gt;,
    /// którego tabela ma id siatki albo który ma kliknięcie wiersza siatki (setSelectedLigne); bez takiego najbliższy &lt;tr&gt;.
    /// </summary>
    public static object? GridRowOf(object element, string grid)
    {
        object? nearest = null;
        object? node = element;
        for (var i = 0; i < 20; i++)
        {
            try { node = Com.Get(node, "parentNode"); }
            catch { break; }
            if (!Com.IsObject(node) || Com.Str(node, "tagName") == "")
                break;
            if (!Ahk.Eq(Com.Str(node, "tagName"), "TR"))
                continue;
            nearest ??= node;
            var table = Com.TryGet(node, "parentNode");
            if (Ahk.Eq(Com.Str(table, "tagName"), "TBODY"))
                table = Com.TryGet(table, "parentNode");
            if (Ahk.Eq(Com.Str(table, "id"), grid))
                return node;
            // Idziemy w górę, więc pierwszy <tr> z kliknięciem wiersza to wiersz siatki, a nie ramka całej listy.
            if (Ahk.Has(Com.Str(node, "outerHTML"), "setSelectedLigne('" + grid + "'"))
                return node;
        }
        return nearest;
    }

    /// <summary>Tekst wiersza tabeli, w którym stoi element.</summary>
    public static string RowTextOf(object element)
    {
        try
        {
            object? node = element;
            for (var i = 0; i < 10; i++)
            {
                node = Com.Get(node, "parentNode");
                if (Ahk.Eq(Com.Str(node, "tagName"), "TR"))
                    return Com.Str(node, "innerText");
            }
        }
        catch { }
        return "";
    }

    /// <summary>Wiersze tabel bez wierszy w środku, z co najmniej czterema komórkami.</summary>
    public static List<object> LeafRows(object doc)
    {
        var rows = new List<object>();
        try
        {
            foreach (var row in Tags(doc, "tr"))
            {
                if (Tags(row, "tr").Count == 0 && CellCount(row) >= 4 && IsShown(row))
                    rows.Add(row);
            }
        }
        catch { }
        return rows;
    }

    /// <summary>
    /// Cała widoczna treść nieznanej strony: wiersze tabel (komórki oddzielone kreską), tekst spoza tabel i wypełnione
    /// pola tekstowe (innerText ich nie ma).
    /// </summary>
    public static List<string> PageLines(object doc)
    {
        static string Clean(string text) => Regex.Replace(text.Replace(Nbsp, ' '), @"\s+", " ").Trim();
        static string Glued(string text) => Regex.Replace(text.Replace(Nbsp, ' '), @"\s+", "");

        var lines = new List<string>();
        var seen = new StringBuilder();
        foreach (var row in Tags(doc, "tr"))
        {
            if (Tags(row, "tr").Count > 0 || !IsShown(row))
                continue;
            var cells = Cells(row).ConvertAll(cell => Clean(Com.Str(cell, "innerText"))).FindAll(cell => cell != "");
            if (cells.Count == 0)
                continue;
            lines.Add(string.Join(" ¦ ", cells));
            seen.Append(Glued(string.Concat(cells))).Append('\n');
        }
        var known = seen.ToString();
        foreach (var line in BodyText(doc).Split('\n'))
        {
            // Wiersz tabeli w tekście strony ma komórki sklejone, więc porównanie bez odstępów.
            if (Glued(line) != "" && !known.Contains(Glued(line)))
                lines.Add(Clean(line));
        }
        foreach (var field in Tags(doc, "input"))
        {
            var value = Clean(Com.Str(field, "value"));
            if (value != "" && Ahk.Eq(Com.Str(field, "type"), "text") && IsShown(field))
                lines.Add(Com.Str(field, "id") + ": " + value);
        }
        return lines;
    }

    /// <summary>Początek listy do opisu błędu (komórki oddzielone kreską), żeby było widać budowę nieznanej tabeli.</summary>
    public static string DescribeLeafRows(object doc)
    {
        var output = new StringBuilder();
        var count = 0;
        foreach (var row in LeafRows(doc))
        {
            if (++count > 4)
                break;
            var text = new StringBuilder();
            var first = true;
            foreach (var cell in Cells(row))
            {
                if (!first)
                    text.Append(" ¦ ");
                first = false;
                text.Append(Regex.Replace(Com.Str(cell, "innerText").Replace(Nbsp, ' '), @"\s+", " ").Trim());
            }
            output.Append('\n').Append(Ahk.Left(text.ToString(), 300));
        }
        return output.Length == 0 ? "" : "\nWiersze:" + output;
    }

    // --- Znacznik strony (wykrywanie przeładowania) ---

    public static bool Mark(object doc)
    {
        try
        {
            Com.Call(Com.Get(doc, "body"), "setAttribute", "macroMark", "1");
            return true;
        }
        catch { return false; }
    }

    /// <summary>Czy strona ma jeszcze znacznik; po przeładowaniu nowej strony go nie ma.</summary>
    public static bool HasMark(object doc)
    {
        var value = Com.Call(Com.Get(doc, "body"), "getAttribute", "macroMark");
        return Com.Text(value) != "";
    }

    // --- Skanowanie (Alt+R) ---

    /// <summary>Raport skanu okna: widoczne przyciski, pola i wiersze siatek każdej strony.</summary>
    public static string ScanWindow(IntPtr hwnd, string version)
    {
        var report = new StringBuilder();
        report.Append("Odtwarzacz w wersji ").Append(version).Append("\nOkno: ").Append(Win.Title(hwnd))
            .Append("\nKlasa: ").Append(Win.ClassName(hwnd)).Append("\nProgram: ").Append(Win.ProcessName(hwnd)).Append('\n');
        var docs = Documents(hwnd);
        foreach (var dialog in UiDialog.Open(hwnd))
            docs.AddRange(Documents(dialog));
        if (docs.Count == 0)
            report.Append("\nNie znaleziono strony HTML w tym oknie.").Append(Inspect.Describe(hwnd));
        foreach (var doc in docs)
        {
            var visible = new StringBuilder();
            foreach (var element in ClickableElements(doc))
            {
                if (IsShown(element))
                    visible.Append(DescribeElement(element)).Append('\n');
            }
            foreach (var element in FormElements(doc))
            {
                if (IsShown(element))
                    visible.Append(DescribeField(element)).Append('\n');
            }
            visible.Append(DescribeGridRows(doc));
            if (visible.Length > 0)
                report.Append("\nStrona: ").Append(Url(doc)).Append('\n').Append(visible);
            if (doc is UiNode page)
                report.Append(visible.Length > 0 ? "" : "\nStrona: " + Url(doc) + "\n").Append(page.DialogKey != "" ? "(okienko komunikatu)\n" : "")
                    .Append("Budowa:\n").Append(page.Outline(1500));
        }
        return report.ToString();
    }

    /// <summary>
    /// Tekst widocznych wierszy tabel z przyciskami w wierszu (`&lt;siatka&gt;__ctlN_…`), żeby było widać, po czym
    /// makro ma szukać wiersza, bo same przyciski tego nie mówią.
    /// </summary>
    static string DescribeGridRows(object doc)
    {
        var output = new StringBuilder();
        var seen = new HashSet<string>();
        try
        {
            foreach (var element in Tags(doc, "input"))
            {
                var id = Com.Str(element, "id");
                var match = Regex.Match(id, @"^(.+?)__ctl(\d+)_");
                if (!match.Success || !IsShown(element))
                    continue;
                var key = match.Groups[1].Value + "#" + match.Groups[2].Value;
                if (!seen.Add(key))
                    continue;
                var row = GridRowOf(element, match.Groups[1].Value);
                if (row != null)
                    output.Append("wiersz | siatka=").Append(match.Groups[1].Value).Append(" | ctl").Append(match.Groups[2].Value)
                        .Append(" | tekst=").Append(RowStateText(row)).Append('\n');
            }
        }
        catch { }
        return output.ToString();
    }

    public static string DescribeField(object element)
    {
        var line = Com.Str(element, "tagName").ToLowerInvariant() + " " + Com.Str(element, "type") + " | id=" + Com.Str(element, "id")
            + " | name=" + Com.Str(element, "name") + " | value=" + Com.Str(element, "value");
        if (int.TryParse(Com.Str(element, "maxLength"), NumberStyles.Integer, CultureInfo.InvariantCulture, out var max) && max < 100000)
            line += " | max=" + max;
        if (IsLocked(element))
            line += " | zablokowane";
        try
        {
            var options = Com.Get(element, "options");
            var count = Com.Length(options);
            if (options != null)
            {
                var list = new StringBuilder(" | pozycje=");
                for (var i = 0; i < count; i++)
                {
                    var option = Com.Item(options, i);
                    list.Append(Com.Str(option, "value")).Append('=').Append(Com.Str(option, "text")).Append("; ");
                }
                line += list;
            }
        }
        catch { }
        return line;
    }

    /// <summary>Linia raportu skanowania. Przyciski Mercalys to ikony bez tekstu, więc opis bywa tylko w title albo w obrazku.</summary>
    static string DescribeElement(object element)
    {
        var line = Com.Str(element, "tagName").ToLowerInvariant() + " " + Com.Str(element, "type") + " | id=" + Com.Str(element, "id")
            + " | name=" + Com.Str(element, "name") + " | value=" + Com.Str(element, "value")
            + " | tekst=" + Com.Str(element, "innerText").Trim() + " | opis=" + Caption(element);
        if (" checkbox radio ".Contains(" " + Com.Str(element, "type").ToLowerInvariant() + " "))
            line += " | zaznaczone=" + (Com.Truthy(element, "checked") ? "tak" : "nie");
        return line;
    }

    static string Caption(object element)
    {
        var caption = Com.Str(element, "title");
        if (caption != "")
            return caption;
        var images = Tags(element, "img");
        if (images.Count > 0)
        {
            caption = Com.Str(images[0], "alt");
            return caption != "" ? caption : Com.Str(images[0], "title");
        }
        return "";
    }
}
