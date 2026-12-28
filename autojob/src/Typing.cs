using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace Intermanage.AutoJob;

/// <summary>
/// Klawisze w zapisie AutoHotkey z makr (np. "^a3{Enter}", "{Tab 2}") zamienione na SendKeys (SendInput, bez hooka).
/// Każdy klawisz osobno z przerwą 30 ms, jak SetKeyDelay 30 w player.ahk: Mercalys gubił szybko wpisane znaki.
/// SendText (ścieżki, hasło) pisze znaki dosłownie; znak spoza układu klawiatury idzie jako znak Unicode.
/// </summary>
static class Typing
{
    const int Delay = 30;

    [DllImport("user32.dll")] static extern short VkKeyScan(char c);
    [DllImport("user32.dll")] static extern uint SendInput(uint count, Input[] inputs, int size);

    [StructLayout(LayoutKind.Sequential)]
    struct Input
    {
        public uint Type;
        public KeyboardInput Ki;
        public uint Pad1; // unia INPUT ma rozmiar MOUSEINPUT (24 bajty w 32 bitach), klawiatura zajmuje 16
        public uint Pad2;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct KeyboardInput
    {
        public ushort Vk;
        public ushort Scan;
        public uint Flags;
        public uint Time;
        public IntPtr Extra;
    }

    const uint INPUT_KEYBOARD = 1;
    const uint KEYEVENTF_KEYUP = 0x0002;
    const uint KEYEVENTF_UNICODE = 0x0004;

    /// <summary>Jak SendKeys wysyłałby klawisze bez naszej zmiany (do przebiegu makra).</summary>
    public static readonly string Method;

    /// <summary>Jawny konstruktor: samo pole z wartością początkową mogłoby ustawić się dopiero po pierwszych klawiszach.</summary>
    static Typing() => Method = ForceSendInput();

    /// <summary>
    /// SendKeys z .NET Framework domyślnie próbuje najpierw hooka JournalPlayback, a SendInput bierze dopiero, gdy Windows
    /// hooka nie pozwala założyć. W nowym oknie Mercalys pojedyncze cyfry wchodziły dwa razy (151226 jako 1551226
    /// i 1512266, 15.12.2026), więc zawsze ma być SendInput. Ustawienie z app.config odpada: program to jeden plik exe.
    /// </summary>
    static string ForceSendInput()
    {
        try
        {
            const BindingFlags flags = BindingFlags.Static | BindingFlags.NonPublic;
            var type = typeof(SendKeys);
            type.GetMethod("LoadSendMethodFromConfig", flags)!.Invoke(null, null);
            type.GetMethod("TestHook", flags)!.Invoke(null, null);
            var hook = type.GetField("hookSupported", flags)!.GetValue(null) is true;
            var method = type.GetField("sendMethod", flags)!;
            method.SetValue(null, Enum.ToObject(Nullable.GetUnderlyingType(method.FieldType)!, 3)); // SendMethodTypes.SendInput
            return hook ? "SendInput (wcześniej hook)" : "SendInput (hook nieobsługiwany)";
        }
        catch (Exception e)
        {
            return "domyślnie (" + e.GetType().Name + ")";
        }
    }

    public static void Send(string ahk)
    {
        var caps = CapsLockOn();
        foreach (var key in Translate(ahk))
        {
            SendKeys.SendWait(caps ? ForCapsLock(key) : key);
            Thread.Sleep(Delay);
        }
    }

    public static void SendText(string text)
    {
        var caps = CapsLockOn();
        foreach (var c in text)
        {
            if (c == '\r')
                continue;
            if (c == '\n')
                SendKeys.SendWait("{ENTER}");
            else if (VkKeyScan(c) != -1)
                SendKeys.SendWait(Literal(caps ? SwapCase(c) : c));
            else
                SendUnicode(c);
            Thread.Sleep(Delay);
        }
    }

    /// <summary>
    /// Włączony Caps Lock odwraca wielkość liter wysłanych przez SendKeys („p:\…” zamiast „P:\…”), więc ścieżka CADBEZP
    /// w oknie wyboru pliku nie przechodziła sprawdzenia, a hasło Mercalys byłoby złe (14.12.2026). Przy włączonym Caps Lock
    /// wysyłamy litery z odwróconą wielkością, a Caps Lock zostaje, jak ustawił go pracownik. Czytamy tylko stan
    /// przełącznika (GetKeyState przez IsKeyLocked), nie GetAsyncKeyState (dla SentinelOne to keylogger).
    /// </summary>
    static bool CapsLockOn()
    {
        try { return Control.IsKeyLocked(Keys.CapsLock); }
        catch { return false; }
    }

    static char SwapCase(char c) =>
        char.IsUpper(c) ? char.ToLowerInvariant(c) : char.IsLower(c) ? char.ToUpperInvariant(c) : c;

    /// <summary>Sama litera bez Ctrl i Alt (z nimi skrót działa tak samo przy Caps Lock, np. ^a), też jako {a 3}.</summary>
    static string ForCapsLock(string key)
    {
        if (key.Length == 1)
            return SwapCase(key[0]).ToString();
        if (key.Length > 4 && key[0] == '{' && key[2] == ' ' && char.IsLetter(key[1]))
            return "{" + SwapCase(key[1]) + key.Substring(2);
        return key;
    }

    /// <summary>
    /// Puszcza Ctrl, Alt i Shift (lewe i prawe). Makro przerwane w pół klawisza (Esc albo .stop kończą proces) zostawiało
    /// wciśnięty modyfikator, więc Ctrl+C dawało Ctrl+Alt+C i kopiowanie, też przez AnyDeska, przestawało działać.
    /// Stanu klawiszy nie czytamy (GetAsyncKeyState to dla SentinelOne keylogger), a samo puszczenie bez wciśnięcia
    /// niczego nie robi.
    /// </summary>
    public static void ReleaseModifiers()
    {
        var keys = new ushort[] { 0xA0, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5 }; // VK_LSHIFT … VK_RMENU
        var inputs = new Input[keys.Length];
        for (var i = 0; i < keys.Length; i++)
            inputs[i] = new Input { Type = INPUT_KEYBOARD, Ki = new KeyboardInput { Vk = keys[i], Flags = KEYEVENTF_KEYUP } };
        try { SendInput((uint)inputs.Length, inputs, Marshal.SizeOf(typeof(Input))); }
        catch { }
    }

    /// <summary>Jeden znak dosłownie, bez wpływu układu klawiatury i Caps Lock (hasło w zwykłym oknie Windows).</summary>
    public static void SendCharacter(char c)
    {
        SendUnicode(c);
        Thread.Sleep(Delay);
    }

    static void SendUnicode(char c)
    {
        var inputs = new[]
        {
            new Input { Type = INPUT_KEYBOARD, Ki = new KeyboardInput { Scan = c, Flags = KEYEVENTF_UNICODE } },
            new Input { Type = INPUT_KEYBOARD, Ki = new KeyboardInput { Scan = c, Flags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP } }
        };
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf(typeof(Input)));
    }

    /// <summary>Lista klawiszy w zapisie SendKeys; wyjątek z opisem, gdy zapis nie jest obsługiwany (np. klawisz Windows).</summary>
    public static List<string> Translate(string ahk)
    {
        var keys = new List<string>();
        var modifiers = new StringBuilder();
        var i = 0;
        while (i < ahk.Length)
        {
            var c = ahk[i];
            switch (c)
            {
                case '^': modifiers.Append('^'); i++; continue;
                case '+': modifiers.Append('+'); i++; continue;
                case '!': modifiers.Append('%'); i++; continue;
                case '#': throw new FormatException("Klawisz Windows (#) nie jest obsługiwany: " + ahk);
            }
            string key;
            if (c == '{')
            {
                var end = ahk.IndexOf('}', i + 2); // {}} to znak }
                if (end < 0)
                    throw new FormatException("Brak zamknięcia } w klawiszach: " + ahk);
                key = Named(ahk.Substring(i + 1, end - i - 1));
                i = end + 1;
            }
            else
            {
                key = Literal(c);
                i++;
            }
            keys.Add(modifiers + key);
            modifiers.Clear();
        }
        if (modifiers.Length > 0)
            throw new FormatException("Modyfikator bez klawisza na końcu: " + ahk);
        return keys;
    }

    static string Literal(char c) => "+^%~(){}[]".IndexOf(c) >= 0 ? "{" + c + "}" : c.ToString();

    static string Named(string inside)
    {
        var parts = inside.Split(new[] { ' ' }, 2);
        var name = parts[0];
        var count = parts.Length > 1 && int.TryParse(parts[1].Trim(), out var n) ? n : 1;
        string key;
        if (name.Length == 1)
            key = Literal(name[0]);
        else
        {
            var upper = name.ToUpperInvariant();
            key = upper switch
            {
                "SPACE" => " ",
                "NUMPADENTER" => "{ENTER}",
                "ESCAPE" => "{ESC}",
                "DELETE" => "{DEL}",
                "BACKSPACE" => "{BS}",
                "INSERT" => "{INS}",
                "ENTER" or "TAB" or "ESC" or "DEL" or "BS" or "INS" or "UP" or "DOWN" or "LEFT" or "RIGHT"
                    or "HOME" or "END" or "PGUP" or "PGDN" => "{" + upper + "}",
                _ when upper.Length <= 3 && upper[0] == 'F' && int.TryParse(upper.Substring(1), out _) => "{" + upper + "}",
                _ => throw new FormatException("Nieobsługiwany klawisz {" + inside + "}")
            };
        }
        if (count == 1)
            return key;
        if (key.StartsWith("{", StringComparison.Ordinal))
            return key.Substring(0, key.Length - 1) + " " + count + "}";
        return "{" + key + " " + count + "}";
    }
}
