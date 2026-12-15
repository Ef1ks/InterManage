using System;
using System.Globalization;
using System.Reflection;
using System.Runtime.InteropServices;

namespace Intermanage.AutoJob;

/// <summary>
/// Późne wiązanie obiektów COM (strony IE, Excel) przez IDispatch, jak obiekty COM w AutoHotkey. Każdy odczyt może
/// rzucić wyjątek, gdy strona się przeładowuje; wersje bez „Try” zostawiają decyzję wywołującemu. Strony nowego okna
/// Mercalys (WebView2) to IPageObject z Ui.cs i idą tą samą drogą.
/// </summary>
static class Com
{
    /// <summary>
    /// Język wywołań IDispatch. Excel odrzuca język neutralny (LCID 127) błędem 0x80028018 („Biblioteka w starym
    /// formacie”), więc wywołania idą z en-US (1033), który Excel przyjmuje zawsze; stronom IE język jest obojętny.
    /// </summary>
    static readonly CultureInfo CallCulture = CultureInfo.GetCultureInfo("en-US");

    public static object? Get(object? target, string name, params object[] args)
    {
        if (target == null)
            throw new COMException("Brak obiektu przy odczycie " + name);
        if (target is IPageObject page)
            return page.Get(name);
        return target.GetType().InvokeMember(name, BindingFlags.GetProperty, null, target, args.Length == 0 ? null : args, CallCulture);
    }

    public static object? TryGet(object? target, string name)
    {
        if (target == null)
            return null;
        try { return Get(target, name); }
        catch { return null; }
    }

    public static void Set(object target, string name, object? value)
    {
        if (target is IPageObject page)
            page.Set(name, value);
        else
            target.GetType().InvokeMember(name, BindingFlags.SetProperty, null, target, new[] { value }, CallCulture);
    }

    public static object? Call(object? target, string name, params object?[] args)
    {
        if (target == null)
            throw new COMException("Brak obiektu przy wywołaniu " + name);
        if (target is IPageObject page)
            return page.Call(name, args);
        return target.GetType().InvokeMember(name, BindingFlags.InvokeMethod, null, target, args, CallCulture);
    }

    /// <summary>
    /// Element kolekcji Office (Workbooks(1), Worksheets(1)): Item to tam właściwość z indeksem, a samo wywołanie metody
    /// Excel odrzuca, więc idzie jako odczyt właściwości i metoda naraz, jak w AutoHotkey i VBScript.
    /// </summary>
    public static object? Index(object? collection, object index)
    {
        if (collection == null)
            throw new COMException("Brak kolekcji przy odczycie elementu");
        return collection.GetType().InvokeMember("Item", BindingFlags.InvokeMethod | BindingFlags.GetProperty, null, collection,
            new[] { index }, CallCulture);
    }

    /// <summary>Element kolekcji DOM (item(i) od zera).</summary>
    public static object? Item(object? collection, int index) => Call(collection, "item", index);

    public static int Length(object? collection)
    {
        try { return Convert.ToInt32(Get(collection, "length"), CultureInfo.InvariantCulture); }
        catch { return 0; }
    }

    /// <summary>
    /// Właściwość jako tekst, jak WebProp w player.ahk: pusta, gdy jej nie ma albo strona się przeładowuje.
    /// Prawda = "1", fałsz = "" (w AutoHotkey liczyła się tylko prawdziwość).
    /// </summary>
    public static string Str(object? target, string name) => Text(TryGet(target, name));

    public static string Text(object? value) => value switch
    {
        null => "",
        DBNull => "",
        bool b => b ? "1" : "",
        double d => d.ToString(CultureInfo.InvariantCulture),
        _ => Convert.ToString(value, CultureInfo.InvariantCulture) ?? ""
    };

    public static bool Truthy(object? target, string name)
    {
        var value = TryGet(target, name);
        return value switch
        {
            null => false,
            bool b => b,
            string s => s != "" && s != "0",
            _ => NonZero(value)
        };
    }

    static bool NonZero(object value)
    {
        try { return Convert.ToDouble(value, CultureInfo.InvariantCulture) != 0; }
        catch { return true; }
    }

    public static bool IsObject(object? value) => value is IPageObject || (value != null && Marshal.IsComObject(value));
}
