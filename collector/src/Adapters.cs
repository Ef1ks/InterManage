using System;
using System.Collections.Generic;
using System.Net;
using System.Runtime.InteropServices;
using System.Text;

namespace Intermanage.Collector
{
    /// <summary>Karta sieciowa kolektora: radio Wi-Fi albo sieć z podstawki.</summary>
    internal class Adapter
    {
        public string Name = "";
        public string Description = "";
        public string Address = "";
        public string Gateway = "";
        public uint Index;
        public int Type;
        /// <summary>Karta odpowiada na pytania o sieć bezprzewodową, więc to na pewno radio.</summary>
        public bool Wireless;
        /// <summary>Nazwa sieci Wi-Fi albo pusty tekst.</summary>
        public string Ssid = "";

        /// <summary>
        /// „Wi-Fi”, „podstawka” albo „nierozpoznane”. Windows CE zgłasza radio jako zwykły Ethernet, więc najpierw liczy się
        /// odpowiedź samej karty, potem nazwa. Nieznanej karty nie zgadujemy: jej nazwa jest w opisie, do dopisania tutaj.
        /// </summary>
        public string Kind
        {
            get
            {
                if (Wireless || Type == Adapters.WirelessType || Named(Adapters.WirelessNames))
                {
                    return "Wi-Fi";
                }
                if (Type == Adapters.PppType || Type == Adapters.SlipType || Named(Adapters.CradleNames))
                {
                    return "podstawka";
                }
                return "nierozpoznane";
            }
        }

        private bool Named(string[] parts)
        {
            string text = (Name + " " + Description).ToUpper();
            foreach (string part in parts)
            {
                if (text.IndexOf(part) >= 0)
                {
                    return true;
                }
            }
            return false;
        }

        public string Line()
        {
            return Name + (Description.Length > 0 && Description != Name ? " (" + Description + ")" : "") + ", typ " + Type
                + ", " + (Address.Length > 0 ? Address : "bez adresu") + (Gateway.Length > 0 ? ", brama " + Gateway : "")
                + ", radio: " + (Wireless ? "tak" : "nie") + (Ssid.Length > 0 ? ", sieć " + Ssid : "") + " = " + Kind;
        }
    }

    /// <summary>
    /// Lista kart sieciowych z systemu (iphlpapi) i pytanie karty o Wi-Fi (sterownik NDISUIO). Czyta tylko stan, niczego nie
    /// przełącza. Układ struktur jest 32-bitowy, jak na kolektorze.
    /// </summary>
    internal static class Adapters
    {
        public const int WirelessType = 71;
        public const int PppType = 23;
        public const int SlipType = 28;
        /// <summary>Nazwy radia w kolektorach Motorola i Symbol oraz ogólne.</summary>
        public static readonly string[] WirelessNames = new string[] { "JEDI", "PHOTON", "WLAN", "802.11", "WIRELESS", "WI-FI", "WIFI" };
        /// <summary>Sieć z podstawki: na MC3190 karta LANNDS1 (radio to NPME\JEDI10_1), dalej ogólne nazwy USB i Ethernet.</summary>
        public static readonly string[] CradleNames = new string[] { "LANNDS", "RNDIS", "USB", "SMSC", "LAN95", "LAN91", "AX88", "DM96", "PPP" };

        private const int BufferOverflow = 111;
        private const int InfoSize = 640;
        private const uint ReadWrite = 0xC0000000;
        private const uint OpenExisting = 3;
        /// <summary>IOCTL_NDISUIO_QUERY_OID_VALUE.</summary>
        private const uint QueryOid = 0x00120804;
        private const uint OidSsid = 0x0D010102;
        private const uint OidInfrastructure = 0x0D010108;
        private static string radioError = "";

        [DllImport("iphlpapi.dll")]
        private static extern int GetAdaptersInfo(IntPtr buffer, ref int size);

        [DllImport("iphlpapi.dll")]
        private static extern int GetBestInterface(uint address, out uint index);

        [DllImport("coredll.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr CreateFile(string name, uint access, uint share, IntPtr security, uint creation,
            uint flags, IntPtr template);

        [DllImport("coredll.dll", SetLastError = true)]
        private static extern bool DeviceIoControl(IntPtr device, uint code, IntPtr input, int inputSize, IntPtr output,
            int outputSize, out int returned, IntPtr overlapped);

        [DllImport("coredll.dll")]
        private static extern bool CloseHandle(IntPtr handle);

        /// <summary>Karty z systemu; w <paramref name="error"/> powód, gdy listy nie da się odczytać.</summary>
        public static List<Adapter> Read(out string error)
        {
            List<Adapter> result = new List<Adapter>();
            error = "";
            if (IntPtr.Size != 4)
            {
                error = "tylko na kolektorze";
                return result;
            }
            IntPtr buffer = IntPtr.Zero;
            try
            {
                int size = 8 * InfoSize;
                int code = BufferOverflow;
                // Lista może urosnąć między pytaniami (postawienie na podstawce), stąd kilka prób.
                for (int i = 0; i < 3 && code == BufferOverflow; i++)
                {
                    if (buffer != IntPtr.Zero)
                    {
                        Marshal.FreeHGlobal(buffer);
                        buffer = IntPtr.Zero;
                    }
                    buffer = Marshal.AllocHGlobal(size);
                    code = GetAdaptersInfo(buffer, ref size);
                }
                if (code != 0)
                {
                    error = "błąd " + code;
                    return result;
                }
                IntPtr at = buffer;
                while (at != IntPtr.Zero)
                {
                    byte[] info = new byte[InfoSize];
                    Marshal.Copy(at, info, 0, InfoSize);
                    Adapter adapter = new Adapter();
                    adapter.Name = Ascii(info, 8, 260);
                    adapter.Description = Ascii(info, 268, 132);
                    adapter.Index = BitConverter.ToUInt32(info, 412);
                    adapter.Type = BitConverter.ToInt32(info, 416);
                    adapter.Address = Ip(info, 432);
                    adapter.Gateway = Ip(info, 472);
                    if (Native.OnDevice)
                    {
                        AskRadio(adapter);
                    }
                    result.Add(adapter);
                    at = new IntPtr(BitConverter.ToInt32(info, 0));
                }
            }
            catch (Exception failure)
            {
                error = failure.GetType().Name;
            }
            finally
            {
                if (buffer != IntPtr.Zero)
                {
                    Marshal.FreeHGlobal(buffer);
                }
            }
            return result;
        }

        /// <summary>
        /// Karta, przez którą idzie ruch do serwera: po własnym adresie gniazda, które się połączyło, a bez połączenia po
        /// trasie z systemu. Null = nie wiadomo.
        /// </summary>
        public static Adapter Used(List<Adapter> adapters, IPAddress local, IPAddress server)
        {
            if (local != null)
            {
                foreach (Adapter adapter in adapters)
                {
                    if (adapter.Address == local.ToString())
                    {
                        return adapter;
                    }
                }
            }
            if (server == null)
            {
                return null;
            }
            try
            {
                uint index;
                if (GetBestInterface(BitConverter.ToUInt32(server.GetAddressBytes(), 0), out index) == 0)
                {
                    foreach (Adapter adapter in adapters)
                    {
                        if (adapter.Index == index && adapter.Address.Length > 0)
                        {
                            return adapter;
                        }
                    }
                }
            }
            catch (Exception)
            {
                // System bez tej funkcji: zostaje „nie wiadomo”.
            }
            return null;
        }

        /// <summary>Radio ma nazwę sieci i adres. Adres 169.254 system nadaje sam, gdy sieć nie odpowiada.</summary>
        public static bool WifiConnected()
        {
            string error;
            foreach (Adapter adapter in Read(out error))
            {
                if (adapter.Wireless && adapter.Ssid.Length > 0 && adapter.Address.Length > 0
                    && !adapter.Address.StartsWith("169.254."))
                {
                    return true;
                }
            }
            return false;
        }

        /// <summary>Tylko radio odpowiada na pytanie o tryb sieci i nazwę sieci Wi-Fi.</summary>
        private static void AskRadio(Adapter adapter)
        {
            IntPtr device = new IntPtr(-1);
            try
            {
                device = CreateFile("UIO1:", ReadWrite, 0, IntPtr.Zero, OpenExisting, 0, IntPtr.Zero);
                if (device == new IntPtr(-1) || device == IntPtr.Zero)
                {
                    return;
                }
                byte[] ssid = Query(device, adapter.Name, OidSsid, 36);
                adapter.Wireless = ssid != null || Query(device, adapter.Name, OidInfrastructure, 4) != null;
                if (ssid != null)
                {
                    int length = Math.Max(0, Math.Min(32, BitConverter.ToInt32(ssid, 0)));
                    adapter.Ssid = Encoding.ASCII.GetString(ssid, 4, length).Trim('\0', ' ');
                }
            }
            catch (Exception failure)
            {
                // Pytanie idzie co kilka sekund, więc ten sam błąd zapisuje się raz.
                if (radioError != failure.GetType().Name)
                {
                    radioError = failure.GetType().Name;
                    Log.Write("Pytanie karty o Wi-Fi: " + radioError);
                }
            }
            finally
            {
                if (device != new IntPtr(-1) && device != IntPtr.Zero)
                {
                    CloseHandle(device);
                }
            }
        }

        /// <summary>NDISUIO_QUERY_OID: numer pytania, wskaźnik na nazwę karty, miejsce na odpowiedź.</summary>
        private static byte[] Query(IntPtr device, string adapter, uint oid, int length)
        {
            byte[] name = Encoding.Unicode.GetBytes(adapter + "\0");
            int size = 8 + length;
            IntPtr namePointer = IntPtr.Zero;
            IntPtr query = IntPtr.Zero;
            try
            {
                namePointer = Marshal.AllocHGlobal(name.Length);
                Marshal.Copy(name, 0, namePointer, name.Length);
                query = Marshal.AllocHGlobal(size);
                Marshal.Copy(new byte[size], 0, query, size);
                Marshal.WriteInt32(query, 0, (int)oid);
                Marshal.WriteInt32(query, 4, namePointer.ToInt32());
                int returned;
                if (!DeviceIoControl(device, QueryOid, query, size, query, size, out returned, IntPtr.Zero))
                {
                    return null;
                }
                byte[] all = new byte[size];
                Marshal.Copy(query, all, 0, size);
                byte[] answer = new byte[length];
                Array.Copy(all, 8, answer, 0, length);
                return answer;
            }
            finally
            {
                if (query != IntPtr.Zero)
                {
                    Marshal.FreeHGlobal(query);
                }
                if (namePointer != IntPtr.Zero)
                {
                    Marshal.FreeHGlobal(namePointer);
                }
            }
        }

        private static string Ip(byte[] info, int from)
        {
            string text = Ascii(info, from, 16);
            return text == "0.0.0.0" ? "" : text;
        }

        private static string Ascii(byte[] bytes, int from, int limit)
        {
            int length = 0;
            while (length < limit && bytes[from + length] != 0)
            {
                length++;
            }
            return Encoding.ASCII.GetString(bytes, from, length).Trim();
        }
    }
}
