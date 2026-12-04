using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace Intermanage.AutoJob;

/// <summary>
/// WEBLABELS: oczekujące etykiety Mercalys (Artykuł → Etykietki → Oczekuje). Najpierw „WG ITM8”: każdy format z listy po
/// kolei, od najniższego; format z więcej niż limitem stron czeka, reszta idzie do druku (PDF zamykany, „Drukowanie
/// przebiegło prawidłowo?” Tak, a póki tabela po wydruku nie jest pusta, kolejny wydruk). Potem „WG NOMENKLATURY” tylko
/// dla formatów, które czekały: rejon od 0 do kolejnych końców (np. 10, 46, 99); za dużo stron = koniec zakresu w dół
/// (połowa albo podany procent), po udanym mniejszym zakresie znowu do pełnego końca. Rejon, którego nie da się już
/// podzielić, zostaje w raporcie do ręcznego wydruku. Tryb TEST niczego nie drukuje: wchodzi w format, czyta liczbę stron
/// i wraca, jakby format był wydrukowany.
/// </summary>
sealed partial class Player
{
    const string LabelsTab = "mnTp_ARTICLE";
    const string LabelsFolder = "mnTv_ARTICLE_Etiquettes";
    const string LabelsMenu = "mnTv_ARTICLE_ar-e059_EnAttente";
    const string LabelsByItm = "dtlBoites__ctl0_lkbBoite_LinkAviso";
    const string LabelsByNomenclature = "dtlBoites__ctl2_lkbBoite_LinkAviso";
    const string LabelsItmField = "txtZ1_ItmMin_TxtBox";
    const string LabelsNomenclatureEnd = "nclZ8_NomenclatureMax_LD1_TxtBox";
    const string LabelsNomenclatureStart = "nclZ7_NomenclatureMin_LD1_TxtBox";
    const string LabelsApprove = "btnB2_Valider_LnkBouton";
    const string LabelsDateFrom = "txdZ01_DateDebut_TxtBox";
    const string LabelsFormat = "lstZ05_Format_TxtBox";
    const string LabelsEnter = "btnB2_Saisir_LnkBouton";
    const string LabelsPrint = "btnB5_Imprimer_LnkBouton";
    const string LabelsBack = "btnB1_Retour_LnkBouton";
    const string LabelsPager = "pgrDetail_ddlGoTo";
    const string LabelsRemaining = "txtZ3_NbRestant_TxtBox";
    const string LabelsAnyDialog = "ahk_class Internet Explorer_TridentDlgFrame";
    const int LabelsPageMs = 60000;
    /** Kolejne wydruki z tabeli po wydruku: zabezpieczenie przed pętlą, gdy tabela się nie opróżnia. */
    const int LabelsMaxReprints = 5;
    /** Zakresy nomenklatury w jednym makrze (każdy to wejście w Oczekuje i wszystkie formaty). */
    const int LabelsMaxRanges = 30;
    const int LabelsTestRanges = 6;

    /// <summary>Koniec zakresu rejonów i o ile procent go zmniejszać, gdy któryś format ma za dużo stron.</summary>
    sealed class LabelsEnd
    {
        public int End;
        public int Cut = 50;
    }

    sealed class LabelsRun
    {
        public string Title = "", Dialog = "";
        public int MaxPages;
        public bool Print;
        public int PdfMs;
        public StringBuilder Report = new();
        public int Printed;
    }

    /// <summary>"" albo opis problemu; summary to raport dla podsumowania makra.</summary>
    string WebLabels(string title, string dialog, int maxPages, bool print, string ends, int pdfMs, out string summary)
    {
        var run = new LabelsRun { Title = title, Dialog = dialog, MaxPages = Math.Max(1, maxPages), Print = print, PdfMs = pdfMs };
        var problem = WebLabelsRun(run, ParseLabelEnds(ends));
        summary = (print ? "" : "TRYB TEST: nic nie zostało wydrukowane.\n") + run.Report
            + (print ? "Wydruki: " + run.Printed + "\n" : "");
        return problem;
    }

    static List<LabelsEnd> ParseLabelEnds(string text)
    {
        var list = new List<LabelsEnd>();
        foreach (var piece in text.Split(new[] { ',', ';', ' ' }, StringSplitOptions.RemoveEmptyEntries))
        {
            var parts = piece.Split(':');
            var end = new LabelsEnd { End = Math.Min(99, Math.Max(0, Ahk.Int(parts[0]))) };
            if (parts.Length > 1 && Ahk.Int(parts[1]) is var cut && cut > 0 && cut < 100)
                end.Cut = cut;
            if (list.Count == 0 || end.End > list[list.Count - 1].End)
                list.Add(end);
        }
        if (list.Count == 0)
            list.Add(new LabelsEnd { End = 99 });
        return list;
    }

    string WebLabelsRun(LabelsRun run, List<LabelsEnd> ends)
    {
        // 1. Wszystkie formaty po ITM8: małe do druku, duże czekają na nomenklaturę.
        var problem = OpenLabelsBox(run, LabelsByItm, LabelsItmField, out var empty);
        if (problem != "")
            return problem;
        if (empty)
        {
            run.Report.Append("Brak oczekujących etykiet.\n");
            return "";
        }
        problem = LabelFormats(run, null, "WG ITM8", out var big);
        if (problem != "" || big.Count == 0)
            return problem;
        run.Report.Append("Formaty z ponad ").Append(run.MaxPages).Append(" stronami: ").Append(string.Join(", ", big))
            .Append(" — dalej po nomenklaturze\n");

        // 2. Duże formaty po nomenklaturze: rejon 0..koniec, za dużo stron = mniejszy zakres, potem znowu pełny koniec.
        var left = new SortedSet<int>(big);
        var done = -1; // rejony 0..done są wydrukowane we wszystkich formatach z left
        var ranges = 0;
        var maxRanges = run.Print ? LabelsMaxRanges : LabelsTestRanges;
        foreach (var target in ends)
        {
            while (done < target.End && left.Count > 0)
            {
                var end = target.End;
                while (true)
                {
                    if (++ranges > maxRanges)
                    {
                        run.Report.Append(run.Print ? "Za dużo zakresów nomenklatury w jednym makrze, reszta przy następnym.\n"
                            : "Test kończy się po " + maxRanges + " zakresach nomenklatury.\n");
                        return "";
                    }
                    problem = OpenLabelsBox(run, LabelsByNomenclature, LabelsNomenclatureEnd, out empty, end);
                    if (problem != "")
                        return problem;
                    var tooBig = new SortedSet<int>();
                    if (!empty)
                    {
                        problem = LabelFormats(run, left, "rejony 0-" + end, out tooBig);
                        if (problem != "")
                            return problem;
                    }
                    else
                        run.Report.Append("Rejony 0-").Append(end).Append(": brak etykiet\n");
                    if (tooBig.Count == 0)
                    {
                        done = end;
                        break;
                    }
                    var next = ShrinkLabelEnd(end, done, target.Cut);
                    if (next < 0)
                    {
                        // Jeden rejon ma za dużo stron: tego formatu nie da się podzielić rejonami.
                        foreach (var format in tooBig)
                            left.Remove(format);
                        run.Report.Append("ZOSTAJE DO RĘCZNEGO WYDRUKU: format ").Append(string.Join(", ", tooBig))
                            .Append(", rejon ").Append(end).Append(" ma ponad ").Append(run.MaxPages).Append(" stron\n");
                        done = end;
                        break;
                    }
                    end = next;
                }
            }
        }
        if (left.Count > 0 && done < 99)
            run.Report.Append("Rejony powyżej ").Append(done).Append(" nie były sprawdzane (ostatni koniec zakresu w makrze).\n");
        return "";
    }

    /// <summary>
    /// Mniejszy koniec zakresu nad już wydrukowanymi rejonami (0..done): połowa (10 → 5 → 3) albo o podany procent
    /// (99 → 74 przy 25). -1, gdy zostaje jeden rejon i nie ma czego dzielić.
    /// </summary>
    internal static int ShrinkLabelEnd(int end, int done, int cut)
    {
        var low = Math.Max(done, 0);
        var keep = (end - low) * (100 - cut) / 100.0;
        var next = low + (int)(cut == 50 ? Math.Ceiling(keep) : Math.Floor(keep));
        if (next >= end)
            next = end - 1;
        return next > done ? next : -1;
    }

    /// <summary>
    /// Oczekuje z menu, pole wyboru (ITM8 albo nomenklatura), Zatwierdź i ekran daty z formatem. Przy nomenklaturze rejon
    /// od 0 do end (rodziny i podrodziny bez zmian). empty = Mercalys pokazał komunikat zamiast ekranu daty.
    /// </summary>
    string OpenLabelsBox(LabelsRun run, string box, string field, out bool empty, int end = -1)
    {
        empty = false;
        var problem = WebEnsure(run.Title, LabelsFolder, LabelsTab);
        if (problem == "")
            problem = WebOpen(run.Title, LabelsFolder, LabelsMenu, box);
        if (problem != "")
            return problem;
        // Ekran wyboru mógł już być otwarty: klik w menu go przeładowuje, a przycisk ze starej strony by przepadł.
        Pause(1500);
        problem = WebClick(run.Title, box, 10000);
        if (problem == "")
            problem = WebWait(run.Title, field, "", LabelsPageMs);
        if (problem == "")
            problem = WebWait(run.Title, LabelsApprove, "", 10000);
        if (problem != "")
            return problem;
        if (end >= 0)
        {
            Pause(500);
            problem = LabelsField(run.Title, LabelsNomenclatureStart, "0");
            if (problem == "")
                problem = LabelsField(run.Title, field, end.ToString(CultureInfo.InvariantCulture));
            if (problem != "")
                return problem;
        }
        problem = WebClick(run.Title, LabelsApprove, 10000);
        if (problem != "")
            return problem;
        problem = LabelsScreen(run, LabelsEnter, LabelsDateFrom, out var alert);
        if (alert != "")
        {
            empty = true;
            run.Report.Append("Komunikat Mercalys: ").Append(alert).Append('\n');
            return "";
        }
        return problem;
    }

    /// <summary>Pole własne Mercalys: zaznaczenie, wartość i Tab, potem sprawdzenie (Mercalys formatuje po wyjściu z pola).</summary>
    string LabelsField(string title, string field, string value)
    {
        if (WebValue(title, field, "^0*" + Regex.Escape(value.TrimStart('0') == "" ? "0" : value.TrimStart('0')) + "$", 0, out _) == "")
            return "";
        var problem = WebKey(title, field, "^a" + value + "{Tab}", 10000);
        if (problem != "")
            return problem;
        Pause(1000);
        var digits = value.TrimStart('0');
        return WebValue(title, field, "^0*" + Regex.Escape(digits == "" ? "0" : digits) + "$", 10000, out _);
    }

    /// <summary>
    /// Czeka na ekran z dwoma elementami albo na komunikat Mercalys (BoiteAlerte, zamykany i zwracany w alert).
    /// </summary>
    string LabelsScreen(LabelsRun run, string first, string second, out string alert, int timeoutMs = LabelsPageMs)
    {
        alert = "";
        var deadline = Tick + timeoutMs;
        while (true)
        {
            if (CloseAlert(LabelsAnyDialog, "BoiteAlerte", "Fermer", out var shown) == "DIALOG")
            {
                alert = shown == "" ? "(bez treści)" : shown;
                return "";
            }
            if (WebWait(run.Title, first, "", 0) == "" && (second == "" || WebWait(run.Title, second, "", 0) == ""))
                return "";
            if (Tick >= deadline)
                return "Nie pojawił się ekran z \"" + first + "\"" + (second != "" ? " i \"" + second + "\"" : "") + ".";
            Pause(200);
        }
    }

    /// <summary>
    /// Ekran daty: każdy format z listy (tylko z only, gdy podane) po kolei od najniższego. Format z więcej niż limitem
    /// stron trafia do big i zostaje; inne idą do druku (w teście tylko liczba stron). Kończy się, gdy na liście nie ma
    /// formatu, którego ten przebieg jeszcze nie obsłużył.
    /// </summary>
    string LabelFormats(LabelsRun run, SortedSet<int>? only, string name, out SortedSet<int> big)
    {
        big = new SortedSet<int>();
        var handled = new HashSet<int>();
        var line = new StringBuilder();
        while (true)
        {
            var problem = LabelsScreen(run, LabelsEnter, LabelsDateFrom, out var alert);
            if (problem != "")
                return problem;
            if (alert != "")
            {
                line.Append(" komunikat: ").Append(alert);
                break;
            }
            problem = LabelFormatOptions(run.Title, out var options, out var how);
            if (problem != "")
                return problem;
            problem = FixLabelsDate(run, line, options.Count == 0, out var changed);
            if (problem == "NONE")
                break;
            if (problem != "")
                return problem;
            // Inna data może zmienić listę formatów.
            if (changed && (problem = LabelFormatOptions(run.Title, out options, out how)) != "")
                return problem;
            if (handled.Count == 0 && !run.Print)
                line.Append(" formaty na liście (").Append(how).Append("): ").Append(options.Count == 0 ? "brak" : string.Join(", ", options)).Append(';');
            var next = options.Where(code => !handled.Contains(code) && (only == null || only.Contains(code))).OrderBy(code => code).ToList();
            if (next.Count == 0)
                break;
            var format = next[0];
            handled.Add(format);
            problem = ChooseLabelFormat(run, format);
            if (problem != "")
                return problem;
            problem = LabelsScreen(run, LabelsPrint, "", out alert);
            if (problem != "")
                return problem;
            if (alert != "")
            {
                line.Append(" format ").Append(format).Append(": komunikat ").Append(alert).Append(';');
                continue;
            }
            Pause(500);
            var pages = LabelPages(run.Title);
            line.Append(" format ").Append(format).Append(": ").Append(pages).Append(pages == 1 ? " strona" : " stron");
            if (pages > run.MaxPages || !run.Print)
            {
                if (pages > run.MaxPages)
                {
                    big.Add(format);
                    line.Append(" (za dużo, czeka)");
                }
                else
                    line.Append(" (test: bez wydruku, wiersze: ").Append(LabelRowCount(run.Title)).Append(')');
                line.Append(';');
                problem = LabelsBackToDates(run);
                if (problem != "")
                    return problem;
                continue;
            }
            problem = PrintLabels(run, out var prints);
            line.Append(" (wydruki: ").Append(prints).Append(");");
            if (problem != "")
            {
                run.Report.Append(name).Append(':').Append(line).Append('\n');
                return problem;
            }
        }
        run.Report.Append(name).Append(':').Append(line.Length == 0 ? " nic" : line.ToString()).Append('\n');
        return "";
    }

    /// <summary>Lista etykiet: Drukuj, Zatwierdź, PDF, „Drukowanie przebiegło prawidłowo?” Tak; póki tabela nie jest pusta, jeszcze raz.</summary>
    string PrintLabels(LabelsRun run, out int prints)
    {
        prints = 0;
        for (var round = 0; round <= LabelsMaxReprints; round++)
        {
            if (round > 0)
            {
                // Lista po wydruku (ar-e061): pusta = koniec tego formatu.
                Pause(1000);
                if (LabelRowCount(run.Title) == 0)
                    break;
            }
            var pdfs = PdfSnapshot();
            var problem = WebClick(run.Title, LabelsPrint, 10000);
            if (problem != "")
                return problem;
            // Zwykle ekran liczby etykiet z Zatwierdź; bez niego od razu PDF albo komunikat.
            problem = LabelsScreen(run, LabelsRemaining, LabelsApprove, out var alert, 30000);
            if (alert != "")
            {
                run.Report.Append("Komunikat Mercalys przy wydruku: ").Append(alert).Append('\n');
                break;
            }
            if (problem == "")
            {
                problem = WebClick(run.Title, LabelsApprove, 10000);
                if (problem != "")
                    return problem;
            }
            problem = PdfCloseNew(run.PdfMs, pdfs);
            if (problem != "")
                return problem;
            problem = ConfirmDialog(run.Dialog, "Drukowanie", "Oui", 120000);
            if (problem != "")
                return problem;
            prints++;
            run.Printed++;
            problem = WebWait(run.Title, LabelsPrint, "", LabelsPageMs);
            if (problem != "")
                return problem;
            if (round == LabelsMaxReprints)
                run.Report.Append("Tabela po ").Append(prints).Append(" wydrukach dalej nie jest pusta, reszta przy następnym makrze.\n");
        }
        return LabelsBackToDates(run);
    }

    string LabelsBackToDates(LabelsRun run)
    {
        var problem = WebClick(run.Title, LabelsBack, 10000);
        if (problem != "")
            return problem;
        problem = LabelsScreen(run, LabelsEnter, LabelsDateFrom, out var alert);
        return alert != "" ? "" : problem;
    }

    /// <summary>Liczba stron listy: ostatnia pozycja listy stron; bez niej jedna strona.</summary>
    int LabelPages(string title)
    {
        var last = PagerState(title, LabelsPager).Last;
        return int.TryParse(last, NumberStyles.Integer, CultureInfo.InvariantCulture, out var pages) && pages > 0 ? pages : 1;
    }

    /// <summary>Wiersze z artykułami na liście (siatka Mercalys albo wiersz tabeli z kodem z co najmniej 6 cyfr).</summary>
    static int LabelRowCount(string title)
    {
        var count = 0;
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                if (!Html.PageLoaded(doc) || Html.ById(doc, LabelsPrint) == null)
                    continue;
                var rows = Html.GridRows(doc, "*").Count;
                if (rows == 0)
                    rows = Html.LeafRows(doc).Count(row => Regex.IsMatch(Html.RowText(row), @"\d{6,}"));
                count += rows;
            }
        }
        return count;
    }

    /// <summary>
    /// „Data wydruku od” musi równać się dacie „Etykiety w oczekiwaniu od” (po wydruku wszystkiego z tej daty Mercalys
    /// przestawia ją na dziś, więc sprawdzamy przy każdym powrocie).
    /// </summary>
    string FixLabelsDate(LabelsRun run, StringBuilder line, bool emptyList, out bool changed)
    {
        changed = false;
        var waiting = LabelsWaitingDate(run.Title, out var page);
        if (waiting == "")
        {
            // Bez daty i bez formatów: nic nie czeka. Bez daty przy formatach nie wiemy, od kiedy drukować.
            if (emptyList)
                return "NONE";
            App.SetClipboard(page);
            return "Nie znalazłem daty „Etykiety w oczekiwaniu od” na ekranie (treść strony skopiowana do Schowka):\n" + Ahk.Left(page, 800);
        }
        if (!run.Print && line.Length == 0)
            line.Append(" etykiety w oczekiwaniu od ").Append(waiting).Append(';');
        if (WebValue(run.Title, LabelsDateFrom, "^" + Regex.Escape(waiting) + "$", 0, out var current) == "")
            return "";
        WebValue(run.Title, LabelsDateFrom, ".*", 0, out current);
        var problem = WebKey(run.Title, LabelsDateFrom, "^a" + waiting + "{Tab}", 10000);
        if (problem != "")
            return problem;
        Pause(1500);
        problem = WebValue(run.Title, LabelsDateFrom, "^" + Regex.Escape(waiting) + "$", 10000, out _);
        if (problem != "")
            return problem;
        line.Append(" data wydruku od ").Append(current == "" ? "(pusta)" : current).Append(" → ").Append(waiting).Append(';');
        changed = true;
        return "";
    }

    /// <summary>Data z napisu „Etykiety w oczekiwaniu od” (tekst strony albo pole tylko do odczytu); "" gdy jej nie ma.</summary>
    static string LabelsWaitingDate(string title, out string page)
    {
        page = "";
        var date = new Regex(@"\d{2}/\d{2}/\d{4}");
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                if (!Html.PageLoaded(doc) || Html.ById(doc, LabelsDateFrom) == null)
                    continue;
                var text = "";
                try { text = Html.BodyText(doc); } catch { }
                page = text;
                var found = Regex.Match(text, @"oczekiw[^\d]{0,80}?(\d{2}/\d{2}/\d{4})", RegexOptions.IgnoreCase);
                if (found.Success)
                    return found.Groups[1].Value;
                // Pole z datą obok dat wydruku (np. tylko do odczytu): po id z „Attente” albo jedyne inne pole z datą.
                var others = new List<(string Id, string Value)>();
                foreach (var input in Html.Tags(doc, "input"))
                {
                    var id = Com.Str(input, "id");
                    var value = Com.Str(input, "value").Trim();
                    if (date.IsMatch(value) && !Ahk.Has(id, "DateDebut") && !Ahk.Has(id, "DateFin"))
                        others.Add((id, date.Match(value).Value));
                }
                var attente = others.FirstOrDefault(item => Ahk.Has(item.Id, "Attente"));
                if (attente.Value != null)
                    return attente.Value;
                if (others.Count == 1)
                    return others[0].Value;
                page = text + "\n\nPola z datą: " + string.Join(", ", others.Select(item => item.Id + "=" + item.Value));
            }
        }
        return "";
    }

    /// <summary>
    /// Kody formatów z listy Format: pole lstZ05_Format_TxtBox działa jak Kryterium w Zakupie, a pozycje są w liście
    /// (select) przy nim (id zaczyna się jak pole albo lista w rodzicach pola). Pusta lista = nic już nie czeka na wydruk.
    /// Bez listy błąd z HTML-em pola w Schowku. how: id listy (do raportu testu).
    /// </summary>
    string LabelFormatOptions(string title, out List<int> codes, out string how)
    {
        codes = new List<int>();
        how = "";
        var prefix = LabelsFormat.Substring(0, LabelsFormat.Length - "_TxtBox".Length);
        var leading = new Regex(@"^\s*0*(\d{1,2})(?![\d/])");
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                var field = Html.ById(doc, LabelsFormat);
                if (field == null || !Html.PageLoaded(doc))
                    continue;
                var selects = new List<object>();
                foreach (var select in Html.Tags(doc, "select"))
                {
                    if (Com.Str(select, "id").StartsWith(prefix, StringComparison.OrdinalIgnoreCase)
                        || Com.Str(select, "name").StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
                        selects.Add(select);
                }
                object? node = field;
                for (var level = 0; level < 3 && selects.Count == 0; level++)
                {
                    node = Com.TryGet(node, "parentElement");
                    if (!Com.IsObject(node))
                        break;
                    selects.AddRange(Html.Tags(node!, "select"));
                }
                if (selects.Count == 0)
                {
                    var html = Ahk.Left(Com.Str(Com.TryGet(Com.TryGet(field, "parentElement"), "parentElement"), "outerHTML"), 4000);
                    App.SetClipboard("Odtwarzacz w wersji " + App.Version + "\n\n" + html);
                    return "Nie znalazłem listy (select) przy polu Format. HTML pola skopiowany do Schowka.";
                }
                var found = new SortedSet<int>();
                foreach (var select in selects)
                {
                    foreach (var option in Html.Tags(select, "option"))
                    {
                        var value = Com.Str(option, "value").Trim();
                        var match = leading.Match(value != "" ? value : Com.Str(option, "innerText"));
                        if (match.Success)
                            found.Add(Ahk.Int(match.Groups[1].Value));
                    }
                }
                // „0” to pole bez wybranego formatu, nie format do druku.
                found.Remove(0);
                codes = found.ToList();
                how = string.Join(", ", selects.Select(select => Com.Str(select, "id") != "" ? Com.Str(select, "id") : Com.Str(select, "name")));
                return "";
            }
        }
        return "Nie ma pola \"" + LabelsFormat + "\" w oknie \"" + title + "\".";
    }

    /// <summary>
    /// Format jak Kryterium w Zakupie: kod i Enter. Gdy Enter sam otwiera listę etykiet, Wpisz już nie trzeba;
    /// inaczej pole musi pokazać kod i dopiero wtedy Wpisz.
    /// </summary>
    string ChooseLabelFormat(LabelsRun run, int format)
    {
        var code = format.ToString(CultureInfo.InvariantCulture);
        var problem = WebKey(run.Title, LabelsFormat, "^a" + code + "{Enter}", 10000);
        if (problem != "")
            return problem;
        if (WebWait(run.Title, LabelsPrint, "", 3000) == "")
            return "";
        problem = WebValue(run.Title, LabelsFormat, "^0*" + code + "$", 10000, out _);
        return problem != "" ? problem : WebClick(run.Title, LabelsEnter, 10000);
    }
}
