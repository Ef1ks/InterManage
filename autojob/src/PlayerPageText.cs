using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace Intermanage.AutoJob;

/// <summary>
/// #WEBTEXT: treść strony Mercalys do raportu makra (np. wynik integracji plików PZ, który znika po „Powrót”). To tylko
/// zapis: nieudany odczyt nie zatrzymuje makra.
/// </summary>
sealed partial class Player
{
    const int PageTextMs = 5000;
    const int PageTextPages = 10;
    /// <summary>Agent wysyła na serwer do 3900 znaków opisu, a lista zamkniętych dostaw jest ważniejsza.</summary>
    const int PageTextLength = 2500;

    /// <summary>
    /// Zapisane strony, dopisywane na samym końcu raportu: agent ucina długi opis od końca, a z początku serwer czyta,
    /// które dostawy są zamknięte.
    /// </summary>
    volatile string PageNotes = "";

    void SavePageText(string title, string address, string caption)
    {
        var lines = new List<string>();
        var note = "";
        try
        {
            lines = StablePageLines(title, address);
            for (var page = 2; PagerAvailable(title, "pgrDetail_ibtSuivant"); page++)
            {
                var problem = page > PageTextPages ? "za dużo stron." : TurnPage(new Step { Title = title, Grid = "*" }, "pgrDetail_ibtSuivant");
                if (problem != "")
                {
                    note = "\n(Dalszych stron nie odczytano: " + problem + ")";
                    break;
                }
                lines.AddRange(StablePageLines(title, address).Where(line => !lines.Contains(line)));
            }
        }
        catch (MacroStopped)
        {
            throw;
        }
        catch (Exception problem)
        {
            note = "\n(Błąd odczytu: " + problem.Message + ")";
        }
        var text = lines.Count == 0 ? "(nie udało się odczytać strony)" : string.Join("\n", lines);
        if (text.Length > PageTextLength)
            text = text.Substring(0, PageTextLength) + "…";
        PageNotes += "\n\n" + caption + ":\n" + text + note;
    }

    /// <summary>Dwa takie same odczyty: strona już się nie dopełnia.</summary>
    List<string> StablePageLines(string title, string address)
    {
        var deadline = Tick + PageTextMs;
        var previous = new List<string>();
        while (true)
        {
            var lines = new List<string>();
            foreach (var hwnd in Win.List(title))
            {
                foreach (var doc in Html.Documents(hwnd))
                {
                    if (Html.PageLoaded(doc) && Ahk.Has(Html.Url(doc), address))
                        lines.AddRange(Html.PageLines(doc));
                }
            }
            if (lines.Count > 0 && lines.SequenceEqual(previous) || Tick >= deadline)
                return lines;
            previous = lines;
            Pause(300);
        }
    }
}
