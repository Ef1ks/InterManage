using System;
using System.IO;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace Intermanage.AutoJob;

static class Program
{
    /// <summary>
    /// Jedna instancja jak #SingleInstance Force: nowy proces prosi poprzedni o zakończenie nazwanym zdarzeniem (bez
    /// przeglądania procesów komputera) i przejmuje działanie, gdy tamten zwolni swój mutex.
    /// </summary>
    const string ReplaceEventName = @"Local\Intermanage.AutoJob.Replace";
    const string SingleMutexName = @"Local\Intermanage.AutoJob.Single";

    [STAThread]
    static void Main(string[] args)
    {
        // Test na makiecie bez okien: AutoJob.exe --run makro.txt dziennik.txt (pytania ASK = Tak)
        if (args.Length == 3 && args[0] == "--run")
        {
            RunHeadless(args[1], args[2]);
            return;
        }

        using var replace = new EventWaitHandle(false, EventResetMode.AutoReset, ReplaceEventName, out var createdEvent);
        if (!createdEvent)
            replace.Set();
        using var single = new Mutex(false, SingleMutexName);
        try
        {
            if (!single.WaitOne(15000))
                return; // poprzedni nie oddał miejsca: zostaje on
        }
        catch (AbandonedMutexException)
        {
            // Poprzedni proces zakończył się bez zwolnienia: miejsce jest nasze.
        }

        // Stary AutoJob (AutoHotkey) ma ten sam mutex obecności: dwa odtwarzacze brałyby te same makra od agenta.
        if (Mutex.TryOpenExisting(@"Local\Intermanage.AutoJob", out var other))
        {
            other.Dispose();
            MessageBox.Show("Działa już inny AutoJob (wersja z AutoHotkey). Zamknij go przy zegarze (prawy przycisk → Zakończ) i uruchom ten ponownie.",
                App.Product + " " + App.Version, MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }

        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        var autostart = args.Length > 0 && args[0] == "autostart";
        var reload = args.Length > 0 && args[0] == "--reload";
        using var app = new App(autostart, reload);

        // Kolejne uruchomienie (albo Reload po Esc) prosi ten proces o zakończenie.
        var watcher = new Thread(() =>
        {
            replace.WaitOne();
            Environment.Exit(0);
        }) { IsBackground = true };
        watcher.Start();

        Application.Run(app);
    }

    static void RunHeadless(string macroPath, string logPath)
    {
        var log = new StringBuilder();
        var app = new App(log);
        var player = new Player(app);
        try
        {
            player.Run(File.ReadAllText(macroPath, Encoding.UTF8));
        }
        catch (Exception problem)
        {
            log.AppendLine("Wyjątek: " + problem);
        }
        File.WriteAllText(logPath, log.ToString(), Encoding.UTF8);
    }
}
