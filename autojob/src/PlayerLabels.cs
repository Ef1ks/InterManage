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
/// przebiegło prawidłowo?” Tak, a gdy tabela po wydruku nie jest pusta, Powrót i ten sam format jeszcze raz). Potem „WG NOMENKLATURY” tylko
/// dla formatów, które czekały: rejon od 0 do kolejnych końców (np. 10, 46, 99); za dużo stron = koniec zakresu w dół
/// (połowa albo podany procent), po udanym mniejszym zakresie znowu do pełnego końca. Jeden rejon z za dużą liczbą stron
/// dzielimy tak samo rodzinami, a jedną rodzinę podrodzinami, zawsze na prawdziwych numerach z nomenklatury sklepu
/// (#NOMENKLATURA; rejon 1 ma rodziny 1-31 i 39: 1/99/99 → 1/16/99 → 1/8/99). Dopiero
/// podrodzina, której nie da się podzielić, zostaje w raporcie do ręcznego wydruku. Tryb TEST niczego nie drukuje: wchodzi w format, czyta liczbę stron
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
    const string LabelsNomenclatureFamilyEnd = "nclZ8_NomenclatureMax_LD2_TxtBox";
    const string LabelsNomenclatureSubfamilyEnd = "nclZ8_NomenclatureMax_LD3_TxtBox";
    const string LabelsNomenclatureStart = "nclZ7_NomenclatureMin_LD1_TxtBox";
    const string LabelsApprove = "btnB2_Valider_LnkBouton";
    const string LabelsDateFrom = "txdZ01_DateDebut_TxtBox";
    const string LabelsFormat = "lstZ05_Format_TxtBox";
    /** Nazwa formatu, którą Mercalys wpisuje, gdy znajdzie kod z pola Format (np. „28E PI”). */
    const string LabelsFormatName = "lstZ05_Format_Lib";
    /** Wczytanie ekranu etykiet (po kodzie formatu, Wpisz, Drukuj): rano w sklepie potrafi trwać grubo ponad minutę. */
    const int LabelsLoadMs = 300000;
    const string LabelsEmptyList = "lista Format pusta, nic więcej nie czeka";
    const string LabelsEnter = "btnB2_Saisir_LnkBouton";
    const string LabelsPrint = "btnB5_Imprimer_LnkBouton";
    const string LabelsBack = "btnB1_Retour_LnkBouton";
    const string LabelsPager = "pgrDetail_ddlGoTo";
    const string LabelsRemaining = "txtZ3_NbRestant_TxtBox";
    const string LabelsAnyDialog = "ahk_class Internet Explorer_TridentDlgFrame";
    const int LabelsPageMs = 60000;
    /** Operację przetwarza inny użytkownik: czekamy minutę i próbujemy ponownie, najwyżej tyle razy (decyzja użytkownika 4.12.2026). */
    const string MercalysLockText = "trakcie przetwarzania";
    const int MercalysLockWaitMs = 60000;
    const int MercalysLockRetries = 15;
    /** Ponowne wejścia w ten sam format, gdy tabela po wydruku nie jest pusta: zabezpieczenie przed pętlą. */
    const int LabelsMaxReprints = 5;
    /** Zakresy nomenklatury w jednym makrze (każdy to wejście w Oczekuje i wszystkie formaty). */
    const int LabelsMaxRanges = 60;
    const int LabelsTestRanges = 10;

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
        public int LockRetries = MercalysLockRetries;
        public string LastLock = "";
        /** Sprawdzone zakresy nomenklatury i czy skończył się ich limit na jedno makro. */
        public int Ranges;
        public bool RangesOver;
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

    /** W tym makrze odczytano już jakąś listę Format z okienka, więc otwieranie działa. */
    bool labelListRead;

    string WebLabelsRun(LabelsRun run, List<LabelsEnd> ends)
    {
        labelListRead = false;
        // 1. Wszystkie formaty po ITM8: małe do druku, duże czekają na nomenklaturę.
        var problem = OpenLabelsBox(run, LabelsByItm, LabelsItmField, out var empty);
        if (problem != "")
            return problem;
        if (empty)
        {
            run.Report.Append("Brak oczekujących etykiet.\n");
            return "";
        }
        problem = LabelFormats(run, (out bool none) => OpenLabelsBox(run, LabelsByItm, LabelsItmField, out none), null,
            "WG ITM8", out var big);
        if (problem != "" || big.Count == 0)
            return problem;
        run.Report.Append("Formaty z ponad ").Append(run.MaxPages).Append(" stronami: ").Append(string.Join(", ", big))
            .Append(" — dalej po nomenklaturze\n");

        // 2. Duże formaty po nomenklaturze: rejon 0..koniec, za dużo stron = mniejszy zakres, potem znowu pełny koniec.
        var left = new SortedSet<int>(big);
        var done = 0; // rejony 0..done są wydrukowane we wszystkich formatach z left; od 0, bo koniec 0 Mercalys zamienia na 99
        foreach (var target in ends)
        {
            problem = SplitLabels(run, left, new int[0], done, target.End, target.Cut, null);
            if (problem != "" || run.RangesOver)
                return problem;
            done = target.End;
        }
        if (left.Count > 0 && done < 99)
            run.Report.Append("Rejony powyżej ").Append(done).Append(" nie były sprawdzane (ostatni koniec zakresu w makrze).\n");
        return "";
    }

    /// <summary>
    /// Drukuje formaty z left po kawałkach jednego poziomu nomenklatury: rejony (parent pusty), rodziny jednego rejonu
    /// albo podrodziny jednej rodziny, od done do target. Za duży zakres kończy się na środkowym z prawdziwych numerów
    /// (<see cref="LabelNumbers"/>), a pojedynczy numer dzielimy poziom niżej. Zakres zawsze zaczyna się od 0/0/0, bo
    /// wcześniejsze etykiety są już wydrukowane. known: formaty, o których już wiadomo, że cały zakres jest dla nich za
    /// duży. Format, którego nie da się podzielić, znika z left.
    /// </summary>
    string SplitLabels(LabelsRun run, SortedSet<int> left, int[] parent, int done, int target, int cut, SortedSet<int>? known)
    {
        var maxRanges = run.Print ? LabelsMaxRanges : LabelsTestRanges;
        var end = target;
        while (done < target && left.Count > 0)
        {
            var tooBig = known;
            known = null;
            if (tooBig == null)
            {
                if (++run.Ranges > maxRanges)
                {
                    run.RangesOver = true;
                    run.Report.Append(run.Print ? "Za dużo zakresów nomenklatury w jednym makrze, reszta przy następnym.\n"
                        : "Test kończy się po " + maxRanges + " zakresach nomenklatury.\n");
                    return "";
                }
                var path = parent.Concat(new[] { end }).ToArray();
                var name = LabelRangeName(path);
                var problem = OpenLabelsBox(run, LabelsByNomenclature, LabelsNomenclatureEnd, out var empty, path);
                if (problem != "")
                    return problem;
                tooBig = new SortedSet<int>();
                if (empty)
                    run.Report.Append(name).Append(": brak etykiet\n");
                else
                {
                    problem = LabelFormats(run,
                        (out bool none) => OpenLabelsBox(run, LabelsByNomenclature, LabelsNomenclatureEnd, out none, path),
                        left, name, out tooBig);
                    if (problem != "")
                        return problem;
                }
                if (tooBig.Count == 0)
                {
                    done = end;
                    end = target;
                    continue;
                }
            }
            var numbers = LabelNumbers(labelNomenclature, parent, done, end);
            if (numbers.Count > 1)
            {
                end = numbers[LabelsKeep(numbers.Count, cut) - 1];
                continue;
            }
            var single = parent.Concat(numbers).ToArray();
            if (single.Length < 3)
            {
                var problem = SplitLabels(run, left, single, 0, 99, 50, tooBig);
                if (problem != "" || run.RangesOver)
                    return problem;
            }
            else
            {
                foreach (var format in tooBig)
                    left.Remove(format);
                run.Report.Append("ZOSTAJE DO RĘCZNEGO WYDRUKU: format ").Append(string.Join(", ", tooBig))
                    .Append(", nomenklatura ").Append(string.Join("/", single)).Append(" ma ponad ")
                    .Append(run.MaxPages).Append(" stron\n");
            }
            done = numbers[0];
            end = target;
        }
        return "";
    }

    static string LabelRangeName(int[] path) => path.Length switch
    {
        1 => "rejony 0-" + path[0],
        2 => "rejon " + path[0] + ", rodziny 0-" + path[1],
        _ => "rejon " + path[0] + ", rodzina " + path[1] + ", podrodziny 0-" + path[2],
    };

    /** Prawdziwe podrodziny sklepu (6 cyfr) z linii #NOMENKLATURA tego makra; puste = serwer ich nie podał. */
    SortedSet<int> labelNomenclature = new();

    /// <summary>
    /// Linia „#NOMENKLATURA|010101-06,010201-14,…” (dokleja ją serwer z nomenklatury sklepu): podrodziny jednej rodziny
    /// jako kolejne numery „od-do”. Bez linii pusty zbiór.
    /// </summary>
    internal static SortedSet<int> ParseLabelNomenclature(string macro)
    {
        var codes = new SortedSet<int>();
        var line = Regex.Match(macro, @"^#NOMENKLATURA\|([\d,-]+)", RegexOptions.IgnoreCase | RegexOptions.Multiline);
        foreach (Match part in Regex.Matches(line.Groups[1].Value, @"(\d{4})(\d\d)(?:-(\d\d))?"))
        {
            var last = Ahk.Int(part.Groups[part.Groups[3].Success ? 3 : 2].Value);
            for (var number = Ahk.Int(part.Groups[2].Value); number <= last; number++)
                codes.Add(Ahk.Int(part.Groups[1].Value) * 100 + number);
        }
        return codes;
    }

    /// <summary>
    /// Numery rejonów, rodzin rejonu albo podrodzin rodziny (zależnie od parent) większe od done i najwyżej end. Gdy
    /// nomenklatura żadnego nie zna (brak linii albo nowy numer w Mercalys), wszystkie kolejne liczby.
    /// </summary>
    internal static List<int> LabelNumbers(SortedSet<int> codes, int[] parent, int done, int end)
    {
        var numbers = codes.Select(code => new[] { code / 10000, code / 100 % 100, code % 100 })
            .Where(code => code.Take(parent.Length).SequenceEqual(parent))
            .Select(code => code[parent.Length]).Distinct().Where(number => number > done && number <= end)
            .OrderBy(number => number).ToList();
        return numbers.Count > 0 ? numbers : Enumerable.Range(done + 1, end - done).ToList();
    }

    /// <summary>Ile pierwszych numerów zostaje w mniejszym zakresie: połowa w górę albo o podany procent mniej.</summary>
    internal static int LabelsKeep(int count, int cut)
    {
        var keep = count * (100 - cut) / 100.0;
        return Math.Min(count - 1, Math.Max(1, (int)(cut == 50 ? Math.Ceiling(keep) : Math.Floor(keep))));
    }

    /// <summary>
    /// Oczekuje z menu, pole wyboru (ITM8 albo nomenklatura), Zatwierdź i ekran daty z formatem. Przy nomenklaturze rejon
    /// od 0 do end (rejon, rodzina, podrodzina; niepodane = 99). empty = Mercalys pokazał komunikat zamiast ekranu daty.
    /// </summary>
    string OpenLabelsBox(LabelsRun run, string box, string field, out bool empty, int[]? end = null)
    {
        for (var attempt = 1; ; attempt++)
        {
            var problem = OpenLabelsBoxOnce(run, box, field, out empty, out var locked, end);
            if (!locked)
                return problem;
            if (attempt > run.LockRetries)
                return "Etykiety w oczekiwaniu dalej przetwarza inny użytkownik (po " + run.LockRetries
                    + " próbach co minutę). Komunikat Mercalys: " + run.LastLock;
            run.Report.Append("Etykiety w oczekiwaniu przetwarza inny użytkownik, czekam minutę (próba ").Append(attempt)
                .Append(" z ").Append(run.LockRetries).Append(").\n");
            Pause(MercalysLockWaitMs);
        }
    }

    /// <summary>Kroku nie dało się zrobić, bo stoi komunikat o blokadzie: zamyka go i zgłasza locked zamiast błędu.</summary>
    string LockOr(LabelsRun run, string problem, out bool locked)
    {
        locked = CloseMercalysLock(out var alert);
        if (!locked)
            return problem;
        run.LastLock = alert;
        return "";
    }

    /// <summary>locked: Mercalys odrzucił wejście, bo tę operację przetwarza inny użytkownik (komunikat zamknięty).</summary>
    string OpenLabelsBoxOnce(LabelsRun run, string box, string field, out bool empty, out bool locked, int[]? end)
    {
        empty = false;
        locked = false;
        var problem = WebEnsure(run.Title, LabelsFolder, LabelsTab);
        if (problem == "")
            problem = WebOpen(run.Title, LabelsFolder, LabelsMenu, box);
        // Ekran z Powrót (np. tabela po wydruku zostawiona przez wcześniejszy przebieg) może nie puszczać kliku w menu.
        for (var back = 0; problem != "" && back < 3 && WebWait(run.Title, LabelsBack, "", 0) == ""; back++)
        {
            if (WebClick(run.Title, LabelsBack, 10000) != "")
                break;
            run.Report.Append("Mercalys stał na innym ekranie: Powrót przed Oczekuje.\n");
            Pause(3000);
            problem = WebOpen(run.Title, LabelsFolder, LabelsMenu, box);
        }
        if (problem != "")
            return LockOr(run, problem, out locked);
        // Ekran wyboru mógł już być otwarty: klik w menu go przeładowuje, a przycisk ze starej strony by przepadł.
        Pause(1500);
        problem = WebClick(run.Title, box, 10000);
        if (problem == "")
            problem = WebWait(run.Title, field, "", LabelsPageMs);
        if (problem == "")
            problem = WebWait(run.Title, LabelsApprove, "", 10000);
        if (problem != "")
            return LockOr(run, problem, out locked);
        if (end != null)
        {
            Pause(500);
            problem = LabelsField(run.Title, LabelsNomenclatureStart, "0");
            // Rodzina i podrodzina zawsze, bo Mercalys mógłby pamiętać poprzedni zakres; drugi obieg tylko sprawdza, czy
            // wyjście z kolejnego pola nie zmieniło wcześniejszego.
            var fields = new[] { field, LabelsNomenclatureFamilyEnd, LabelsNomenclatureSubfamilyEnd };
            for (var i = 0; problem == "" && i < fields.Length * 2; i++)
            {
                var level = i % fields.Length;
                problem = LabelsField(run.Title, fields[level],
                    (level < end.Length ? end[level] : 99).ToString(CultureInfo.InvariantCulture));
            }
            if (problem != "")
                return LockOr(run, problem, out locked);
        }
        problem = WebClick(run.Title, LabelsApprove, 10000);
        if (problem != "")
            return LockOr(run, problem, out locked);
        problem = LabelsScreen(run, LabelsEnter, LabelsDateFrom, out var alert);
        if (IsMercalysLock(alert))
        {
            locked = true;
            run.LastLock = alert;
            return "";
        }
        if (alert != "")
        {
            empty = true;
            run.Report.Append("Komunikat Mercalys: ").Append(alert).Append('\n');
            return "";
        }
        return problem;
    }

    /// <summary>
    /// „Operacja … zabroniona: … w trakcie przetwarzania przez użytkownika UT…” (BoiteAlerte przy Oczekuje i przy Wysyłaniu
    /// do Kas, gdy tę samą operację robi ktoś inny): zamyka komunikat; alert zawsze zawiera <see cref="MercalysLockText"/>.
    /// </summary>
    bool CloseMercalysLock(out string alert)
    {
        alert = "";
        if (CloseAlert(LabelsAnyDialog, MercalysLockText, "Fermer", out var shown) != "DIALOG")
            return false;
        alert = Ahk.Has(shown, MercalysLockText) ? shown : MercalysLockText + " (" + (shown == "" ? "bez treści" : shown) + ")";
        return true;
    }

    static bool IsMercalysLock(string alert) => Ahk.Has(alert, MercalysLockText);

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
    string LabelsScreen(LabelsRun run, string first, string second, out string alert, int timeoutMs = LabelsLoadMs)
    {
        alert = "";
        var deadline = Tick + timeoutMs;
        while (true)
        {
            if (CloseMercalysLock(out alert))
                return "";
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
    string LabelFormats(LabelsRun run, LabelsReopen reopen, SortedSet<int>? only, string name, out SortedSet<int> big)
    {
        big = new SortedSet<int>();
        var handled = new HashSet<int>();
        var reprints = new Dictionary<int, int>();
        var locks = 0;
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
            // Najpierw data (od niej zależy lista formatów), dopiero potem okienko listy.
            problem = FixLabelsDate(run, line);
            if (problem == "NONE")
                break;
            if (problem != "")
                return LabelsFlush(run, name, line, problem);
            problem = LabelFormatOptions(run.Title, out var options, out var how);
            if (problem != "")
                return LabelsFlush(run, name, line, problem);
            if (options.Count == 0)
                line.Append(' ').Append(LabelsEmptyList).Append(';');
            if (handled.Count == 0 && !run.Print)
                line.Append(" formaty na liście (").Append(how).Append("): ").Append(options.Count == 0 ? "brak" : string.Join(", ", options)).Append(';');
            var next = options.Where(code => !handled.Contains(code) && (only == null || only.Contains(code))).OrderBy(code => code).ToList();
            if (next.Count == 0)
                break;
            var format = next[0];
            handled.Add(format);
            problem = ChooseLabelFormat(run, format, out alert);
            if (problem == "" && alert == "")
                problem = LabelsScreen(run, LabelsPrint, "", out alert);
            if (problem != "")
                return LabelsFlush(run, name, line, problem);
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
                problem = LabelsBackToDates(run, out var backLocked);
                if (problem != "")
                    return problem;
                if (backLocked)
                {
                    problem = LabelsReopenAfterLock(run, reopen, ref locks, line, out var none);
                    if (problem != "" || none)
                        return LabelsFlush(run, name, line, problem);
                }
                continue;
            }
            var before = run.Printed;
            problem = PrintLabels(run, out var left, out var locked);
            line.Append(run.Printed > before ? " (wydrukowany" : " (bez wydruku")
                .Append(left > 0 ? ", w tabeli zostało " + left : "").Append(locked ? ", potem blokada" : "").Append(");");
            if (problem != "")
                return LabelsFlush(run, name, line, problem);
            if (locked)
            {
                // Etykiety, których Mercalys nie zdjął z oczekujących, wrócą na liście formatów po ponownym wejściu.
                handled.Remove(format);
                problem = LabelsReopenAfterLock(run, reopen, ref locks, line, out var none);
                if (problem != "" || none)
                    return LabelsFlush(run, name, line, problem);
                continue;
            }
            // Etykiety, które zostały w tabeli po wydruku (np. doszły w trakcie), nie są tam zaznaczone, a Zaznacz ich nie
            // zaznacza: format jeszcze raz z ekranu daty, gdzie nowa lista ma wszystko zaznaczone (decyzja 14.12.2026).
            if (left > 0)
            {
                reprints[format] = reprints.TryGetValue(format, out var count) ? count + 1 : 1;
                if (reprints[format] <= LabelsMaxReprints)
                    handled.Remove(format);
                else
                    line.Append(" format ").Append(format).Append(" po ").Append(LabelsMaxReprints)
                        .Append(" dodrukach dalej ma etykiety, reszta przy następnym makrze;");
            }
        }
        run.Report.Append(name).Append(':').Append(line.Length == 0 ? " nic" : line.ToString()).Append('\n');
        return "";
    }

    /// <summary>Ponowne wejście w Oczekuje z tym samym wyborem (ITM8 albo zakres nomenklatury); empty = nic nie czeka.</summary>
    delegate string LabelsReopen(out bool empty);

    /// <summary>
    /// Po komunikacie o blokadzie w trakcie formatów (np. po potwierdzeniu wydruku): wejście w Oczekuje od nowa, a
    /// OpenLabelsBox sam czeka minutę i ponawia, dopóki blokada trwa. none: po wejściu nie ma już etykiet.
    /// </summary>
    string LabelsReopenAfterLock(LabelsRun run, LabelsReopen reopen, ref int locks, StringBuilder line, out bool none)
    {
        none = false;
        if (++locks > run.LockRetries)
            return "Etykiety w oczekiwaniu dalej przetwarza inny użytkownik (" + run.LockRetries
                + " komunikatów o blokadzie w trakcie formatów). Komunikat Mercalys: " + run.LastLock;
        line.Append(" blokada Mercalys (").Append(run.LastLock).Append("), wejście w Oczekuje od nowa;");
        var problem = reopen(out none);
        if (problem == "" && none)
            line.Append(" po ponownym wejściu brak etykiet;");
        return problem;
    }

    string LabelsFlush(LabelsRun run, string name, StringBuilder line, string problem)
    {
        run.Report.Append(name).Append(':').Append(line.Length == 0 ? " nic" : line.ToString()).Append('\n');
        return problem;
    }

    /// <summary>
    /// Lista etykiet: Drukuj, Zatwierdź, PDF, „Drukowanie przebiegło prawidłowo?” Tak, potem Powrót do ekranu daty.
    /// left: wiersze w tabeli po wydruku (ar-e060), czyli etykiety, które nie poszły (np. doszły w trakcie). Nie są tam
    /// zaznaczone, a Zaznacz → Zatwierdź ich nie zaznaczało (sklep 14.12.2026), więc wołający wchodzi w format jeszcze raz.
    /// </summary>
    /// locked: po drodze komunikat o blokadzie („w trakcie przetwarzania przez użytkownika”), zamknięty; wołający
    /// wchodzi w Oczekuje od nowa (ten sam komunikat co przy pierwszym kliknięciu Oczekuje).
    string PrintLabels(LabelsRun run, out int left, out bool locked)
    {
        left = 0;
        locked = false;
        var pdfs = PdfSnapshot();
        var problem = WebClick(run.Title, LabelsPrint, 10000);
        if (problem != "")
            return LockOr(run, problem, out locked);
        // Zwykle ekran liczby etykiet z Zatwierdź; bez niego od razu PDF albo komunikat.
        // Ekran potrafi się długo ładować, a bez Zatwierdź PDF by nie przyszedł.
        var loaded = Tick + LabelsLoadMs;
        string alert;
        while ((problem = LabelsScreen(run, LabelsRemaining, LabelsApprove, out alert, 0)) != ""
            && !PdfNewOpen(pdfs) && Tick < loaded)
            Pause(300);
        if (IsMercalysLock(alert))
        {
            run.LastLock = alert;
            locked = true;
            return "";
        }
        if (alert != "")
        {
            run.Report.Append("Komunikat Mercalys przy wydruku: ").Append(alert).Append('\n');
            return LabelsBackToDates(run, out locked);
        }
        if (problem == "")
        {
            problem = WebClick(run.Title, LabelsApprove, 10000);
            if (problem != "")
                return LockOr(run, problem, out locked);
        }
        problem = PdfCloseNew(run.PdfMs, pdfs);
        if (problem != "")
            return problem;
        problem = ConfirmDialog(run.Dialog, "Drukowanie", "Oui", 120000);
        if (problem != "")
            return LockOr(run, problem, out locked);
        run.Printed++;
        // Po „Tak” Mercalys wraca do tabeli albo pokazuje komunikat o blokadzie (inny użytkownik w etykietach).
        var deadline = Tick + LabelsLoadMs;
        while (WebWait(run.Title, LabelsPrint, "", 0) != "")
        {
            if (CloseMercalysLock(out alert))
            {
                run.LastLock = alert;
                locked = true;
                return "";
            }
            if (Tick >= deadline)
                return LockOr(run, "Po potwierdzeniu wydruku nie wróciła tabela etykiet z Drukuj.", out locked);
            Pause(300);
        }
        Pause(1000);
        if (CloseMercalysLock(out alert))
        {
            run.LastLock = alert;
            locked = true;
            return "";
        }
        left = LabelRowCount(run.Title);
        return LabelsBackToDates(run, out locked);
    }

    /// <summary>Powrót z tabeli do ekranu daty. locked: zamiast niego komunikat o blokadzie (zamknięty).</summary>
    string LabelsBackToDates(LabelsRun run, out bool locked)
    {
        locked = false;
        var problem = WebClick(run.Title, LabelsBack, 10000);
        if (problem != "")
            return LockOr(run, problem, out locked);
        problem = LabelsScreen(run, LabelsEnter, LabelsDateFrom, out var alert);
        if (IsMercalysLock(alert))
        {
            run.LastLock = alert;
            locked = true;
            return "";
        }
        return alert != "" ? "" : problem;
    }

    /// <summary>
    /// Liczba stron listy: ostatnia pozycja listy stron; bez niej jedna strona. Najpierw lista stron z ekranu etykiet
    /// (dokument z Drukuj): Wysyłanie do Kas w innym oknie Mercalys ma listę stron o tej samej nazwie.
    /// </summary>
    int LabelPages(string title)
    {
        var last = LabelsPagerLast(title) ?? PagerState(title, LabelsPager).Last;
        if (last == LabelsPagesUnknown)
            return 9999;
        return int.TryParse(last, NumberStyles.Integer, CultureInfo.InvariantCulture, out var pages) && pages > 0 ? pages : 1;
    }

    /// <summary>Nie wiadomo, ile jest stron: format liczy się jak za duży i nie idzie do druku.</summary>
    const string LabelsPagesUnknown = "?";

    /// <summary>Ostatnia pozycja listy stron w dokumencie z przyciskiem Drukuj etykiet; null, gdy takiej listy nie ma.</summary>
    static string? LabelsPagerLast(string title)
    {
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                if (Html.ById(doc, LabelsPrint) == null)
                    continue;
                if (Html.ById(doc, LabelsPager) is not { } pager)
                {
                    // Jest następna strona, a nie ma listy stron: na pewno nie jedna.
                    if (doc is UiNode && Html.ById(doc, "pgrDetail_ibtSuivant") != null)
                        return LabelsPagesUnknown;
                    continue;
                }
                if (pager is UiNode)
                {
                    var names = Com.Get(pager, "options");
                    var number = Regex.Match(Com.Str(Com.Item(names, Com.Length(names) - 1), "value"), @"(\d+)\s*$");
                    return number.Success && Ahk.Int(number.Groups[1].Value) > 0 ? number.Groups[1].Value : LabelsPagesUnknown;
                }
                try
                {
                    var options = Com.Get(pager, "options");
                    return Com.Str(Com.Item(options, Com.Length(options) - 1), "value");
                }
                catch { }
            }
        }
        return null;
    }

    /// <summary>Wiersze z artykułami na liście (siatka Mercalys albo wiersz tabeli z kodem z co najmniej 6 cyfr).</summary>
    int LabelRowCount(string title)
    {
        // Nowe okno: strona, która przed chwilą się zmieniła, liczy się jeszcze jako wczytywana i dałaby 0 wierszy.
        var deadline = Tick + 5000;
        while (Tick < deadline && Win.List(title).SelectMany(hwnd => Html.Documents(hwnd))
            .Any(doc => doc is UiNode && Html.ById(doc, LabelsPrint) != null && !Html.PageLoaded(doc)))
            Pause(150);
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
    /// przestawia ją na dziś, więc sprawdzamy przy każdym powrocie). Sprawdzane przed otwarciem listy Format (decyzja
    /// użytkownika 4.12.2026): data w oczekiwaniu późniejsza niż dziś = nic do druku ("NONE"), wcześniejsza = wpisana
    /// od razu, a lista dopiero potem.
    /// </summary>
    string FixLabelsDate(LabelsRun run, StringBuilder line)
    {
        var waiting = LabelsWaitingDate(run.Title, out var page);
        if (waiting == "")
        {
            App.SetClipboard(page);
            return "Nie znalazłem daty „Etykiety w oczekiwaniu od” na ekranie (treść strony skopiowana do Schowka):\n" + Ahk.Left(page, 800);
        }
        if (!run.Print && line.Length == 0)
            line.Append(" etykiety w oczekiwaniu od ").Append(waiting).Append(';');
        if (DateTime.TryParseExact(waiting, "dd/MM/yyyy", CultureInfo.InvariantCulture, DateTimeStyles.None, out var since)
            && since.Date > DateTime.Today)
        {
            line.Append(" w oczekiwaniu od ").Append(waiting).Append(", później niż dziś: nic do druku;");
            return "NONE";
        }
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
                if (selects.Count == 0 && field is UiNode uiField)
                {
                    var rows = UiNode.DropDownRows(uiField, prefix, Pause, out var scan);
                    codes = rows.Select(row => Ahk.Int(leading.Match(row).Groups[1].Value)).Where(code => code > 0).Distinct().OrderBy(code => code).ToList();
                    how = "lista: " + Ahk.Left(string.Join(" ; ", rows), 300);
                    if (codes.Count > 0)
                        return "";
                    // Wydrukowane wszystko: pusta lista to pusta lista (decyzja użytkownika 17.12.2026). DropDownRows czeka na pozycje 8 s.
                    if (rows.Count == 0 && !scan.StartsWith(UiNode.NoArrow, StringComparison.Ordinal))
                    {
                        how = LabelsEmptyList;
                        return "";
                    }
                    UiTrace.Scan = scan;
                    return "Nie odczytałem pozycji listy Format (opis okna z otwartą listą jest w Schowku).";
                }
                if (selects.Count == 0)
                {
                    // Lista Mercalys to okienko oPopup (strzałka w dół albo lstZ05_Format_ZoneClickable), poza stroną.
                    var popup = LabelFormatPopup(doc);
                    var fromPopup = PopupCodes(popup);
                    if (fromPopup != null)
                    {
                        labelListRead = true;
                        codes = fromPopup.ToList();
                        how = "okienko listy: " + Ahk.Left(Ahk.Collapse(System.Net.WebUtility.HtmlDecode(Regex.Replace(PopupMarkup(popup), "<[^>]+>", " "))), 300);
                        return "";
                    }
                    // Okienko bez pozycji albo wcale nieotwarte: pusta lista (decyzja użytkownika 17.12.2026). Błąd
                    // skryptu zatrzymuje tylko, gdy w tym makrze nie udało się jeszcze odczytać żadnej listy.
                    if (labelListRead || !popup.StartsWith("ERR", StringComparison.Ordinal))
                    {
                        how = LabelsEmptyList;
                        return "";
                    }
                    var zone = Html.ById(doc, prefix + "_ZoneClickable");
                    var html = Ahk.Left(Com.Str(Com.TryGet(Com.TryGet(field, "parentElement"), "parentElement"), "outerHTML"), 4000);
                    App.SetClipboard("Odtwarzacz w wersji " + App.Version + "\n\nOkienko listy:\n" + Ahk.Left(popup, 6000)
                        + "\n\nZoneClickable:\n" + Ahk.Left(zone == null ? "(brak)" : Com.Str(zone, "outerHTML"), 3000)
                        + "\n\nPole:\n" + html);
                    return "Nie odczytałem pozycji listy Format: " + Ahk.Left(popup, 200) + " (okienko listy i HTML pola skopiowane do Schowka).";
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
    /// Otwiera okienko listy Format tak jak strzałka w dół w polu (champ1/champ2 i współrzędne jak przy klawiszu, potem
    /// klik w ZoneClickable), przepisuje jego HTML do atrybutu strony i chowa okienko. "" = okienko się nie otworzyło;
    /// "ERR …" = błąd skryptu strony.
    /// </summary>
    string LabelFormatPopup(object doc)
    {
        try
        {
            var body = Com.Get(doc, "body");
            Com.Call(body, "removeAttribute", "macroPopup");
            var window = Com.Get(doc, "parentWindow");
            Com.Call(window, "setTimeout",
                "try{var t=document.getElementById('lstZ05_Format_TxtBox');t.focus();champ1='lstZ05_Format_TxtBox';"
                + "champ2='lstZ05_Format_Lib';try{calcCoordinate(t)}catch(e){};__CancelPopup=false;"
                + "document.all['lstZ05_Format_ZoneClickable'].fireEvent('onclick')}"
                + "catch(e){document.body.setAttribute('macroPopup','ERR open '+e.message)}", 0, "JScript");
            var deadline = Tick + 15000;
            while (Tick < deadline)
            {
                Pause(500);
                // Okienko czytane, gdy ma już pozycje (setChoice z kodem albo option); przed końcem limitu takie, jakie jest.
                var last = Tick + 1500 >= deadline ? "true" : "false";
                Com.Call(window, "setTimeout",
                    "try{if(!document.body.getAttribute('macroPopup')&&typeof oPopup!='undefined'&&oPopup&&oPopup.isOpen){"
                    + "var h=oPopup.document.body.innerHTML;if(" + last + "||/setChoice\\(\\s*(&quot;|['\\x22])?\\s*\\d|<option/i.test(h)){"
                    + "document.body.setAttribute('macroPopup',h);oPopup.hide()}}}"
                    + "catch(e){document.body.setAttribute('macroPopup','ERR read '+e.message)}", 0, "JScript");
                Pause(200);
                var html = Com.Text(Com.Call(body, "getAttribute", "macroPopup"));
                if (html != "")
                    return html;
            }
        }
        catch (MacroStopped) { throw; }
        catch (Exception e) { return "ERR " + e.Message; }
        return "";
    }

    /// <summary>
    /// Kody z HTML okienka listy: wywołania setChoice('10', …) w wierszach (okienko Mercalys zaczyna się skryptem z
    /// definicją setChoice(code, libelle), 0.96 brało go za listę bez pozycji), potem opcje selecta, potem komórki
    /// tabeli z samym numerem albo zaczynające się numerem. null = żadnej pozycji; czy lista jest pusta,
    /// czy nieodczytana, rozstrzyga LabelFormatOptions.
    /// </summary>
    static SortedSet<int>? PopupCodes(string html)
    {
        if (html == "" || html.StartsWith("ERR", StringComparison.Ordinal))
            return null;
        var found = new SortedSet<int>();
        foreach (Match call in Regex.Matches(html, @"setChoice\(\s*(?:&quot;|[""'])?\s*0*(\d{1,2})\s*(?:&quot;|[""'])?\s*,", RegexOptions.IgnoreCase))
            found.Add(Ahk.Int(call.Groups[1].Value));
        var markup = PopupMarkup(html);
        if (found.Count == 0)
        {
            foreach (Match option in Regex.Matches(markup, @"<option[^>]*?value=[""']?0*(\d{1,2})(?![\d/])", RegexOptions.IgnoreCase))
                found.Add(Ahk.Int(option.Groups[1].Value));
        }
        if (found.Count == 0)
        {
            foreach (var row in Regex.Split(markup, @"<tr\b", RegexOptions.IgnoreCase).Skip(1))
            {
                foreach (var cell in Regex.Split(row, @"<t[dh]\b", RegexOptions.IgnoreCase).Skip(1))
                {
                    var text = System.Net.WebUtility.HtmlDecode(Regex.Replace("<" + cell, "<[^>]+>", " "));
                    var match = Regex.Match(text, @"^\s*0*(\d{1,2})(?![\d/,.])");
                    if (match.Success)
                    {
                        found.Add(Ahk.Int(match.Groups[1].Value));
                        break;
                    }
                }
            }
        }
        found.Remove(0);
        return found.Count > 0 ? found : null;
    }

    /// <summary>HTML okienka bez skryptów i stylów (do szukania pozycji i do raportu testu).</summary>
    static string PopupMarkup(string html) =>
        Regex.Replace(html, @"<(script|style)\b.*?</\1\s*>", " ", RegexOptions.IgnoreCase | RegexOptions.Singleline);

    /// <summary>
    /// Format jak Kryterium w Zakupie: kod i Enter. Gdy Enter sam otwiera listę etykiet, Wpisz już nie trzeba;
    /// inaczej pole musi pokazać kod, Mercalys musi go znaleźć (nazwa formatu w lstZ05_Format_Lib) i dopiero wtedy Wpisz.
    /// Sklep 10023 (10.12): sam kod w polu to za mało, Mercalys jeszcze szukał formatu, a Wpisz poszło za wcześnie.
    /// 17.12.2026: strona ładowała się dłużej niż stałe 13 s i pola nie było; teraz czekamy do LabelsLoadMs na to, co
    /// przyjdzie pierwsze: listę etykiet, komunikat (alert, zamknięty) albo pole z kodem i nazwą. Brak pola = wczytywanie.
    /// </summary>
    string ChooseLabelFormat(LabelsRun run, int format, out string alert)
    {
        alert = "";
        var code = format.ToString(CultureInfo.InvariantCulture);
        var problem = WebKey(run.Title, LabelsFormat, "^a" + code + "{Enter}", 10000);
        if (problem != "")
            return problem;
        var deadline = Tick + LabelsLoadMs;
        long readySince = 0;
        long wrongSince = 0;
        while (true)
        {
            // LabelsScreen z limitem 0: jedno sprawdzenie listy etykiet i komunikatów.
            if (LabelsScreen(run, LabelsPrint, "", out alert, 0) == "")
                return "";
            var state = LabelFormatField(run.Title, code, out var shown);
            readySince = state != FormatField.Ready ? 0 : readySince == 0 ? Tick : readySince;
            wrongSince = state != FormatField.Other ? 0 : wrongSince == 0 ? Tick : wrongSince;
            // Mercalys po znalezieniu formatu jeszcze dopisuje stronę: chwila spokoju przed Wpisz.
            if (readySince != 0 && Tick - readySince >= 1000)
                break;
            if (wrongSince != 0 && Tick - wrongSince >= 10000)
                return "Pole Format ma wartość \"" + shown + "\", a miało mieć " + code + ".";
            if (Tick >= deadline)
                return "Po wpisaniu formatu " + code + " Mercalys przez " + LabelsLoadMs / 60000 + " min nie "
                    + (state == FormatField.Searching ? "znalazł formatu (pole z nazwą puste)." : "wczytał strony.");
            Pause(200);
        }
        problem = WebClick(run.Title, LabelsEnter, 10000);
        // Lista etykiet mogła otworzyć się sama tuż przed kliknięciem.
        return problem != "" && WebWait(run.Title, LabelsPrint, "", LabelsPageMs) == "" ? "" : problem;
    }

    enum FormatField { Loading, Searching, Other, Ready }

    /// <summary>
    /// Pole Format po wpisaniu kodu: Loading = nie ma go na wczytanej stronie, Other = inna wartość (shown),
    /// Searching = kod jest, a nazwa formatu (lstZ05_Format_Lib, np. „28E PI”) jeszcze pusta, Ready = można dać Wpisz.
    /// Pola z nazwą na stronie może nie być (inna wersja ekranu): wtedy wystarcza kod.
    /// </summary>
    static FormatField LabelFormatField(string title, string code, out string shown)
    {
        shown = "";
        foreach (var hwnd in Win.List(title))
        {
            foreach (var doc in Html.Documents(hwnd))
            {
                var field = Html.ById(doc, LabelsFormat);
                if (field == null || !Html.PageLoaded(doc) || !Html.IsShown(field))
                    continue;
                shown = Com.Str(field, "value").Trim();
                if (!Regex.IsMatch(shown, "^0*" + code + "$"))
                    return FormatField.Other;
                var name = Html.ById(doc, LabelsFormatName);
                return name == null || Com.Str(name, "value").Trim() != "" || Com.Str(name, "innerText").Trim() != ""
                    ? FormatField.Ready : FormatField.Searching;
            }
        }
        return FormatField.Loading;
    }
}
