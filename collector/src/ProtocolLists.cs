using System;
using System.Collections.Generic;
using System.IO;

namespace Intermanage.Collector
{
    /// <summary>
    /// Kilka list protokołu naraz (od 1.11.0): np. pięć działów zeskanowanych osobno i wysłanych razem na podstawce.
    /// Każda lista ma swój folder z wysyłkami, więc pytania o wysyłkę i usunięcie dotyczą jej samej. Wysyła się je jak
    /// dotąd jako osobne listy w Kolektory → Dane z kolektorów, z nazwą listy. Listy trybu inwentaryzacji (od 1.20.0) są
    /// osobne: w trybie widać tylko je, a poza nim tylko zwykłe.
    /// </summary>
    internal class ProtocolLists
    {
        /// <summary>Tyle list naraz: wybiera się je cyframi 1-9.</summary>
        public const int Max = 9;
        private readonly object gate = new object();
        private readonly List<ProtocolStore> all = new List<ProtocolStore>();
        private ProtocolStore current;

        public static string Root
        {
            get { return Path.Combine(Settings.Folder, "listy"); }
        }

        /// <summary>Pierwsza lista leży tam, gdzie przed 1.11.0, kolejne w listy\&lt;klucz&gt;.</summary>
        public void Load()
        {
            lock (gate)
            {
                all.Clear();
                ProtocolStore first = new ProtocolStore("");
                first.Load();
                all.Add(first);
                if (Directory.Exists(Root))
                {
                    foreach (string folder in Directory.GetDirectories(Root))
                    {
                        ProtocolStore list = new ProtocolStore(Path.GetFileName(folder));
                        try
                        {
                            list.Load();
                        }
                        catch (Exception error)
                        {
                            Log.Write("Lista " + folder + ": " + error);
                            continue;
                        }
                        if (list.Gone && DateTime.Now - list.Removed > ProtocolStore.KeepRemoved)
                        {
                            Forget(folder);
                            continue;
                        }
                        all.Add(list);
                    }
                }
                List<ProtocolStore> visible = VisibleUnlocked();
                current = visible.Count > 0 ? visible[0] : first;
            }
        }

        /// <summary>Wszystkie listy, także usunięte (wysyłka i porządki).</summary>
        public ProtocolStore[] All
        {
            get
            {
                lock (gate)
                {
                    return all.ToArray();
                }
            }
        }

        /// <summary>Listy do wyboru, po numerze.</summary>
        public List<ProtocolStore> Visible
        {
            get
            {
                lock (gate)
                {
                    return VisibleUnlocked();
                }
            }
        }

        public ProtocolStore Current
        {
            get { return current; }
            set
            {
                if (value != null)
                {
                    current = value;
                }
            }
        }

        public bool CanCreate
        {
            get { return Visible.Count < Max; }
        }

        /// <summary>Nowa pusta lista z najniższym wolnym numerem; staje się bieżącą.</summary>
        public ProtocolStore Create()
        {
            lock (gate)
            {
                List<ProtocolStore> visible = VisibleUnlocked();
                int number = 1;
                while (visible.Exists(delegate(ProtocolStore list) { return list.Number == number; }))
                {
                    number++;
                }
                // Pierwsza lista, gdy nie ma na niej nic do wysłania i nie da się jej przywrócić, służy dalej.
                ProtocolStore first = all[0];
                ProtocolStore created = first.Gone && !first.CanRestore ? first
                    : new ProtocolStore(DateTime.Now.ToString("yyyyMMddHHmmss") + "-" + Guid.NewGuid().ToString("N").Substring(0, 6));
                created.Begin(number, Settings.InventoryMode);
                if (!all.Contains(created))
                {
                    all.Add(created);
                }
                current = created;
                return created;
            }
        }

        /// <summary>Ostatnio usunięta lista, którą da się jeszcze przywrócić, albo null.</summary>
        public ProtocolStore LastRemoved
        {
            get
            {
                lock (gate)
                {
                    ProtocolStore found = null;
                    foreach (ProtocolStore list in all)
                    {
                        if (InMode(list) && list.Gone && list.CanRestore && (found == null || list.Removed > found.Removed))
                        {
                            found = list;
                        }
                    }
                    return found;
                }
            }
        }

        /// <summary>Lista tego trybu, który jest teraz włączony.</summary>
        public static bool InMode(ProtocolStore list)
        {
            return list.Inventory == Settings.InventoryMode;
        }

        /// <summary>Niewysłane listy z pozycjami w bieżącym trybie.</summary>
        public int UnsentCount
        {
            get
            {
                int count = 0;
                foreach (ProtocolStore list in Visible)
                {
                    count += list.Unsent ? 1 : 0;
                }
                return count;
            }
        }

        /// <summary>Po przełączeniu trybu bieżącą jest pierwsza lista z tego trybu.</summary>
        public void ModeChanged()
        {
            lock (gate)
            {
                List<ProtocolStore> visible = VisibleUnlocked();
                if (visible.Count > 0)
                {
                    current = visible[0];
                }
            }
        }

        private List<ProtocolStore> VisibleUnlocked()
        {
            List<ProtocolStore> result = new List<ProtocolStore>();
            foreach (ProtocolStore list in all)
            {
                if (InMode(list) && !list.Gone)
                {
                    result.Add(list);
                }
            }
            result.Sort(new Comparison<ProtocolStore>(ByNumber));
            return result;
        }

        private static int ByNumber(ProtocolStore a, ProtocolStore b)
        {
            int byNumber = a.Number.CompareTo(b.Number);
            return byNumber != 0 ? byNumber : a.Created.CompareTo(b.Created);
        }

        /// <summary>Usunięta tydzień temu lista schodzi z kolektora (miejsce na urządzeniu).</summary>
        private static void Forget(string folder)
        {
            try
            {
                Directory.Delete(folder, true);
            }
            catch (Exception error)
            {
                Log.Write("Usuwanie starej listy " + folder + ": " + error);
            }
        }
    }
}
