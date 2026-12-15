using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Text;
using System.Threading;
using System.Windows.Automation;

namespace Intermanage.AutoJob;

/// <summary>
/// Opis budowy okna dla Alt+R, gdy w oknie nie ma strony do odczytania: z jakich kontrolek jest zbudowane (Internet
/// Explorer, Chromium, zwykłe okno Windows) i które przyciski i pola widać przez dostępność Windows (UI Automation).
/// Niczego nie klika i nie czyta zawartości pól.
/// </summary>
static class Inspect
{
    const int MaxWindows = 150;
    const int MaxElements = 500;
    const int MaxVisited = 6000;
    const int AutomationTimeoutMs = 20000;

    public static string Describe(IntPtr hwnd)
    {
        var report = new StringBuilder();
        report.Append("\n\nWersja programu: ").Append(ProgramVersion(hwnd)).Append('\n');

        report.Append("\nOkna programu:\n");
        foreach (var window in Win.List("ahk_exe " + Win.ProcessName(hwnd)))
            report.Append(window == hwnd ? "* " : "  ").Append(DescribeWindow(window)).Append('\n');

        var children = Win.Children(hwnd);
        report.Append("\nKontrolki okna (").Append(children.Count).Append("):\n");
        for (var i = 0; i < children.Count && i < MaxWindows; i++)
        {
            report.Append("  ").Append(DescribeWindow(children[i]));
            if (Win.ClassName(children[i]) == Html.ServerClass)
                report.Append(" | strona: ").Append(Html.WhyNoDocument(children[i]));
            report.Append('\n');
        }

        report.Append("\nElementy z dostępności Windows:\n").Append(Automation(hwnd));
        return report.ToString();
    }

    static string DescribeWindow(IntPtr hwnd)
    {
        var program = Win.ProcessName(hwnd);
        return "klasa=" + Win.ClassName(hwnd) + " | tytuł=" + Win.Title(hwnd) + " | program=" + (program == "" ? "(brak dostępu)" : program)
            + " | widoczna=" + (Win.Visible(hwnd) ? "tak" : "nie");
    }

    static string ProgramVersion(IntPtr hwnd)
    {
        try
        {
            var path = Win.ProcessPath(hwnd);
            return path == "" ? "(brak dostępu do programu, może działa jako administrator)" : FileVersionInfo.GetVersionInfo(path).FileVersion + " | " + path;
        }
        catch (Exception problem)
        {
            return "(" + problem.Message + ")";
        }
    }

    /// <summary>Osobny wątek z limitem czasu: zawieszone okno nie może zatrzymać Alt+R na zawsze.</summary>
    static string Automation(IntPtr hwnd)
    {
        var lines = new List<string>();
        var problem = "";
        var worker = new Thread(() =>
        {
            try
            {
                var root = AutomationElement.FromHandle(hwnd);
                // Chromium buduje drzewo dostępności dopiero po pierwszym pytaniu, więc pierwszy odczyt bywa pusty.
                root.FindFirst(TreeScope.Descendants, new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.Document));
                Thread.Sleep(2000);
                Walk(AutomationElement.FromHandle(hwnd), lines);
            }
            catch (Exception error)
            {
                lock (lines)
                    problem = error.Message;
            }
        }) { IsBackground = true };
        worker.SetApartmentState(ApartmentState.MTA);
        worker.Start();
        var finished = worker.Join(AutomationTimeoutMs);

        lock (lines)
        {
            var output = new StringBuilder();
            foreach (var line in lines)
                output.Append("  ").Append(line).Append('\n');
            if (lines.Count == 0)
                output.Append("  (nic nie znaleziono)\n");
            if (lines.Count >= MaxElements)
                output.Append("  (lista ucięta)\n");
            if (!finished)
                output.Append("  (odczyt przerwany po ").Append(AutomationTimeoutMs / 1000).Append(" s)\n");
            if (problem != "")
                output.Append("  Błąd: ").Append(problem).Append('\n');
            return output.ToString();
        }
    }

    static void Walk(AutomationElement root, List<string> lines)
    {
        var walker = TreeWalker.ControlViewWalker;
        var waiting = new Stack<KeyValuePair<AutomationElement, int>>();
        waiting.Push(new KeyValuePair<AutomationElement, int>(root, 0));
        for (var visited = 0; waiting.Count > 0 && visited < MaxVisited; visited++)
        {
            var current = waiting.Pop();
            try
            {
                var line = DescribeElement(current.Key, current.Value);
                lock (lines)
                {
                    if (line != "")
                        lines.Add(line);
                    if (lines.Count >= MaxElements)
                        return;
                }
                var children = new List<AutomationElement>();
                for (var child = walker.GetFirstChild(current.Key); child != null && children.Count < MaxElements; child = walker.GetNextSibling(child))
                    children.Add(child);
                for (var i = children.Count - 1; i >= 0; i--)
                    waiting.Push(new KeyValuePair<AutomationElement, int>(children[i], current.Value + 1));
            }
            catch (ElementNotAvailableException)
            {
                // Element zniknął w trakcie odczytu (strona się przeładowała).
            }
        }
    }

    /// <summary>Puste elementy układu (bez nazwy i id) pomijamy, bo zasłaniałyby przyciski.</summary>
    static string DescribeElement(AutomationElement element, int depth)
    {
        var info = element.Current;
        if (string.IsNullOrEmpty(info.Name) && string.IsNullOrEmpty(info.AutomationId))
            return "";
        return depth + " " + info.ControlType.ProgrammaticName.Replace("ControlType.", "") + " | id=" + info.AutomationId
            + " | nazwa=" + Ahk.Left((info.Name ?? "").Replace("\r", " ").Replace("\n", " "), 120) + " | klasa=" + info.ClassName
            + " | silnik=" + info.FrameworkId + (info.IsOffscreen ? " | poza ekranem" : "");
    }
}
