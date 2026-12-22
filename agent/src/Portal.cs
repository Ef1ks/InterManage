using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace Intermanage.Agent;

/// <summary>Krok sprawdzenia portalu: PAGE (strona do odesłania) albo FILE (plik do odesłania).</summary>
internal sealed class PortalStep
{
    public string Type { get; set; } = "";
    public string Url { get; set; } = "";
    public string? Key { get; set; }
}

internal sealed class PortalTask
{
    public string Id { get; set; } = "";
    public string Kind { get; set; } = "";
    public string Login { get; set; } = "";
    public string Password { get; set; } = "";
    /// <summary>Osobne konto SOWA (od 1.21.0), tylko przy sprawdzeniu, które go potrzebuje.</summary>
    public string? SowaLogin { get; set; }
    public string? SowaPassword { get; set; }
    public List<PortalStep> Steps { get; set; } = new();
}

internal sealed class PortalNext
{
    public PortalTask? Task { get; set; }
}

internal sealed class PortalSteps
{
    public List<PortalStep> Steps { get; set; } = new();
}

/// <summary>Portal odmówił (logowanie, strona logowania zamiast pliku, adres spoza portalu).</summary>
internal sealed class PortalException : Exception
{
    public PortalException(string message) : base(message) { }
}

/// <summary>
/// Raporty ze stron WWW portalu Grupy Muszkieterów (od 1.20.0): portal wpuszcza konto sklepu tylko z adresu IP sklepu,
/// więc strony otwiera główny agent sklepu, a serwer mówi mu, które strony i pliki wziąć (wykaz incydentów, wierność,
/// utrzymywanie cen gazetki, od 1.21.0 zamówienia promocyjne warzyw w SOWA), i sam je czyta. Agent:
/// <list type="bullet">
/// <item>otwiera tylko adresy https://www.grupamuszkieterow.pl/ (inny adres od serwera = błąd),</item>
/// <item>loguje się formularzem portalu, gdy strona pokazuje logowanie; login i hasło dostaje od serwera na czas
/// sprawdzenia i nigdzie ich nie zapisuje ani nie wpisuje do dziennika,</item>
/// <item>robi przerwę 2-6 s między stronami portalu i najwyżej <see cref="MaxRequests"/> żądań na sprawdzenie,</item>
/// <item>jedno sprawdzenie naraz; sygnał <c>portal</c> ze strumienia budzi je, gdy coś czeka.</item>
/// </list>
/// </summary>
internal sealed class PortalRunner
{
    private const int MaxRequests = 80;
    private const long MaxFileBytes = 30L * 1024 * 1024;

    private readonly AgentHost host;
    private int running;

    public PortalRunner(AgentHost host) => this.host = host;

    /// <summary>Sygnał ze strumienia: czeka sprawdzenie portalu. Bierze je tylko główny agent.</summary>
    public void Signal(CancellationToken cancel)
    {
        if (!host.IsLeader) return;
        if (Interlocked.CompareExchange(ref running, 1, 0) != 0) return;
        Task.Run(async () =>
        {
            try
            {
                await RunAsync(cancel).ConfigureAwait(false);
            }
            catch (OperationCanceledException) when (cancel.IsCancellationRequested)
            {
            }
            catch (Exception error)
            {
                Log.Warn("Portal: " + error.Message);
            }
            finally
            {
                Interlocked.Exchange(ref running, 0);
            }
        });
    }

    private async Task RunAsync(CancellationToken cancel)
    {
        while (!cancel.IsCancellationRequested)
        {
            var api = host.Api;
            if (api == null || !host.IsLeader) return;
            var next = await api.PortalNextAsync(cancel).ConfigureAwait(false);
            if (next.Task == null) return;
            await RunTaskAsync(api, next.Task, cancel).ConfigureAwait(false);
        }
    }

    private async Task RunTaskAsync(ApiClient api, PortalTask task, CancellationToken cancel)
    {
        Log.Info("Portal: sprawdzam " + task.Kind);
        using var work = host.BeginWork();
        if (work == null) return;
        var queue = new Queue<PortalStep>(task.Steps);
        var requests = 0;
        var files = 0;
        try
        {
            using var session = new PortalSession(task);
            while (queue.Count > 0)
            {
                cancel.ThrowIfCancellationRequested();
                if (++requests > MaxRequests) throw new PortalException("Za dużo stron w jednym sprawdzeniu");
                var step = queue.Dequeue();
                if (requests > 1) await Pause(cancel).ConfigureAwait(false);
                if (step.Type == "PAGE")
                {
                    var html = await session.PageAsync(step.Url, cancel).ConfigureAwait(false);
                    var more = await api.PortalPageAsync(task.Id, step.Url, html, cancel).ConfigureAwait(false);
                    foreach (var added in more.Steps) queue.Enqueue(added);
                }
                else if (step.Type == "FILE" && step.Key != null)
                {
                    var content = await session.FileAsync(step.Url, cancel).ConfigureAwait(false);
                    await api.PortalFileAsync(task.Id, step.Key, content, cancel).ConfigureAwait(false);
                    files++;
                }
            }
            await api.PortalFinishAsync(task.Id, true, null, cancel).ConfigureAwait(false);
            Log.Info("Portal: " + task.Kind + " sprawdzone, pobrane pliki: " + files);
            if (files > 0) host.Sent("z portalu: " + files + (files == 1 ? " plik" : " pliki"));
        }
        catch (OperationCanceledException) when (cancel.IsCancellationRequested)
        {
            throw;
        }
        catch (Exception error)
        {
            // Każdy błąd (też przekroczony czas portalu) wraca na serwer, żeby sprawdzenie nie wisiało.
            if (error is TaskCanceledException) error = new PortalException("Portal nie odpowiedział w czasie");
            Log.Warn("Portal: " + task.Kind + ": " + error.Message);
            try
            {
                await api.PortalFinishAsync(task.Id, false, error.Message, cancel).ConfigureAwait(false);
            }
            catch (Exception finish)
            {
                Log.Warn("Portal: nie udało się zgłosić błędu: " + finish.Message);
            }
        }
    }

    private static readonly Random Random = new();

    private static Task Pause(CancellationToken cancel)
    {
        int millis;
        lock (Random) millis = Random.Next(2000, 6000);
        return Task.Delay(millis, cancel);
    }

    /// <summary>Sesja przeglądarki na czas jednego sprawdzenia: ciasteczka portalu tylko w pamięci.</summary>
    private sealed class PortalSession : IDisposable
    {
        private const string Host = "www.grupamuszkieterow.pl";
        private const string LoginField = "f_usr_login_nick";
        /// <summary>Logowanie SOWA (zamówienia warzyw): osobne konto, już po zalogowaniu do portalu.</summary>
        private const string SowaLoginField = "class=\"sowa_login\"";

        private readonly HttpClient http;
        private readonly string login;
        private readonly string password;
        private readonly string? sowaLogin;
        private readonly string? sowaPassword;
        private string? lastPage;

        public PortalSession(PortalTask task)
        {
            login = task.Login;
            password = task.Password;
            sowaLogin = task.SowaLogin;
            sowaPassword = task.SowaPassword;
            var handler = new HttpClientHandler
            {
                UseProxy = true,
                Proxy = WebRequest.GetSystemWebProxy(),
                DefaultProxyCredentials = CredentialCache.DefaultCredentials,
                AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
                AllowAutoRedirect = true,
                CookieContainer = new CookieContainer(),
                UseCookies = true,
            };
            http = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(90) };
            http.DefaultRequestHeaders.UserAgent.ParseAdd(
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
            http.DefaultRequestHeaders.AcceptLanguage.ParseAdd("pl-PL,pl;q=0.9,en-US;q=0.8,en;q=0.7");
        }

        public async Task<string> PageAsync(string url, CancellationToken cancel)
        {
            var html = await GetPageAsync(url, cancel).ConfigureAwait(false);
            if (html.Contains(LoginField))
            {
                await LoginAsync(url, cancel).ConfigureAwait(false);
                await Pause(cancel).ConfigureAwait(false);
                html = await GetPageAsync(url, cancel).ConfigureAwait(false);
                if (html.Contains(LoginField)) throw new PortalException("Nie udało się zalogować do portalu");
            }
            if (html.Contains(SowaLoginField) && !string.IsNullOrEmpty(sowaLogin))
            {
                html = await SowaAsync(url, cancel).ConfigureAwait(false);
            }
            lastPage = url;
            return html;
        }

        /// <summary>
        /// Logowanie do SOWA formularzem ze strony. Zapisana strona nie mówi, czy formularz idzie na jej adres, czy na
        /// główny adres portalu, więc gdy pierwszy nie zaloguje, próbujemy raz drugiego.
        /// </summary>
        private async Task<string> SowaAsync(string url, CancellationToken cancel)
        {
            foreach (var target in new[] { url, "https://" + Host + "/" })
            {
                await Pause(cancel).ConfigureAwait(false);
                using (var request = new HttpRequestMessage(HttpMethod.Post, Checked(target)))
                {
                    request.Content = new FormUrlEncodedContent(new[]
                    {
                        new KeyValuePair<string, string>("login", sowaLogin ?? ""),
                        new KeyValuePair<string, string>("pass", sowaPassword ?? ""),
                        new KeyValuePair<string, string>("submit", "Zaloguj się"),
                    });
                    request.Headers.Referrer = Checked(url);
                    using var response = await http.SendAsync(request, cancel).ConfigureAwait(false);
                }
                await Pause(cancel).ConfigureAwait(false);
                var html = await GetPageAsync(url, cancel).ConfigureAwait(false);
                if (!html.Contains(SowaLoginField))
                {
                    Log.Info("Portal: zalogowano do SOWA");
                    return html;
                }
            }
            throw new PortalException("SOWA odrzuciła logowanie, sprawdź login i hasło");
        }

        public async Task<byte[]> FileAsync(string url, CancellationToken cancel)
        {
            var content = await GetBytesAsync(url, cancel).ConfigureAwait(false);
            if (LooksLikeLoginPage(content))
            {
                // Sesja wygasła w trakcie: logowanie na ostatniej stronie i plik jeszcze raz.
                await LoginAsync(lastPage ?? url, cancel).ConfigureAwait(false);
                await Pause(cancel).ConfigureAwait(false);
                content = await GetBytesAsync(url, cancel).ConfigureAwait(false);
                if (LooksLikeLoginPage(content)) throw new PortalException("Portal oddał stronę logowania zamiast pliku");
            }
            return content;
        }

        private async Task LoginAsync(string pageUrl, CancellationToken cancel)
        {
            var target = Checked(pageUrl);
            using var request = new HttpRequestMessage(HttpMethod.Post, target)
            {
                Content = new FormUrlEncodedContent(new[]
                {
                    new KeyValuePair<string, string>("f_usr_login_form", "login"),
                    new KeyValuePair<string, string>("f_usr_login_nick", login),
                    new KeyValuePair<string, string>("f_usr_login_pass", password),
                    new KeyValuePair<string, string>("f_website", ""),
                }),
            };
            request.Headers.Referrer = target;
            using var response = await http.SendAsync(request, cancel).ConfigureAwait(false);
            var landed = response.RequestMessage?.RequestUri;
            var failure = FailedLogin(landed);
            if (failure != null) throw new PortalException("Portal odrzucił logowanie: " + failure);
            Log.Info("Portal: zalogowano");
        }

        /// <summary>
        /// Odmowa logowania: portal przekierowuje na stronę z <c>usr_failed_login_error…=&lt;base64 opisu&gt;</c>
        /// (np. „Błędny numer IP” poza siecią sklepu).
        /// </summary>
        private static string? FailedLogin(Uri? uri)
        {
            if (uri == null) return null;
            var query = uri.Query.TrimStart('?');
            foreach (var part in query.Split('&'))
            {
                var equals = part.IndexOf('=');
                if (equals < 0 || !part.StartsWith("usr_failed_login_error", StringComparison.OrdinalIgnoreCase)) continue;
                var value = Uri.UnescapeDataString(part.Substring(equals + 1));
                try
                {
                    var padded = value.PadRight(value.Length + (4 - value.Length % 4) % 4, '=');
                    return Encoding.UTF8.GetString(Convert.FromBase64String(padded));
                }
                catch (FormatException)
                {
                    return value;
                }
            }
            return null;
        }

        private async Task<string> GetPageAsync(string url, CancellationToken cancel)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, Checked(url));
            request.Headers.Accept.ParseAdd("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            if (lastPage != null) request.Headers.Referrer = new Uri(lastPage);
            using var response = await http.SendAsync(request, cancel).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                throw new PortalException("Portal odpowiedział " + (int)response.StatusCode + " na " + url);
            }
            var bytes = await response.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
            return Encoding.UTF8.GetString(bytes);
        }

        private async Task<byte[]> GetBytesAsync(string url, CancellationToken cancel)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, Checked(url));
            if (lastPage != null) request.Headers.Referrer = new Uri(lastPage);
            using var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancel)
                .ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                throw new PortalException("Portal odpowiedział " + (int)response.StatusCode + " na plik");
            }
            if (response.Content.Headers.ContentLength > MaxFileBytes)
            {
                throw new PortalException("Plik z portalu jest za duży");
            }
            var bytes = await response.Content.ReadAsByteArrayAsync().ConfigureAwait(false);
            if (bytes.Length > MaxFileBytes) throw new PortalException("Plik z portalu jest za duży");
            return bytes;
        }

        private static bool LooksLikeLoginPage(byte[] content)
        {
            var head = Encoding.ASCII.GetString(content, 0, Math.Min(content.Length, 200_000));
            return head.Contains(LoginField);
        }

        /// <summary>Tylko strony portalu po HTTPS: inny adres od serwera to błąd, nie żądanie.</summary>
        private static Uri Checked(string url)
        {
            if (!Uri.TryCreate(url, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps
                || !string.Equals(uri.Host, Host, StringComparison.OrdinalIgnoreCase))
            {
                throw new PortalException("Adres spoza portalu Grupy Muszkieterów: " + url);
            }
            return uri;
        }

        public void Dispose() => http.Dispose();
    }
}
