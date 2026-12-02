using System;
using System.Windows.Forms;

namespace Intermanage.Collector
{
    internal static class Program
    {
        [MTAThread]
        private static void Main()
        {
            if (!Native.TakeInstance())
            {
                Native.ShowWindowOf(Native.ProgramTitle);
                return;
            }
            try
            {
                Settings.Load();
                Feedback.Start();
                Application.Run(new MainForm());
            }
            catch (Exception error)
            {
                Log.Write("Błąd programu: " + error);
                string text = "Błąd programu: " + error.Message + "\r\nSzczegóły w pliku dziennik.txt";
                try
                {
                    Dialog.Info(text, "Intermanage");
                }
                catch (Exception)
                {
                    // Okno programu też się nie otworzyło (np. błąd czcionek): zostaje okno systemu.
                    MessageBox.Show(text, "Intermanage");
                }
            }
            finally
            {
                Native.ShowTaskbar(true);
                // Na końcu, po pasku zadań: nowa wersja, którą uruchomi teraz program startowy, sama go chowa.
                Native.ReleaseInstance();
            }
        }
    }
}
