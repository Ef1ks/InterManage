using System;
using System.IO;
using System.Reflection;
using System.Threading;

namespace Intermanage.Collector
{
    /// <summary>
    /// Program startowy (Intermanage.exe) nie zmienia się przy aktualizacjach, a od niego skrót bierze ikonę i on
    /// zakłada skrót na pulpicie przy każdym starcie. Od 1.14.0 (nazwa i ikona retilo) program sam podmienia go na
    /// wersję ze swoich zasobów i zakłada skrót retilo.lnk, więc wystarczy aktualizacja z podstawki, bez instalatora.
    /// </summary>
    internal static class LauncherUpdate
    {
        private const string Resource = "Intermanage.exe";
        /// <summary>
        /// Wersja programu startowego w zasobach. Podnieść przy zmianie src/launcher (albo jego ikony): każdy build daje
        /// inne bajty, więc porównanie plików podmieniałoby go przy każdej aktualizacji. 1 = retilo (1.14.0).
        /// </summary>
        private const int Revision = 1;
        /// <summary>Program startowy kończy się zaraz po uruchomieniu programu: czekamy, aż odda plik.</summary>
        private const int FirstWait = 5000;
        private const int Attempts = 6;
        private const int RetryWait = 5000;

        public static void StartInBackground()
        {
            if (!Native.OnDevice)
            {
                return;
            }
            Thread thread = new Thread(new ThreadStart(Run));
            thread.IsBackground = true;
            thread.Start();
        }

        private static void Run()
        {
            try
            {
                string launcher = Path.Combine(Settings.Folder, Versions.LauncherFile);
                if (!File.Exists(launcher))
                {
                    return;
                }
                if (Settings.LauncherRevision >= Revision)
                {
                    return;
                }
                Thread.Sleep(FirstWait);
                byte[] fresh = ReadResource();
                if (fresh == null)
                {
                    return;
                }
                Replace(launcher, fresh);
                Log.Write("Program startowy podmieniony (" + Revision + ", program " + BuildInfo.Version + ")");
                Shortcuts.ToDesktop(launcher);
                if (Shortcuts.InStartup)
                {
                    Shortcuts.ToStartup(launcher);
                }
                Settings.LauncherRevision = Revision;
            }
            catch (Exception error)
            {
                // Stary program startowy dalej działa, więc kolektor zostaje sprawny; spróbujemy przy następnym starcie.
                Log.Write("Podmiana programu startowego: " + error.Message);
            }
        }

        private static byte[] ReadResource()
        {
            using (Stream stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(Resource))
            {
                if (stream == null)
                {
                    return null;
                }
                byte[] bytes = new byte[stream.Length];
                int read = 0;
                while (read < bytes.Length)
                {
                    int count = stream.Read(bytes, read, bytes.Length - read);
                    if (count <= 0)
                    {
                        throw new IOException("niepełny zasób programu startowego");
                    }
                    read += count;
                }
                return bytes;
            }
        }

        /// <summary>
        /// Nowy plik obok, stary na bok, nowy na miejsce; gdy przeniesienie się nie uda, stary wraca. Programu
        /// startowego nie może zabraknąć, bo od niego startuje kolektor (skrót i autostart).
        /// </summary>
        private static void Replace(string launcher, byte[] fresh)
        {
            string temporary = launcher + ".new";
            string old = launcher + ".old";
            using (FileStream output = new FileStream(temporary, FileMode.Create, FileAccess.Write))
            {
                output.Write(fresh, 0, fresh.Length);
            }
            for (int attempt = 1; ; attempt++)
            {
                try
                {
                    if (File.Exists(old))
                    {
                        File.Delete(old);
                    }
                    File.Move(launcher, old);
                    break;
                }
                catch (IOException)
                {
                    if (attempt >= Attempts)
                    {
                        File.Delete(temporary);
                        throw;
                    }
                    Thread.Sleep(RetryWait);
                }
            }
            try
            {
                File.Move(temporary, launcher);
            }
            catch (Exception)
            {
                File.Move(old, launcher);
                throw;
            }
            try
            {
                File.Delete(old);
            }
            catch (IOException)
            {
                // Zostanie do następnej podmiany.
            }
        }
    }
}
