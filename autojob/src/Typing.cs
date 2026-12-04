using System;
using System.Collections.Generic;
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

    public static void Send(string ahk)
    {
        foreach (var key in Translate(ahk))
        {
            SendKeys.SendWait(key);
            Thread.Sleep(Delay);
        }
    }

    public static void SendText(string text)
    {
        foreach (var c in text)
        {
            if (c == '\r')
                continue;
            if (c == '\n')
                SendKeys.SendWait("{ENTER}");
            else if (VkKeyScan(c) != -1)
                SendKeys.SendWait(Literal(c));
            else
                SendUnicode(c);
            Thread.Sleep(Delay);
        }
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
