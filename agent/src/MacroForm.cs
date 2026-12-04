using System;
using System.Drawing;
using System.Windows.Forms;

namespace Intermanage.Agent;

/// <summary>
/// Okno makra zleconego z przeglądarki: odliczanie 2 s z „Anuluj”, potem duże ostrzeżenie na środku ekranu na czas makra
/// i wynik. Nie zabiera
/// fokusu (klawisze makra idą do Mercalys). Udane znika samo, błąd zostaje do zamknięcia. Metody można wołać
/// z dowolnego wątku.
/// </summary>
internal sealed class MacroForm : Form
{
    private static readonly Color Waiting = Color.FromArgb(180, 83, 9);
    private static readonly Color Done = Color.FromArgb(4, 120, 87);
    private static readonly Color Failed = Color.FromArgb(185, 28, 28);

    private readonly Label head = new()
    {
        Dock = DockStyle.Top,
        Height = 48,
        TextAlign = ContentAlignment.MiddleCenter,
        Font = new Font("Segoe UI", 16f, FontStyle.Bold),
        ForeColor = Color.White,
        BackColor = Waiting,
    };
    private readonly Label count = new()
    {
        Dock = DockStyle.Top,
        Height = 120,
        TextAlign = ContentAlignment.MiddleCenter,
        Font = new Font("Segoe UI", 60f, FontStyle.Bold),
        ForeColor = Waiting,
    };
    private readonly Label text = new()
    {
        Dock = DockStyle.Fill,
        TextAlign = ContentAlignment.MiddleCenter,
        Font = new Font("Segoe UI", 11f),
        Padding = new Padding(16, 4, 16, 4),
    };
    private readonly Button button = new()
    {
        Dock = DockStyle.Bottom,
        Height = 56,
        Font = new Font("Segoe UI", 13f, FontStyle.Bold),
        Text = "Anuluj, pracuję na tym komputerze",
    };
    private readonly Timer closeTimer = new() { Interval = 10_000 };
    private bool counting = true;

    /// <summary>Pracownik kliknął „Anuluj” w trakcie odliczania.</summary>
    public volatile bool Cancelled;

    protected override bool ShowWithoutActivation => true;

    public MacroForm(MacroOffer offer)
    {
        Text = "Intermanage – makro";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        ControlBox = false;
        TopMost = true;
        ShowInTaskbar = true;
        StartPosition = FormStartPosition.CenterScreen;
        AutoScaleMode = AutoScaleMode.Dpi;
        ClientSize = new Size(560, 340);
        head.Text = offer.HoldOnInput ? "ZMIANA CEN ZA" : "MAKRO ROZPOCZNIE SIĘ ZA";
        text.Text = offer.Title + "\nZlecone przez: " + offer.RequestedBy
            + (offer.HoldOnInput
                ? "\nCeny zaktualizują się same, gdy nikt nie rusza myszy ani klawiatury. Po anulowaniu spróbujemy za 10 minut."
                : "\nMakro przejmie mysz i klawiaturę. Po anulowaniu przejdzie na inny komputer.");
        Controls.Add(text);
        Controls.Add(count);
        Controls.Add(head);
        Controls.Add(button);
        button.Click += (_, _) =>
        {
            if (counting) Cancelled = true;
            else Close();
        };
        closeTimer.Tick += (_, _) => Close();
        FormClosed += (_, _) => closeTimer.Dispose();
    }

    /// <summary>
    /// Kliknięcie w okno nie zabiera fokusu (WS_EX_NOACTIVATE): pracownik, który kliknie w ostrzeżenie w trakcie makra,
    /// nie przejmie klawiszy wpisywanych do Mercalys. Przyciski dalej działają.
    /// </summary>
    protected override CreateParams CreateParams
    {
        get
        {
            var parameters = base.CreateParams;
            parameters.ExStyle |= 0x08000000; // WS_EX_NOACTIVATE
            return parameters;
        }
    }

    public void Countdown(int seconds) => OnUi(() => count.Text = seconds.ToString());

    /// <summary>
    /// Na czas makra duże ostrzeżenie na środku ekranu, nad wszystkimi oknami: każdy, kto podejdzie do komputera,
    /// ma od razu wiedzieć, że nie wolno go teraz używać.
    /// </summary>
    public void Running(string title) => OnUi(() =>
    {
        counting = false;
        button.Visible = false;
        head.Text = "TRWA AUTOMATYCZNA PRACA";
        head.Height = LogicalToDeviceUnits(56);
        head.Font = new Font("Segoe UI", 20f, FontStyle.Bold);
        count.Text = "NIE KORZYSTAJ Z KOMPUTERA";
        count.Font = new Font("Segoe UI", 26f, FontStyle.Bold);
        count.Height = LogicalToDeviceUnits(96);
        count.Visible = true;
        text.Font = new Font("Segoe UI", 12f);
        text.Text = "Program sam obsługuje Mercalys myszą i klawiaturą.\n" + title
            + "\n\nOkno zmieni się na zielone, gdy praca się skończy. Esc zatrzymuje makro.";
        ClientSize = new Size(LogicalToDeviceUnits(680), LogicalToDeviceUnits(320));
        CenterOnScreen();
    });

    public void Finish(bool ok, string message) => OnUi(() =>
    {
        counting = false;
        count.Visible = false;
        head.Text = ok ? "MAKRO ZAKOŃCZONE · MOŻESZ PRACOWAĆ" : "MAKRO ZATRZYMANE";
        head.BackColor = ok ? Done : Failed;
        text.Text = ok ? "Komputer jest wolny." : message.Length > 500 ? message.Substring(0, 500) + "…" : message;
        button.Text = "OK";
        button.Visible = true;
        ClientSize = new Size(LogicalToDeviceUnits(560), LogicalToDeviceUnits(ok ? 180 : 340));
        CenterOnScreen();
        if (ok) closeTimer.Start();
    });

    private void CenterOnScreen()
    {
        var area = Screen.PrimaryScreen.WorkingArea;
        Location = new Point(area.Left + (area.Width - Width) / 2, area.Top + (area.Height - Height) / 2);
    }

    public void CloseNow() => OnUi(Close);

    private void OnUi(Action action)
    {
        if (IsDisposed) return;
        if (!InvokeRequired)
        {
            action();
            return;
        }
        try { BeginInvoke(action); }
        catch (ObjectDisposedException) { }
        catch (InvalidOperationException) { }
    }
}
