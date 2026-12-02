using System;
using System.Collections.Concurrent;
using System.Globalization;
using System.Text.RegularExpressions;

namespace Intermanage.AutoJob;

/// <summary>
/// Zasady AutoHotkey, na których stoi logika makr: porównanie „=” i InStr bez wielkości liter, RegExMatch z opcjami
/// na początku wzorca („i)…”, „is)…”) i \Q…\E, Integer() rzucający błąd przy złej liczbie.
/// </summary>
static class Ahk
{
    static readonly ConcurrentDictionary<string, Regex> Cache = new();

    /// <summary>Operator „=” z AutoHotkey: bez wielkości liter.</summary>
    public static bool Eq(string? a, string? b) => string.Equals(a ?? "", b ?? "", StringComparison.OrdinalIgnoreCase);

    /// <summary>InStr z AutoHotkey: bez wielkości liter; pusty fragment nie pasuje.</summary>
    public static bool Has(string? text, string? piece) =>
        !string.IsNullOrEmpty(piece) && (text ?? "").IndexOf(piece, StringComparison.OrdinalIgnoreCase) >= 0;

    public static bool StartsWith(string? text, string piece) => (text ?? "").StartsWith(piece, StringComparison.OrdinalIgnoreCase);

    public static string Trim(string? text) => (text ?? "").Trim();

    public static string Left(string text, int length) => text.Length <= length ? text : text.Substring(0, length);

    public static string LTrimZeros(string text) => text.TrimStart('0');

    public static int Int(string text)
    {
        if (int.TryParse(text.Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out var value))
            return value;
        throw new FormatException("Oczekiwano liczby, a jest \"" + text + "\".");
    }

    public static bool IsInteger(string text) => int.TryParse(text.Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out _);

    /// <summary>
    /// Wyrażenie regularne w zapisie AutoHotkey (PCRE): opcje przed „)” na początku (i, m, s, x; reszta pomijana),
    /// \Q…\E zamienione na znaki dosłowne. Bez opcji wielkość liter ma znaczenie, jak w RegExMatch.
    /// </summary>
    public static Regex Re(string pattern) => Cache.GetOrAdd(pattern, Build);

    public static bool Match(string? text, string pattern) => Re(pattern).IsMatch(text ?? "");

    public static Match Find(string? text, string pattern) => Re(pattern).Match(text ?? "");

    static Regex Build(string pattern)
    {
        var options = RegexOptions.CultureInvariant;
        var close = pattern.IndexOf(')');
        if (close > 0)
        {
            var head = pattern.Substring(0, close);
            if (Regex.IsMatch(head, "^[imsxADJUXPOSC`anr]+$"))
            {
                foreach (var c in head)
                {
                    switch (c)
                    {
                        case 'i': options |= RegexOptions.IgnoreCase; break;
                        case 'm': options |= RegexOptions.Multiline; break;
                        case 's': options |= RegexOptions.Singleline; break;
                        case 'x': options |= RegexOptions.IgnorePatternWhitespace; break;
                    }
                }
                pattern = pattern.Substring(close + 1);
            }
        }
        return new Regex(HexEscapes(Literals(pattern)), options);
    }

    /// <summary>
    /// \x{A0} z PCRE (np. twarda spacja w liczbach z Mercalys): .NET zna tylko \xHH i \uHHHH, a na \x{ rzuca „Insufficient
    /// hexadecimal digits”. Pomija \\x{, czyli dosłowny ukośnik przed x.
    /// </summary>
    static string HexEscapes(string pattern) =>
        Regex.Replace(pattern, @"(?<!\\)((?:\\\\)*)\\x\{([0-9A-Fa-f]{1,4})\}",
            m => m.Groups[1].Value + @"\u" + m.Groups[2].Value.PadLeft(4, '0'));

    /// <summary>\Q…\E z PCRE (w .NET go nie ma): tekst pomiędzy staje się znakami dosłownymi.</summary>
    static string Literals(string pattern)
    {
        var start = pattern.IndexOf(@"\Q", StringComparison.Ordinal);
        if (start < 0)
            return pattern;
        var end = pattern.IndexOf(@"\E", start + 2, StringComparison.Ordinal);
        var literal = end < 0 ? pattern.Substring(start + 2) : pattern.Substring(start + 2, end - start - 2);
        var rest = end < 0 ? "" : pattern.Substring(end + 2);
        return pattern.Substring(0, start) + Regex.Escape(literal) + Literals(rest);
    }

    /// <summary>
    /// Klucz numeru dokumentu i kodu dostawcy: spacje i &amp;nbsp; nie liczą się w numerze, bo w Mercalys i w pliku bywają
    /// różne; kod dostawcy bez zer wiodących.
    /// </summary>
    public static string ListKey(string number, string code) =>
        Regex.Replace(number.Replace(" ", ""), @"\s", "").ToUpperInvariant() + "|" + code.Trim().TrimStart('0');

    /// <summary>Liczba stojąca osobno, kilka możliwych po średniku (WEBWAIT): 10851 nie pasuje do 108510.</summary>
    public static Regex Alternatives(string text, bool ignoreCase)
    {
        var pieces = text.Split(';');
        for (var i = 0; i < pieces.Length; i++)
            pieces[i] = Regex.Escape(pieces[i]);
        return new Regex(@"(?<!\d)(?:" + string.Join("|", pieces) + @")(?!\d)", ignoreCase ? RegexOptions.IgnoreCase : RegexOptions.None);
    }

    public static string Collapse(string text) => Regex.Replace(text, @"\s+", " ");
}
