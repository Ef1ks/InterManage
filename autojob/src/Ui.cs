using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Automation;

namespace Intermanage.AutoJob;

/// <summary>Obiekt udający obiekt strony IE: Com.Get/Set/Call trafiają tu zamiast do COM.</summary>
interface IPageObject
{
    object? Get(string name);
    void Set(string name, object? value);
    object? Call(string name, object?[] args);
}

/// <summary>Kolekcja DOM (length, item).</summary>
sealed class UiList : IPageObject
{
    readonly List<UiNode> items;

    public UiList(IEnumerable<UiNode> items) => this.items = items.ToList();

    public object? Get(string name) => name == "length" ? items.Count : throw new MissingMemberException("Brak właściwości " + name);

    public void Set(string name, object? value) => throw new MissingMemberException("Brak właściwości " + name);

    public object? Call(string name, object?[] args)
    {
        if (name != "item")
            throw new MissingMemberException("Brak metody " + name);
        var index = Convert.ToInt32(args[0]);
        return index >= 0 && index < items.Count ? items[index] : null;
    }
}

/// <summary>Pozycje listy rozwijanej: dostępność zna tylko napis, więc value i innerText to ten sam tekst.</summary>
sealed class UiOptions : IPageObject
{
    readonly List<string> names;

    public UiOptions(List<string> names) => this.names = names;

    public object? Get(string name) => name == "length" ? names.Count : throw new MissingMemberException("Brak właściwości " + name);

    public void Set(string name, object? value) => throw new MissingMemberException("Brak właściwości " + name);

    public object? Call(string name, object?[] args)
    {
        if (name != "item")
            throw new MissingMemberException("Brak metody " + name);
        var index = Convert.ToInt32(args[0]);
        return index >= 0 && index < names.Count ? new UiOption(names[index]) : null;
    }
}

sealed class UiOption : IPageObject
{
    readonly string text;

    public UiOption(string text) => this.text = text;

    public object? Get(string name) => name switch
    {
        "value" or "innerText" or "text" => text,
        "tagName" => "OPTION",
        _ => throw new MissingMemberException("Brak właściwości " + name)
    };

    public void Set(string name, object? value) => throw new MissingMemberException("Brak właściwości " + name);

    public object? Call(string name, object?[] args) => throw new MissingMemberException("Brak metody " + name);
}

/// <summary>Położenie elementu (getBoundingClientRect), we współrzędnych ekranu: kod porównuje tylko elementy między sobą.</summary>
sealed class UiBox : IPageObject
{
    readonly System.Windows.Rect box;

    public UiBox(System.Windows.Rect box) => this.box = box;

    public object? Get(string name) => name switch
    {
        "top" => box.Top,
        "left" => box.Left,
        "bottom" => box.Bottom,
        "right" => box.Right,
        _ => throw new MissingMemberException("Brak właściwości " + name)
    };

    public void Set(string name, object? value) => throw new MissingMemberException("Brak właściwości " + name);

    public object? Call(string name, object?[] args) => throw new MissingMemberException("Brak metody " + name);
}

/// <summary>
/// Element strony w nowym oknie Mercalys (WebView2, od 12.2026), czytany przez dostępność Windows (UI Automation), bez
/// portów i bez zmian w uruchamianiu Mercalys. Ma te nazwy właściwości strony IE, których używa odtwarzacz (id, value,
/// innerText, cells…), więc polecenia WEB* działają na obu oknach tak samo.
///
/// Czego tu nie ma: kodu strony (onclick, outerHTML), atrybutu name i elementów ukrytych. Wiersz i komórkę poznajemy po
/// budowie, a wiersz siatki po tym, że da się go kliknąć i stoi w tabeli z id.
/// </summary>
sealed class UiNode : IPageObject
{
    readonly AutomationElement element;
    readonly ControlType type;
    readonly List<UiNode> children = new();
    UiNode? parent;
    UiNode root = null!;
    List<UiNode>? nodes;
    int index;

    UiNode(AutomationElement element)
    {
        this.element = element;
        type = element.Cached.ControlType;
        Id = element.Cached.AutomationId ?? "";
        Name = element.Cached.Name ?? "";
        ClassName = element.Cached.ClassName ?? "";
        Key = string.Join(".", element.GetRuntimeId());
    }

    public string Id { get; }
    public string Name { get; }
    public string ClassName { get; }
    /// <summary>Numer elementu nadany przez przeglądarkę: ten sam, dopóki strona się nie przeładuje.</summary>
    public string Key { get; }
    public IntPtr Window { get; private set; }
    /// <summary>Numer strony komunikatu, w którym stoi ta strona (ramka Dialog…); "" = zwykła strona Mercalys.</summary>
    public string DialogKey { get; private set; } = "";
    /// <summary>Ramka na stronie nadrzędnej, w której stoi ta strona.</summary>
    public UiNode? Frame { get; private set; }
    public UiNode? Parent => parent;
    public IReadOnlyList<UiNode> Children => children;
    /// <summary>Wszystkie elementy strony w kolejności dokumentu (bez stron w ramkach).</summary>
    public IReadOnlyList<UiNode> All => root.nodes!;

    // --- Odczyt okna ---

    static readonly CacheRequest Request = BuildRequest();

    static CacheRequest BuildRequest()
    {
        // Surowy widok: w zwykłym nie ma tabel i wierszy Mercalys.
        var request = new CacheRequest { TreeScope = TreeScope.Subtree, TreeFilter = System.Windows.Automation.Automation.RawViewCondition };
        foreach (var property in new[]
        {
            AutomationElement.ControlTypeProperty, AutomationElement.AutomationIdProperty, AutomationElement.NameProperty,
            AutomationElement.ClassNameProperty, AutomationElement.IsEnabledProperty, AutomationElement.IsPasswordProperty,
            AutomationElement.HelpTextProperty, AutomationElement.BoundingRectangleProperty, AutomationElement.RuntimeIdProperty,
            AutomationElement.IsInvokePatternAvailableProperty, ValuePattern.ValueProperty, TogglePattern.ToggleStateProperty,
            SelectionItemPattern.IsSelectedProperty
        })
            request.Add(property);
        return request;
    }

    /// <summary>Strony wszystkich ramek okna, każda jako osobny dokument, w kolejności jak w IE (najpierw strona z ramkami).</summary>
    public static List<UiNode> Documents(IntPtr hwnd)
    {
        var pages = new List<UiNode>();
        var controls = Win.Children(hwnd);
        controls.Insert(0, hwnd);
        foreach (var control in controls)
        {
            if (Win.ClassName(control) != "Chrome_RenderWidgetHostHWND" || !Win.Visible(control))
                continue;
            try
            {
                var top = AutomationElement.FromHandle(control).GetUpdatedCache(Request);
                Collect(top, null, hwnd, pages);
            }
            catch (ElementNotAvailableException) { }
            catch (COMException) { }
            catch (InvalidOperationException) { }
        }
        foreach (var page in pages)
            if (Loading.Seen(page.Key, page.nodes!.Count))
                UiTrace.Add("wczytana nowa strona " + page.Address);
        return pages;
    }

    static void Collect(AutomationElement source, UiNode? owner, IntPtr hwnd, List<UiNode> pages)
    {
        UiNode? node = null;
        if (source.Cached.ControlType == ControlType.Document && source.Cached.AutomationId == "RootWebArea")
        {
            node = new UiNode(source) { Window = hwnd };
            node.root = node;
            node.nodes = new List<UiNode> { node };
            node.Frame = owner;
            if (owner != null)
                node.DialogKey = owner.root.DialogKey != "" ? owner.root.DialogKey
                    : owner.InDialogFrame || IsDialogAddress(node.Address) ? node.Key : "";
            pages.Add(node);
        }
        else if (owner != null)
        {
            node = new UiNode(source) { Window = hwnd, parent = owner, root = owner.root, index = owner.root.nodes!.Count };
            owner.children.Add(node);
            owner.root.nodes.Add(node);
        }
        foreach (AutomationElement child in source.CachedChildren)
            Collect(child, node, hwnd, pages);
    }

    /// <summary>
    /// Dostępność nie mówi, czy strona już się wczytała. Uznajemy ją za wczytaną, gdy przez 250 ms ma tyle samo elementów.
    /// Ten sam numer strony znaczy też, że się nie przeładowała (znacznik przeładowania).
    /// </summary>
    static class Loading
    {
        static readonly Dictionary<string, (int Count, long Since)> Pages = new();
        static readonly HashSet<string> Marked = new();

        /// <summary>Zapisuje liczbę elementów strony; prawda, gdy to strona widziana pierwszy raz (wczytana albo przeładowana).</summary>
        public static bool Seen(string key, int count)
        {
            lock (Pages)
            {
                if (Pages.Count > 2000)
                    Pages.Clear();
                var known = Pages.TryGetValue(key, out var page);
                if (!known || page.Count != count)
                    Pages[key] = (count, Now);
                return !known;
            }
        }

        public static bool Done(string key)
        {
            lock (Pages)
                return Pages.TryGetValue(key, out var known) && known.Count > 1 && Now - known.Since >= 250;
        }

        public static void Mark(string key, bool value)
        {
            lock (Pages)
            {
                if (value)
                    Marked.Add(key);
                else
                    Marked.Remove(key);
            }
        }

        public static bool IsMarked(string key)
        {
            lock (Pages)
                return Marked.Contains(key);
        }

        static long Now => System.Diagnostics.Stopwatch.GetTimestamp() * 1000 / System.Diagnostics.Stopwatch.Frequency;
    }

    // --- Budowa strony ---

    /// <summary>Ramka komunikatu: Mercalys wstawia ją do strony w bloku DialogAlertContainer (ramka DialogAlertFrame).</summary>
    bool InDialogFrame
    {
        get
        {
            for (var node = this; node != null; node = node.parent)
            {
                if (node.Id.StartsWith("Dialog", StringComparison.OrdinalIgnoreCase))
                    return true;
            }
            return false;
        }
    }

    /// <summary>Strona komunikatu po adresie, gdy Mercalys wstawi ją w ramkę o innym id (BoiteAlerte, BoiteConfirmation, DialogAlert).</summary>
    static bool IsDialogAddress(string address)
    {
        var page = address.Split('?')[0];
        page = page.Substring(page.LastIndexOf('/') + 1);
        return Ahk.StartsWith(page, "Boite") || Ahk.StartsWith(page, "DialogAlert");
    }

    /// <summary>Krzyżyk ramki komunikatu (przycisk „×” w jej pasku tytułu); null, gdy go nie ma.</summary>
    public UiNode? DialogCross()
    {
        var box = Frame;
        while (box?.parent != null && box.parent.Id.StartsWith("Dialog", StringComparison.OrdinalIgnoreCase))
            box = box.parent;
        return box?.Descendants().FirstOrDefault(node => node.type == ControlType.Button && node.Name.Trim() == "×");
    }

    bool IsContainer => type == ControlType.Group || type == ControlType.DataItem || type == ControlType.Custom || type == ControlType.HeaderItem
        || type == ControlType.Header;

    public bool Invokable => Cached(AutomationElement.IsInvokePatternAvailableProperty) is true;

    /// <summary>Wiersz tabeli: same komórki w środku. Zwykły blok z blokami też tak wygląda, więc listy sprawdzają jeszcze liczbę komórek.</summary>
    public bool IsRow => IsContainer && parent != null && children.Count > 0 && children.All(child => child.IsContainer)
        && (children.Count > 1 || type == ControlType.DataItem);

    /// <summary>Wiersz danych siatki Mercalys: klikany wiersz w tabeli z id. Nagłówek nie jest klikany.</summary>
    public bool IsGridRow => IsRow && Invokable && GridName != "";

    /// <summary>Id tabeli, w której stoi wiersz (między nimi może być tbody bez id).</summary>
    public string GridName
    {
        get
        {
            var table = parent;
            if (table != null && table.Id == "" && table.parent != null && table.type != ControlType.Document)
                table = table.parent;
            return table == null || table == root ? "" : table.Id;
        }
    }

    string TagName
    {
        get
        {
            if (this == root)
                return "BODY";
            if (type == ControlType.Hyperlink)
                return "A";
            if (type == ControlType.Button || type == ControlType.Edit || type == ControlType.CheckBox || type == ControlType.RadioButton)
                return "INPUT";
            if (type == ControlType.ComboBox)
                return "SELECT";
            if (type == ControlType.ListItem && parent?.type == ControlType.List && parent.parent?.type == ControlType.ComboBox)
                return "OPTION";
            if (type == ControlType.Image)
                return "IMG";
            if (type == ControlType.Table || type == ControlType.DataGrid)
                return "TABLE";
            if (IsRow)
                return "TR";
            if (parent != null && parent.IsRow)
                return "TD";
            if (children.Count > 0 && children.All(child => child.IsRow))
                return "TABLE";
            return type == ControlType.Text ? "SPAN" : "DIV";
        }
    }

    string InputType => type == ControlType.Button ? "submit" : type == ControlType.CheckBox ? "checkbox" : type == ControlType.RadioButton ? "radio"
        : type == ControlType.Edit ? (Cached(AutomationElement.IsPasswordProperty) is true ? "password" : "text") : "";

    object? Cached(AutomationProperty property)
    {
        var value = element.GetCachedPropertyValue(property, true);
        return value == AutomationElement.NotSupported ? null : value;
    }

    string Value
    {
        get
        {
            if (type == ControlType.Button)
                return Name;
            if (type == ControlType.Edit && Cached(AutomationElement.IsPasswordProperty) is true)
                return "";
            return type == ControlType.Hyperlink || this == root ? "" : Cached(ValuePattern.ValueProperty) as string ?? "";
        }
    }

    string Address => Cached(ValuePattern.ValueProperty) as string ?? "";

    bool Checked => Cached(TogglePattern.ToggleStateProperty) is ToggleState.On || Cached(SelectionItemPattern.IsSelectedProperty) is true;

    /// <summary>Tekst jak innerText: bez zawartości pól i bez opisów przycisków z obrazkiem.</summary>
    string InnerText
    {
        get
        {
            var text = new StringBuilder();
            AppendText(text);
            return text.ToString().Trim('\n');
        }
    }

    void AppendText(StringBuilder text)
    {
        if (type == ControlType.Text && children.Count == 0)
        {
            text.Append(Name);
            return;
        }
        if (type == ControlType.Button || type == ControlType.Edit || type == ControlType.ComboBox || type == ControlType.Image)
            return;
        var block = IsContainer || type == ControlType.ListItem;
        if (block && text.Length > 0 && text[text.Length - 1] != '\n')
            text.Append('\n');
        foreach (var child in children)
            child.AppendText(text);
        if (block && text.Length > 0 && text[text.Length - 1] != '\n')
            text.Append('\n');
    }

    IEnumerable<UiNode> Descendants()
    {
        foreach (var child in children)
        {
            yield return child;
            foreach (var inner in child.Descendants())
                yield return inner;
        }
    }

    // --- Działania ---

    /// <summary>
    /// Po wpisie strona przelicza pole albo się przeładowuje, więc klik chwilę czeka.
    /// </summary>
    const int AfterInputMs = 1500;
    static readonly System.Diagnostics.Stopwatch LastInput = new();

    public static void WaitAfterInput()
    {
        var left = LastInput.IsRunning ? AfterInputMs * Win.Slow - (int)LastInput.ElapsedMilliseconds : 0;
        LastInput.Reset();
        if (left > 0)
            Thread.Sleep(left);
    }

    /// <summary>
    /// Ramka przycisku Mercalys (btnB4_Valider_BoutonContainaire) dla jego pustego odnośnika (btnB4_Valider_LnkBouton), który
    /// podają makra. Pracownik też klika w ramkę.
    /// </summary>
    UiNode? ButtonFrame
    {
        get
        {
            const string link = "_LnkBouton";
            if (!Id.EndsWith(link, StringComparison.OrdinalIgnoreCase))
                return null;
            var id = Id.Substring(0, Id.Length - link.Length) + "_BoutonContainaire";
            for (var node = parent; node != null && node != root; node = node.parent)
            {
                if (Ahk.Eq(node.Id, id))
                    return node.Invokable ? node : null;
            }
            return null;
        }
    }

    /// <summary>Kliknięcie bez myszy. Element bez własnej akcji (napis, komórka) oddaje klik najbliższemu klikalnemu nad nim.</summary>
    public void Click()
    {
        if (ButtonFrame is { } frame)
        {
            frame.Click();
            return;
        }
        WaitAfterInput();
        UiTrace.Add("klik w " + Describe() + " na " + UiTrace.Page(root));
        if (element.TryGetCurrentPattern(TogglePattern.Pattern, out var toggle))
        {
            ((TogglePattern)toggle).Toggle();
            return;
        }
        if (type == ControlType.RadioButton && element.TryGetCurrentPattern(SelectionItemPattern.Pattern, out var select))
        {
            ((SelectionItemPattern)select).Select();
            return;
        }
        for (var node = this; node != null && node != root; node = node.parent)
        {
            if (node.element.TryGetCurrentPattern(InvokePattern.Pattern, out var invoke))
            {
                ((InvokePattern)invoke).Invoke();
                UiTrace.Add("klik przyjęty przez " + node.Describe());
                return;
            }
        }
        throw new InvalidOperationException("Elementu nie da się kliknąć przez dostępność: " + Describe());
    }

    [DllImport("user32.dll")] static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] static extern bool GetCursorPos(out Point point);
    [DllImport("user32.dll")] static extern void mouse_event(uint flags, uint x, uint y, uint data, UIntPtr extra);

    /// <summary>Dwuklik w pierwszą komórkę wiersza: dostępność go nie ma, więc prawdziwa mysz.</summary>
    public void DoubleClick() => Mouse(children.Count > 0 ? children[0] : this, 2);

    /// <summary>
    /// Klik prawdziwą myszą. Przyciski Mercalys to puste odnośniki bez wymiarów, więc klik idzie w środek najbliższego
    /// bloku, który widać (ramka przycisku z ikoną i napisem).
    /// </summary>
    public void MouseClick()
    {
        var target = this;
        while (target.parent != null && target.parent != root && !HasSize(target.element.Current.BoundingRectangle))
            target = target.parent;
        Mouse(target, 1);
    }

    static bool HasSize(System.Windows.Rect box) => !box.IsEmpty && box.Width >= 4 && box.Height >= 4;

    /// <summary>
    /// Tylko gdy w tym miejscu jest okno Mercalys, inaczej klik trafiłby w zasłaniający je program. Kursor wraca na
    /// swoje miejsce.
    /// </summary>
    void Mouse(UiNode target, int clicks)
    {
        if (!Win.Activate(Window, 2000))
            throw new InvalidOperationException("Okno Mercalys nie stało się aktywne.");
        if (target.element.TryGetCurrentPattern(ScrollItemPattern.Pattern, out var scroll))
        {
            try { ((ScrollItemPattern)scroll).ScrollIntoView(); } catch (InvalidOperationException) { }
            Thread.Sleep(200);
        }
        var box = target.element.Current.BoundingRectangle;
        if (!HasSize(box))
            throw new InvalidOperationException("Elementu nie widać na ekranie.");
        UiTrace.Add("mysz (" + clicks + ") w " + target.Describe() + " " + box + " na " + UiTrace.Page(root));
        GetCursorPos(out var previous);
        SetCursorPos((int)(box.Left + box.Width / 2), (int)(box.Top + box.Height / 2));
        try
        {
            if (Win.UnderMouse() != Window)
                throw new InvalidOperationException("Element zasłania inne okno.");
            Thread.Sleep(50);
            for (var i = 0; i < clicks; i++)
            {
                mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero);
                mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero);
            }
            Thread.Sleep(50);
        }
        finally
        {
            SetCursorPos(previous.X, previous.Y);
        }
    }

    /// <summary>
    /// Pozycja listy rozwijanej po napisie (kodu pozycji, value, dostępność nie podaje). Lista w Chromium nie przyjmuje
    /// wpisu, a jej pozycje są w drzewie dopiero po rozwinięciu. Nieznany napis niczego nie zmienia.
    /// </summary>
    void SelectOption(string value)
    {
        if (value == "" || CurrentValue() == value || !element.TryGetCurrentPattern(ExpandCollapsePattern.Pattern, out var pattern))
            return;
        var list = (ExpandCollapsePattern)pattern;
        if (!Win.Activate(Window, 2000))
            throw new InvalidOperationException("Okno Mercalys nie stało się aktywne.");
        list.Expand();
        try
        {
            for (var i = 0; i < 20 * Win.Slow; i++)
            {
                Thread.Sleep(50);
                var option = element.FindAll(TreeScope.Descendants, new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.ListItem))
                    .Cast<AutomationElement>().FirstOrDefault(item => Ahk.Eq((item.Current.Name ?? "").Trim(), value));
                if (option == null)
                    continue;
                if (option.TryGetCurrentPattern(InvokePattern.Pattern, out var invoke))
                    ((InvokePattern)invoke).Invoke();
                else if (option.TryGetCurrentPattern(SelectionItemPattern.Pattern, out var select))
                    ((SelectionItemPattern)select).Select();
                break;
            }
            Thread.Sleep(150);
        }
        finally
        {
            try
            {
                if (list.Current.ExpandCollapseState == ExpandCollapseState.Expanded)
                    list.Collapse();
            }
            catch (InvalidOperationException) { }
            catch (ElementNotAvailableException) { }
        }
        for (var i = 0; i < 20 * Win.Slow && CurrentValue() != value; i++)
            Thread.Sleep(50);
    }

    static readonly Dictionary<string, List<string>> KnownOptions = new();

    /// <summary>
    /// Napisy pozycji listy rozwijanej. W drzewie są dopiero po rozwinięciu, więc lista na chwilę się rozwija i zwija bez
    /// wyboru; wynik zostaje do przeładowania strony (lista dostaje wtedy nowy numer). Bez tego liczba stron etykiet
    /// wychodziła zawsze 1, także dla kilkuset stron.
    /// </summary>
    List<string> OptionNames()
    {
        lock (KnownOptions)
        {
            if (KnownOptions.TryGetValue(Key, out var known))
                return known;
        }
        var names = new List<string>();
        if (type != ControlType.ComboBox || !element.TryGetCurrentPattern(ExpandCollapsePattern.Pattern, out var pattern) || !Win.Activate(Window, 2000))
            return names;
        var list = (ExpandCollapsePattern)pattern;
        list.Expand();
        try
        {
            var before = -1;
            for (var i = 0; i < 30 * Win.Slow && (names.Count == 0 || names.Count != before); i++)
            {
                before = names.Count;
                Thread.Sleep(100);
                names = element.FindAll(TreeScope.Descendants, new PropertyCondition(AutomationElement.ControlTypeProperty, ControlType.ListItem))
                    .Cast<AutomationElement>().Select(item => (item.Current.Name ?? "").Trim()).ToList();
            }
        }
        finally
        {
            try
            {
                if (list.Current.ExpandCollapseState == ExpandCollapseState.Expanded)
                    list.Collapse();
            }
            catch (InvalidOperationException) { }
            catch (ElementNotAvailableException) { }
        }
        UiTrace.Add("pozycje listy " + Describe() + ": " + names.Count + (names.Count > 0 ? ", ostatnia: " + names[names.Count - 1] : ""));
        if (names.Count > 0)
        {
            lock (KnownOptions)
            {
                if (KnownOptions.Count > 500)
                    KnownOptions.Clear();
                KnownOptions[Key] = names;
            }
        }
        return names;
    }

    /// <summary>Wszystkie strony wszystkich okien programu: okienko listy może być osobnym oknem.</summary>
    static List<UiNode> ProgramPages(IntPtr window) =>
        Win.List("ahk_pid " + Win.Pid(window)).Where(hwnd => !UiDialog.Is(hwnd)).SelectMany(Documents).ToList();

    /// <summary>
    /// Pozycje listy własnej Mercalys (pole X_TxtBox ze strzałką X_ZoneClickable): klik w strzałkę i wszystko, co się po nim
    /// pojawiło i zaczyna się kodem z 1-2 cyfr (wiersz tabeli, pozycja listy, w ostateczności sam napis). Dawne okienko
    /// (createPopup) nie istnieje w nowym oknie, a jego następcy nie znamy z kodu strony, więc liczy się tylko to, co
    /// przybyło. Puste rows = nic nie odczytane; scan to wtedy cały opis okna z otwartą listą.
    /// </summary>
    public static List<string> DropDownRows(UiNode field, string prefix, Action<int> pause, out string scan)
    {
        scan = "";
        var window = field.Window;
        var before = new HashSet<string>(ProgramPages(window).SelectMany(page => page.All).Select(node => node.Key));
        Win.Activate(window, 2000);
        var arrow = field.All.FirstOrDefault(node => Ahk.Eq(node.Id, prefix + "_ZoneClickable"))
            ?? field.All.FirstOrDefault(node => Ahk.Eq(node.Id, prefix + "_Image1"));
        if (arrow == null)
        {
            scan = NoArrow + prefix + "_ZoneClickable.\n" + Html.ScanWindow(window, App.Version);
            return new List<string>();
        }
        try { arrow.Click(); }
        catch (InvalidOperationException) { arrow.MouseClick(); }
        var rows = new List<string>();
        for (var i = 0; i < 20 * Win.Slow; i++)
        {
            pause(400);
            var now = NewRows(ProgramPages(window), before, field.Id);
            if (now.Count > 0 && now.SequenceEqual(rows))
                break;
            rows = now;
        }
        if (rows.Count == 0)
            scan = string.Join("\n\n", Win.List("ahk_pid " + Win.Pid(window)).Where(hwnd => !UiDialog.Is(hwnd)).Select(hwnd => Html.ScanWindow(hwnd, App.Version)));
        UiTrace.Add("lista " + prefix + ": " + (rows.Count == 0 ? "nic nie odczytano" : string.Join(" ; ", rows.Select(row => Ahk.Left(row, 40)))));
        // Listę zamyka kursor albo wpis w polu. Drugi klik w strzałkę mógłby ją otworzyć od nowa, a Esc bywa skrótem Powrót.
        try { field.element.SetFocus(); } catch (Exception e) when (e is InvalidOperationException || e is ElementNotAvailableException) { }
        pause(500);
        if (rows.Count > 0 && NewRows(ProgramPages(window), before, field.Id).Count > 0)
            UiTrace.Add("lista " + prefix + " została otwarta");
        return rows;
    }

    /// <summary>Początek scan z DropDownRows, gdy pole nie ma strzałki (pusty wynik nic wtedy nie mówi o liście).</summary>
    public const string NoArrow = "Nie ma strzałki ";

    static List<string> NewRows(List<UiNode> pages, HashSet<string> before, string field)
    {
        var fresh = new List<UiNode>();
        foreach (var page in pages)
        {
            // Strona z polem przeładowana po kliku: wszystko na niej jest nowe, ale to nie pozycje listy.
            if (!before.Contains(page.Key) && page.All.Any(node => Ahk.Eq(node.Id, field)))
                continue;
            fresh.AddRange(page.All.Where(node => node != page && !before.Contains(node.Key)));
        }
        static string Line(UiNode node) => Ahk.Collapse((node.type == ControlType.ListItem && node.InnerText == "" ? node.Name : node.InnerText).Trim());
        static bool HasCode(string text) => Regex.IsMatch(text, @"^0*\d{1,2}(?![\d/,.:%])");
        var rows = fresh.Where(node => (node.IsRow && !node.Descendants().Any(inner => inner.IsRow)) || node.type == ControlType.ListItem)
            .Select(Line).Where(HasCode).Distinct().ToList();
        return rows.Count > 0 ? rows
            : fresh.Where(node => node.type == ControlType.Text && node.children.Count == 0).Select(node => Ahk.Collapse(node.Name.Trim()))
                .Where(HasCode).Distinct().ToList();
    }

    void SetValue(string value)
    {
        UiTrace.Add("wpis \"" + (Cached(AutomationElement.IsPasswordProperty) is true ? "***" : value) + "\" w " + Describe());
        if (type == ControlType.ComboBox)
        {
            SelectOption(value);
            return;
        }
        if (!element.TryGetCurrentPattern(ValuePattern.Pattern, out var pattern))
            throw new InvalidOperationException("Pola nie da się wypełnić: " + Describe());
        ((ValuePattern)pattern).SetValue(value);
        // Wartość idzie do strony w tle; wywołujący od razu sprawdza, czy pole ją przyjęło.
        for (var i = 0; i < 20 * Win.Slow && CurrentValue() != value; i++)
            Thread.Sleep(50);
    }

    string CurrentValue()
    {
        try { return element.TryGetCurrentPattern(ValuePattern.Pattern, out var pattern) ? ((ValuePattern)pattern).Current.Value : ""; }
        catch (ElementNotAvailableException) { return ""; }
    }

    /// <summary>Pole tylko do odczytu: dostępność ma to osobno od wyłączonego.</summary>
    bool ReadOnly
    {
        get
        {
            try { return element.TryGetCurrentPattern(ValuePattern.Pattern, out var pattern) && ((ValuePattern)pattern).Current.IsReadOnly; }
            catch (ElementNotAvailableException) { return false; }
        }
    }

    bool valueChanged;

    // --- Właściwości strony IE ---

    public object? Get(string name)
    {
        switch (name)
        {
            case "id": return Id;
            case "tagName": return TagName;
            case "className": return ClassName;
            case "type": return InputType;
            case "value": return valueChanged ? CurrentValue() : Value;
            case "href": return type == ControlType.Hyperlink ? Address : "";
            case "URL": return Address;
            case "innerText": return InnerText;
            case "alt": return type == ControlType.Button || type == ControlType.Image ? Name : "";
            case "title": return Cached(AutomationElement.HelpTextProperty) as string ?? "";
            case "checked": return Checked;
            case "disabled": return !(Cached(AutomationElement.IsEnabledProperty) is true);
            case "readOnly": return ReadOnly;
            case "parentElement":
            case "parentNode": return parent;
            case "cells": return new UiList(children.Where(child => child.IsContainer));
            case "all": return new UiList(All.Skip(1));
            case "options": return new UiOptions(OptionNames());
            case "sourceIndex": return index;
            case "uniqueID": return Key;
            case "outerHTML": return Describe();
            case "readyState": return Loading.Done(root.Key) ? "complete" : "loading";
            case "body": return root;
            case "activeElement": return All.FirstOrDefault(node => node != root && node.HasFocus());
            // Atrybuty, których dostępność nie podaje.
            case "name":
            case "maxLength":
            case "currentStyle": return null;
            default: throw new MissingMemberException("Dostępność nie podaje właściwości " + name);
        }
    }

    bool HasFocus()
    {
        try { return element.Current.HasKeyboardFocus; }
        catch (ElementNotAvailableException) { return false; }
    }

    public void Set(string name, object? value)
    {
        LastInput.Restart();
        if (name != "value")
            throw new MissingMemberException("Dostępność nie zmienia właściwości " + name);
        SetValue(Com.Text(value));
        valueChanged = true;
    }

    public object? Call(string name, object?[] args)
    {
        switch (name)
        {
            case "getElementById":
                var id = Com.Text(args[0]);
                return id == "" ? null : All.FirstOrDefault(node => node != root && Ahk.Eq(node.Id, id));
            case "getElementsByTagName":
                var tag = Com.Text(args[0]).ToUpperInvariant();
                return new UiList((this == root ? All.Skip(1) : Descendants()).Where(node => node.TagName == tag));
            case "getBoundingClientRect":
                return new UiBox(element.Current.BoundingRectangle);
            case "click":
                Click();
                return null;
            case "focus":
                // Za chwilę pójdą tu klawisze (WEBKEY).
                LastInput.Restart();
                element.SetFocus();
                return null;
            case "setAttribute" when Com.Text(args[0]) == "macroMark":
                Loading.Mark(root.Key, true);
                return null;
            case "getAttribute" when Com.Text(args[0]) == "macroMark":
                return Loading.IsMarked(root.Key) ? "1" : null;
            default:
                throw new MissingMemberException("Dostępność nie ma metody " + name);
        }
    }

    /// <summary>
    /// Wygląd wiersza: klasa, kolory pierwszego napisu i obrazki. Mercalys zaznacza wiersz kolorem, a nie klasą ani
    /// niczym innym, co podawałaby dostępność.
    /// </summary>
    public string Look()
    {
        var look = new StringBuilder(ClassName);
        var inside = Descendants().ToList();
        foreach (var image in inside.Where(node => node.type == ControlType.Image))
            look.Append("|obraz ").Append(image.Name);
        var label = inside.FirstOrDefault(node => node.type == ControlType.Text && Ahk.Trim(node.Name.Replace('\u00A0', ' ')) != "");
        try
        {
            if (label != null && label.element.TryGetCurrentPattern(TextPattern.Pattern, out var pattern))
            {
                var range = ((TextPattern)pattern).DocumentRange;
                look.Append("|tło ").Append(Colour(range.GetAttributeValue(TextPattern.BackgroundColorAttribute)))
                    .Append("|tekst ").Append(Colour(range.GetAttributeValue(TextPattern.ForegroundColorAttribute)));
            }
        }
        catch (InvalidOperationException) { }
        catch (ElementNotAvailableException) { }
        return look.ToString();
    }

    static string Colour(object value) => value is int colour ? (colour & 0xFFFFFF).ToString("X6") : "?";

    // --- Opis do skanu i błędów ---

    public int Count => root.nodes!.Count;

    /// <summary>Zwykły wpis z makra: opcjonalne ^a, sam tekst i na końcu najwyżej klawisze Tab albo Enter.</summary>
    static readonly Regex PlainEntry = new(@"^(?:\^a)?(?<text>[^\^+!#{}]+)(?<end>(?:\{(?:Tab|Enter)\})*)$", RegexOptions.IgnoreCase);

    /// <summary>
    /// Klawisze w polu nowego okna. Tekst sprawdzamy, zanim pójdzie Tab albo Enter: na Mercalysie data 151226 weszła jako
    /// 1551226 (15.12.2026), a tak samo podwojony znak w kodzie albo cenie byłby groźny. Zły wpis poprawiamy: drugi raz
    /// klawiszami, potem przez dostępność, a gdy i to nie pomoże, makro staje bez zatwierdzania pola.
    /// </summary>
    public string TypeKeys(string keys)
    {
        var entry = PlainEntry.Match(keys);
        if (!entry.Success || Cached(AutomationElement.IsPasswordProperty) is true)
        {
            Typing.Send(keys);
            TraceKeys(keys);
            return "";
        }
        return Enter(entry.Groups["text"].Value, keys.StartsWith("^a", StringComparison.OrdinalIgnoreCase), entry.Groups["end"].Value, SameEntry);
    }

    /// <summary>Pole, do którego pisze się klawiszami (nie lista rozwijana).</summary>
    public bool IsTextField => type == ControlType.Edit && !(Cached(AutomationElement.IsPasswordProperty) is true);

    /// <summary>
    /// WEBSET w polu tekstowym: klawisze i wyjście Tabem, jak pracownik. Po samej zmianie wartości Mercalys nie wie o wpisie
    /// do chwili wyjścia z pola: pierwszy klik w „Zatwierdź” tylko przeładowywał stronę (15.12.2026).
    /// </summary>
    public string EnterText(string value) => Enter(value, true, "{Tab}", (shown, text) => shown == text);

    /// <summary>
    /// Wpis przerwany, bo pole zniknęło albo oddało kursor, zanim poszedł Tab albo Enter. Nic nie zostało zatwierdzone, więc
    /// po wczytaniu strony można pisać od nowa w tym samym polu nowej strony (korekta bonu 1152600, 31.12.2026: Mercalys
    /// przeładował wiersz po numerze bonu dopiero w trakcie wpisywania kodu artykułu).
    /// </summary>
    public bool LostField { get; private set; }

    /// <summary>Wartości pozostałych pól tekstowych strony sprzed wpisu, po id.</summary>
    public Dictionary<string, string> OtherFields()
    {
        var fields = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var node in All)
        {
            if (node != this && node.IsTextField && node.Id != "" && !Ahk.Eq(node.Id, Id))
                fields[node.Id] = node.Value;
        }
        return fields;
    }

    /// <summary>
    /// Pole, do którego trafiła część przerwanego wpisu: jego wartość się zmieniła i jest kawałkiem wpisu. "" = nie ma
    /// takiego. Zera nie liczymy, bo puste pola liczbowe Mercalys same pokazują 0,00.
    /// </summary>
    public string StrayField(Dictionary<string, string> before, string keys)
    {
        var entry = PlainEntry.Match(keys);
        var text = entry.Success ? entry.Groups["text"].Value : keys;
        foreach (var field in OtherFields())
        {
            var value = Regex.Replace(field.Value.Trim(), @",0+$", "");
            if (Regex.IsMatch(value, "[^0]") && text.IndexOf(value, StringComparison.OrdinalIgnoreCase) >= 0
                && !(before.TryGetValue(field.Key, out var earlier) && earlier == field.Value))
                return field.Key;
        }
        return "";
    }

    string Enter(string text, bool replace, string end, Func<string, string, bool> same)
    {
        LostField = false;
        var shown = "";
        for (var attempt = 1; attempt <= 3; attempt++)
        {
            // Pola z kursorem nie ustawiamy drugi raz: na Mercalysie kursor wtedy z niego wychodził (strona sprawdza datę).
            if (attempt > 1 && (!Win.Activate(Window, 2000) || !HasFocus() && !TryFocus()))
            {
                LostField = true;
                return "Pole " + Describe() + " straciło kursor przy poprawianiu wpisu \"" + text + "\".";
            }
            if (attempt == 3)
                SetValue(text);
            else
            {
                if (replace || attempt > 1)
                    Typing.Send(text == "" ? "^a{Del}" : "^a");
                Typing.SendText(text);
            }
            for (var i = 0; i < 20 * Win.Slow; i++)
            {
                shown = CurrentValue();
                if (same(shown, text))
                    break;
                Thread.Sleep(50);
            }
            UiTrace.Add("klawisze " + text + " w " + Describe() + ", próba " + attempt + ", " + Typing.Method + ", teraz w polu: [" + shown + "]");
            if (!same(shown, text))
                continue;
            if (end != "")
            {
                Typing.Send(end);
                UiTrace.Add("klawisze " + end);
            }
            LastInput.Restart();
            return "";
        }
        return "W pole " + Describe() + " zamiast \"" + text + "\" weszło \"" + shown + "\". Pole nie zostało zatwierdzone.";
    }

    bool TryFocus()
    {
        try
        {
            element.SetFocus();
            Thread.Sleep(100);
            return HasFocus();
        }
        catch { return false; }
    }

    /// <summary>Strona może sama dopisać kreski daty, zmienić kropkę na przecinek i wielkość liter; cyfry muszą być te same.</summary>
    static bool SameEntry(string shown, string text)
    {
        static string Plain(string value) => Regex.Replace(value, @"[\s/_]", "").Replace('.', ',').ToUpperInvariant();
        return Plain(shown) == Plain(text);
    }

    /// <summary>Klawisze w polu do przebiegu makra; hasła i logowania nie zapisujemy.</summary>
    public void TraceKeys(string keys) =>
        UiTrace.Add("klawisze " + (Cached(AutomationElement.IsPasswordProperty) is true ? "***" : keys) + " w " + Describe() + ", teraz w polu: ["
            + (Cached(AutomationElement.IsPasswordProperty) is true ? "***" : CurrentValue()) + "]");

    string Describe()
    {
        var kind = type.ProgrammaticName.Replace("ControlType.", "");
        var line = new StringBuilder("<").Append(TagName.ToLowerInvariant()).Append(' ').Append(kind);
        if (Id != "")
            line.Append(" id=").Append(Id);
        if (ClassName != "")
            line.Append(" class=").Append(ClassName);
        if (Invokable)
            line.Append(" klik");
        if (!(Cached(AutomationElement.IsEnabledProperty) is true))
            line.Append(" wyłączony");
        if (Checked)
            line.Append(" zaznaczony");
        line.Append('>');
        var text = children.Count == 0 && type != ControlType.Edit ? Name : "";
        if (Value != "" && type != ControlType.Button)
            text += " [" + Value + "]";
        return line + Ahk.Left(text.Replace("\r", " ").Replace("\n", " "), 100);
    }

    /// <summary>Budowa strony z wcięciami, do dostosowania makr: po niej widać tabele, wiersze i komórki. Zawartość haseł pomijamy.</summary>
    public string Outline(int maxLines)
    {
        var text = new StringBuilder();
        var count = 0;
        Outline(text, 0, maxLines, ref count);
        if (count >= maxLines)
            text.Append("(ucięte)\n");
        return text.ToString();
    }

    void Outline(StringBuilder text, int depth, int maxLines, ref int count)
    {
        if (count >= maxLines)
            return;
        count++;
        text.Append(' ', depth).Append(Describe());
        if (IsGridRow)
            text.Append(" wygląd: ").Append(Look());
        text.Append('\n');
        foreach (var child in children)
            child.Outline(text, depth + 1, maxLines, ref count);
    }
}

/// <summary>
/// Potwierdzenie zaznaczenia wiersza siatki w nowym oknie. Ukrytego pola z numerem wiersza dostępność nie widzi, więc
/// patrzymy na wygląd: zaznaczony wiersz musi wyglądać inaczej niż wszystkie pozostałe. Za pierwszym razem sprawdzamy,
/// że ten wygląd to naprawdę zaznaczenie (a nie np. kolor co drugiego wiersza): klik w inny wiersz ma go zabrać, a
/// powrotny klik znów wyróżnić wiersz. Dokładnie tego samego odcienia nie wymagamy: na Mercalys (15.12.2026) wiersz po
/// powrotnym kliku wyglądał inaczej niż po pierwszym. Bez pewności makro staje, bo następny przycisk trafiłby w inną
/// dostawę.
/// </summary>
static class UiSelection
{
    const string Setting = "SelectedRowLooks";

    /// <summary>Sprawdzone wyglądy zaznaczenia, pamiętane na komputerze: miganie wiersza tylko za pierwszym razem.</summary>
    static readonly HashSet<string> Known = new(App.Setting(Setting).Split(new[] { '\n' }, StringSplitOptions.RemoveEmptyEntries));

    /// <summary>"" = wiersz jest zaznaczony, inaczej opis tego, co widać (do błędu makra).</summary>
    /// <param name="retry">Wiersz, który jest na liście, ale nie wygląda na zaznaczony (można kliknąć jeszcze raz); inaczej null.</param>
    public static string Confirm(UiNode clicked, string grid, Action<int> pause, out UiNode? retry)
    {
        retry = null;
        var text = Html.RowText(clicked);
        var first = Wait(clicked, text, grid, pause, state => state.Unique);
        if (first.Target == null)
            return "wiersz zniknął z listy";
        if (!first.Unique)
        {
            retry = first.Target;
            return "wygląda jak inne wiersze: " + first;
        }
        if (first.Other == null || Known.Contains(grid + first.Look))
            return "";
        first.Other.Click();
        var without = Wait(clicked, text, grid, pause, state => state.Look != first.Look);
        if (without.Target == null || without.Look == first.Look)
            return "klik w inny wiersz nie zmienił wyglądu: " + first;
        without.Target.Click();
        var again = Wait(clicked, text, grid, pause, state => state.Look != without.Look && state.Unique);
        if (again.Target == null || again.Look == without.Look || !again.Unique)
            return "po pierwszym kliku " + first + "; po kliku w inny wiersz " + without + "; po powrocie " + again;
        Known.Add(grid + first.Look);
        Known.Add(grid + again.Look);
        if (Known.Count <= 100)
            App.SaveSetting(Setting, string.Join("\n", Known));
        return "";
    }

    /// <summary>
    /// Ponowny klik w wiersz, którego poprzedni klik nie zaznaczył. Lista mogła się tymczasem przeładować, więc wiersz
    /// szukamy od nowa (po numerze elementu albo jednoznacznej treści).
    /// </summary>
    public static string ClickAgain(UiNode row, string grid, Action<int> pause, out UiNode? retry)
    {
        retry = null;
        var now = Read(row, Html.RowText(row), grid);
        if (now.Target == null)
            return "wiersz zniknął z listy";
        try { now.Target.Click(); }
        catch (Exception problem) when (problem is InvalidOperationException or ElementNotAvailableException)
        {
            // Strona przeładowała się między odczytem a klikiem: następna próba czyta listę od nowa.
            retry = now.Target;
            return "klik nieudany: " + problem.Message;
        }
        return Confirm(now.Target, grid, pause, out retry);
    }

    sealed class State
    {
        public UiNode? Target, Other;
        public string Look = "";
        public List<string> Others = new();

        public bool Unique => Target != null && !Others.Contains(Look);

        public bool Same(State? other) => other != null && Target != null && Look == other.Look && Others.SequenceEqual(other.Others);

        public override string ToString() => "[" + Look + "], inne wiersze: " + string.Join(", ", Others.Distinct().Take(4).Select(look => "[" + look + "]"));
    }

    /// <summary>Czeka do 2 s na stan z warunkiem, który utrzyma się przez dwa odczyty (kolor bywa w trakcie zmiany).</summary>
    static State Wait(UiNode clicked, string text, string grid, Action<int> pause, Func<State, bool> wanted)
    {
        State? last = null;
        for (var i = 0; ; i++)
        {
            pause(100);
            var now = Read(clicked, text, grid);
            if ((now.Target != null && wanted(now) && now.Same(last)) || i >= 20)
                return now;
            last = now;
        }
    }

    /// <summary>Wiersz po numerze elementu, a gdy lista się przeładowała, po treści (tylko jednoznacznej).</summary>
    static State Read(UiNode clicked, string text, string grid)
    {
        var rows = UiNode.Documents(clicked.Window).SelectMany(page => page.All)
            .Where(node => node.IsGridRow && Ahk.Eq(node.GridName, grid)).ToList();
        var target = rows.FirstOrDefault(row => row.Key == clicked.Key);
        if (target == null)
        {
            var same = rows.Where(row => Html.RowText(row) == text).ToList();
            target = same.Count == 1 ? same[0] : null;
        }
        var others = rows.Where(row => row != target).ToList();
        return new State
        {
            Target = target,
            Other = others.FirstOrDefault(),
            Look = target?.Look() ?? "",
            Others = others.Select(row => row.Look()).ToList()
        };
    }
}

/// <summary>
/// Komunikaty nowego okna Mercalys („Tak / Nie”, „Fermer”). W IE były osobnymi oknami i tak szukają ich makra (tytuł
/// „Les Mousquetaires”, klasa Internet Explorer_TridentDlgFrame). Teraz to ramka w stronie Mercalys, więc każda otwarta
/// dostaje zastępczy uchwyt z dawnym tytułem i klasą, a Win i Html obsługują go jak okno. Dzięki temu makra z serwera
/// działają na starym i nowym oknie bez zmian.
/// </summary>
static class UiDialog
{
    public const string Title = ":: MERCALYS - Les Mousquetaires ::";
    public const string ClassName = "Internet Explorer_TridentDlgFrame";

    /// <summary>Okna, w których szukamy komunikatów (zmienia to tylko test na makiecie).</summary>
    internal static string Program = "ahk_exe Mercalys.exe";

    static readonly object Gate = new();
    static readonly Dictionary<IntPtr, (IntPtr Window, string Key)> Handles = new();
    // Uchwyty okien Windows są parzyste i małe, więc nieparzyste numery z tego zakresu nie trafią w prawdziwe okno.
    static int next = 0x7E000001;

    public static bool Is(IntPtr hwnd)
    {
        if ((hwnd.ToInt64() & 1) == 0)
            return false;
        lock (Gate)
            return Handles.ContainsKey(hwnd);
    }

    /// <summary>Prawdziwe okno Mercalys, w którym stoi komunikat; inny uchwyt wraca bez zmian.</summary>
    public static IntPtr Window(IntPtr hwnd)
    {
        if ((hwnd.ToInt64() & 1) == 0)
            return hwnd;
        lock (Gate)
            return Handles.TryGetValue(hwnd, out var dialog) ? dialog.Window : hwnd;
    }

    /// <summary>Otwarte komunikaty wszystkich okien Mercalys.</summary>
    public static List<IntPtr> Open() => Win.List(Program).SelectMany(Open).ToList();

    public static List<IntPtr> Open(IntPtr window)
    {
        var found = new List<IntPtr>();
        var texts = new List<string>();
        foreach (var page in UiNode.Documents(window))
        {
            if (page.DialogKey != page.Key)
                continue;
            // Pusta ramka dopiero się wczytuje; komunikat wpisany skryptem w ramkę bez adresu ma już treść i przycisk.
            if ((Ahk.StartsWith(Html.Url(page), "about:") || Html.Url(page) == "")
                && (Html.BodyText(page).Trim() == "" || Html.ClickableElements(page).Count == 0))
                continue;
            found.Insert(0, HandleOf(window, page.Key));
            texts.Add(Uri.UnescapeDataString(Html.Url(page)) + " treść: " + Ahk.Collapse(Html.BodyText(page)));
        }
        UiTrace.Dialogs(window, texts);
        return found;
    }

    static IntPtr HandleOf(IntPtr window, string key)
    {
        lock (Gate)
        {
            foreach (var pair in Handles)
            {
                if (pair.Value.Window == window && pair.Value.Key == key)
                    return pair.Key;
            }
            var handle = new IntPtr(next);
            next += 2;
            Handles[handle] = (window, key);
            return handle;
        }
    }

    /// <summary>Strony okna bez komunikatów albo strony samego komunikatu.</summary>
    public static IEnumerable<object> Pages(IntPtr hwnd)
    {
        var key = "";
        lock (Gate)
        {
            if (Handles.TryGetValue(hwnd, out var dialog))
                (hwnd, key) = dialog;
        }
        return UiNode.Documents(hwnd).Where(page => page.DialogKey == key);
    }

    /// <summary>Nieudany odczyt okna (nic nie widać) to nie zamknięcie komunikatu, dopóki samo okno istnieje.</summary>
    public static bool IsOpen(IntPtr hwnd)
    {
        var window = Window(hwnd);
        if (!Win.Exists(window))
            return false;
        var key = "";
        lock (Gate)
            key = Handles[hwnd].Key;
        var pages = UiNode.Documents(window);
        return pages.Count == 0 || pages.Any(page => page.DialogKey == key);
    }

    /// <summary>Napis przycisku: tekst, a przy samej ikonie opis obrazka albo id.</summary>
    public static string Caption(object element)
    {
        foreach (var text in new[] { Com.Str(element, "value"), Com.Str(element, "innerText"), Com.Str(element, "title") }
            .Concat(Html.Tags(element, "img").Select(image => Com.Str(image, "alt"))).Concat(new[] { Com.Str(element, "id") }))
        {
            if (text.Trim() != "")
                return Ahk.Collapse(text.Trim());
        }
        return "(bez napisu)";
    }

    /// <summary>
    /// Przycisk zamknięcia zwykłego komunikatu, gdy nie nazywa się „Fermer”: Zamknij, OK albo jedyny przycisk. Pytanie
    /// (Tak / Nie) to nie zwykły komunikat, więc zwraca null.
    /// </summary>
    public static Found? CloseButton(List<object> docs)
    {
        var buttons = docs.Where(Html.PageLoaded).SelectMany(doc => Html.ClickableElements(doc).Select(element => new Found(doc, element))).ToList();
        if (IsQuestion(docs))
            return null;
        return buttons.FirstOrDefault(item => CloseNames.Any(name => Ahk.Eq(Caption(item.Element), name)))
            ?? (buttons.Count == 1 ? buttons[0] : null);
    }

    /// <summary>Przycisk zamknięcia po napisie, tylko na stronach komunikatów nowego okna; na pytaniu i zwykłej stronie null.</summary>
    public static Found? NamedCloseButton(List<object> docs)
    {
        var pages = docs.Where(doc => doc is UiNode { DialogKey: not "" }).ToList();
        if (pages.Count == 0 || IsQuestion(pages))
            return null;
        return pages.Where(Html.PageLoaded).SelectMany(doc => Html.ClickableElements(doc).Select(element => new Found(doc, element)))
            .FirstOrDefault(item => CloseNames.Any(name => Ahk.Eq(Caption(item.Element), name)));
    }

    static readonly string[] CloseNames = { "Fermer", "Zamknij", "OK", "Close" };

    public static bool IsQuestion(List<object> docs) =>
        new[] { "Oui", "Non", "Tak", "Nie" }.Any(name => Html.FindElements(docs, name).Count > 0);

    /// <summary>Krzyżyk w pasku komunikatu, jak zamknięcie dawnego okna.</summary>
    public static void Close(IntPtr hwnd)
    {
        try { Pages(hwnd).Cast<UiNode>().FirstOrDefault()?.DialogCross()?.Click(); }
        catch (InvalidOperationException) { }
        catch (ElementNotAvailableException) { }
    }
}

/// <summary>
/// Przebieg makra w nowym oknie Mercalys (kliknięcia, wpisy, komunikaty): przy błędzie makra ze Schowka i z polecenia
/// WEBTRACE trafia do Schowka, żeby było wiadomo, co odtwarzacz widział. Haseł nie zapisuje.
/// </summary>
static class UiTrace
{
    static readonly List<string> Lines = new();
    static readonly Dictionary<IntPtr, string> Shown = new();

    /// <summary>Opis okna z chwili błędu (np. z otwartą listą), dopisywany do przebiegu.</summary>
    public static string Scan = "";

    public static void Clear()
    {
        lock (Lines)
        {
            Scan = "";
            Lines.Clear();
            Shown.Clear();
        }
    }

    public static void Add(string line)
    {
        lock (Lines)
        {
            // Przy długim makrze ważny jest koniec, nie początek.
            if (Lines.Count >= 300)
                Lines.RemoveAt(0);
            Lines.Add(DateTime.Now.ToString("HH:mm:ss.fff") + " " + line);
        }
    }

    /// <summary>Zapisuje tylko zmianę otwartych komunikatów (z treścią), bo sprawdzane są co chwilę.</summary>
    public static void Dialogs(IntPtr window, List<string> texts)
    {
        var now = string.Join(" ; ", texts);
        lock (Lines)
        {
            Shown.TryGetValue(window, out var before);
            if ((before ?? "") == now)
                return;
            Shown[window] = now;
        }
        Add(now == "" ? "komunikat zamknięty" : "komunikat: " + now);
    }

    public static string Page(UiNode root) => Ahk.Left(Html.Url(root), 160) + (root.DialogKey != "" ? " (komunikat)" : "");

    /// <summary>Ostatnie wczytane strony i komunikaty nowego okna z przebiegu (bez czytania okna, więc od razu); "" = brak.</summary>
    public static string LastPages()
    {
        lock (Lines)
        {
            var pages = Lines.Where(line => line.Contains(" wczytana nowa strona ") || line.Contains(" komunikat")).ToList();
            return pages.Count == 0 ? "" : "\nOstatnie strony Mercalys:\n"
                + string.Join("\n", pages.Skip(Math.Max(0, pages.Count - 6)).Select(line => Ahk.Left(line, 250)));
        }
    }

    /// <summary>Przebieg i to, co widać teraz; "" = makro nie używało nowego okna.</summary>
    public static string Report()
    {
        string[] lines;
        lock (Lines)
            lines = Lines.ToArray();
        if (lines.Length == 0)
            return "";
        var report = new StringBuilder("Odtwarzacz w wersji " + App.Version + "\nPrzebieg:\n").Append(string.Join("\n", lines)).Append("\nTeraz ")
            .Append(DateTime.Now.ToString("HH:mm:ss.fff")).Append(":\n");
        foreach (var window in Win.List(UiDialog.Program))
        {
            foreach (var page in UiNode.Documents(window))
            {
                report.Append("- ").Append(Page(page)).Append(", elementy: ").Append(page.Count)
                    .Append(Html.PageLoaded(page) ? ", wczytana" : ", wczytuje się");
                if (page.DialogKey != "")
                    report.Append(", tekst: ").Append(Ahk.Collapse(Html.BodyText(page)));
                report.Append('\n');
            }
        }
        if (Scan != "")
            report.Append("\nOkno w chwili błędu:\n").Append(Scan);
        return report.ToString();
    }
}
